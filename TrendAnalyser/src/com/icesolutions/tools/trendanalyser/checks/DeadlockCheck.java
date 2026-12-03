package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Deadlocks. A deadlock is a cycle in the "waits for a lock held by" graph. Older trend files read the threads one at
 * a time, so a cycle in a single sample can be an artifact. A cycle only counts when the same threads wait
 * for the same lock instances (identity hash, not just class) in consecutive samples and never blocked or
 * waited again in between (their counters did not move: still the same wait). Without counters in the log,
 * using no CPU is taken as the sign instead. If it later goes away, it was a lock-order problem with timeouts,
 * not a permanent deadlock.
 * <p>
 * A run can end one sample after a deadlock starts (someone restarts the application), so there is no second sample.
 * A cycle seen only in the last sample of a run is still reported, as probable, when the owners' own records
 * (&lt;holds&gt;) confirm every monitor in it: then it is not an artifact of reading the threads one at a time, as older
 * trend files do.
 */
public final class DeadlockCheck implements Check {
    static final int MIN_SAMPLES = 2;       // samples in a row with the same cycle
    static final long MAX_CPU_MS = 100;     // per thread per interval: stuck threads use no CPU

    static final Kind DEADLOCK = Kind.problem("deadlock", "Deadlocks");
    static final Kind CYCLE = Kind.problem("lock-cycle", "Lock cycles that resolved");
    static final Kind LAST_SAMPLE = Kind.problem("deadlock-last-sample", "Probable deadlocks in the last sample");

    /** One cycle, followed across samples. */
    private static final class Cycle {
        String key, subject;
        final List<String[]> threads = new ArrayList<>();   // name, what it waits for
        final Set<String> code = new java.util.TreeSet<>();   // the application methods the threads are stuck in
        int size, run, longestRun, lastIndex = -1;
        long runFirst, runCpu, longestFirst, longestLast, longestCpu, resolvedAt = -1;
        boolean runKnown, longestKnown;   // blocked/waiting counters known for every interval of the run
        boolean ownersChecked;            // the owners' own records (<holds>) confirmed the monitors
        boolean allOwnersChecked = true;  // ...every monitor of the cycle, in every sample it was seen in
    }

    private final Map<String, Cycle> cycles = new LinkedHashMap<>();
    private int lastIndex, prevKnown = -2;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (!s.threadsKnown) return;   // no thread dump: neither seen nor gone; the counters check continuity across the gap
        int before = prevKnown;
        prevKnown = s.index;
        lastIndex = s.index;
        Map<Long, Long> waitsFor = new HashMap<>();
        for (ThreadSample t : s.threads) if (t.info.lockOwnerId >= 0) waitsFor.put(t.info.id, t.info.lockOwnerId);

        Set<String> seen = new HashSet<>();
        for (Long startId : waitsFor.keySet()) {
            List<Long> path = cycleFrom(startId, waitsFor);
            if (path == null) continue;
            int checked = ownersHold(path, waitsFor, s);
            if (checked < 0) continue;   // an owner's own record does not hold the monitor: it changed hands between reading the threads (older files)
            String key = path.stream().map(id -> { ThreadSample w = s.byId.get(id); return id + ":" + (w == null ? "?" : w.info.lockClass + "@" + w.info.lockId); })
                    .sorted().collect(Collectors.joining(","));
            if (!seen.add(key)) continue;
            Cycle c = cycles.get(key);
            if (c == null) {
                if (cycles.size() >= 500) continue;
                c = describe(key, path, s);
                cycles.put(key, c);
            }
            long cpu = path.stream().mapToLong(id -> s.byId.containsKey(id) ? s.byId.get(id).cpuMs : 0).sum();
            boolean known = path.stream().allMatch(id -> s.byId.containsKey(id) && s.byId.get(id).pausesKnown());
            boolean sameWait = path.stream().allMatch(id -> !s.byId.containsKey(id) || !s.byId.get(id).pausesKnown() || s.byId.get(id).uninterrupted());
            boolean consecutive = c.lastIndex == before;
            if (consecutive && sameWait) { c.run++; c.runCpu += cpu; c.runKnown &= known; }
            else {
                if (consecutive && c.run == c.longestRun) c.resolvedAt = s.ts;   // the threads got their locks, then collided again
                c.run = 1; c.runCpu = 0; c.runFirst = s.ts; c.runKnown = true;
            }
            c.lastIndex = s.index;
            if (checked > 0) c.ownersChecked = true;
            if (checked < path.size()) c.allOwnersChecked = false;
            if (c.run > c.longestRun) { c.longestRun = c.run; c.longestCpu = c.runCpu; c.longestFirst = c.runFirst; c.longestKnown = c.runKnown; }
            if (c.run == c.longestRun) c.longestLast = s.ts;
        }
        for (Cycle c : cycles.values())
            if (c.lastIndex == before && !seen.contains(c.key) && c.run == c.longestRun) c.resolvedAt = s.ts;
    }

    /**
     * With &lt;holds&gt; in the file: checks that each monitor in the cycle is held by the thread its waiter names.
     * -1 when one is not (an artifact of reading threads one at a time, as older files do), the number of monitors checked otherwise
     * (0 without &lt;holds&gt;, or for java.util.concurrent locks, which have no owner side in the file).
     */
    private static int ownersHold(List<Long> path, Map<Long, Long> waitsFor, Sample s) {
        if (!s.snap.holdsLogged) return 0;
        int checked = 0;
        for (Long id : path) {
            ThreadSample w = s.byId.get(id), o = s.byId.get(waitsFor.get(id));
            if (w == null || o == null || !w.info.isBlocked()) continue;
            if (!o.info.holds(w.info.lockId)) return -1;
            checked++;
        }
        return checked;
    }

    /** The cycle starting at a thread, or null when following the owners does not lead back to it. */
    private static List<Long> cycleFrom(Long start, Map<Long, Long> waitsFor) {
        List<Long> path = new ArrayList<>();
        Long c = start;
        while (c != null && !path.contains(c) && path.size() < 64) { path.add(c); c = waitsFor.get(c); }
        return c != null && c.equals(start) ? path : null;
    }

    private static Cycle describe(String key, List<Long> path, Sample s) {
        Cycle c = new Cycle();
        c.key = key;
        c.size = path.size();
        List<String> subject = new ArrayList<>();
        for (Long id : path) {
            ThreadSample ts = s.byId.get(id);
            if (ts == null) continue;
            ThreadInfo w = ts.info;
            c.threads.add(new String[]{w.name, "waits for " + w.lockInstance() + ", held by " + w.lockOwner
                    + (w.appFrame != null ? ", in " + w.appFrame : w.topFrame != null ? ", in " + w.topFrame : "")});
            if (w.appFrame != null) c.code.add(Names.shortMethod(Names.method(w.appFrame)));
            subject.add(ts.group + " / " + (w.lockClass == null ? "?" : Names.simpleName(w.lockClass)));
        }
        Collections.sort(subject);
        c.subject = String.join(" + ", subject);
        return c;
    }

    private static String step(Cycle c) {
        return c.code.isEmpty() ? "Make the threads in it take their locks in the same order" : "Take the locks in the same order in " + String.join(" and ", c.code);
    }

    /** A cycle that only the last sample of the run shows, with every monitor confirmed on the owner's side. */
    private static Finding lastSample(Cycle c, RunInfo run) {
        Finding f = Finding.warning(LAST_SAMPLE, "Probable deadlock between " + c.size + " threads in the last sample of the run");
        for (String[] t : c.threads) f.code(t[0], t[1]);
        return f.fact("Seen", "in the last sample only, " + Fmt.time(run.end()))
                .fact("Owner side", "confirmed: each owner's own record holds the monitor the other thread waits for")
                .detail("One sample is normally not enough, because older trend files read the threads one at a time. Here every thread in the cycle holds the "
                        + "monitor the next one waits for, by its own record, so they were stuck at that moment. There is no later sample to show whether "
                        + "it lasted: if the application was restarted right after, this is the likely reason.")
                .action(step(c) + ".")
                .impact("these threads were stuck at the last sample")
                .seen(run.end(), run.end())
                .about(c.subject);
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        for (Cycle c : cycles.values()) {
            if (c.longestRun < MIN_SAMPLES) {
                // seen once: can be an artifact, unless it is the run's last sample and every owner's record confirms it
                if (c.lastIndex == lastIndex && c.allOwnersChecked) out.add(lastSample(c, run));
                continue;
            }
            if (!c.longestKnown && c.longestCpu > MAX_CPU_MS * c.size * (c.longestRun - 1)) continue; // no counters, and the threads kept working
            boolean open = c.lastIndex == lastIndex && c.run == c.longestRun;
            String why = "Older trend files read the threads one at a time, so a cycle in a single sample can be an artifact. "
                    + "This one had the same threads waiting for the same lock instances in " + c.longestRun + " samples in a row"
                    + (c.longestKnown ? ", and none of them blocked or waited again in between: they never got their lock, so they were stuck all that time."
                                      : " without using CPU.");
            Finding f = open
                    ? Finding.critical(DEADLOCK, "Deadlock between " + c.size + " threads").detail(why + " A real deadlock lasts until the JVM restarts.")
                    : Finding.warning(CYCLE, "Lock cycle between " + c.size + " threads that resolved itself")
                            .detail(why + " It went away, so the locks have timeouts or one thread gave up: a lock-order problem rather than a permanent deadlock.");
            for (String[] t : c.threads) f.code(t[0], t[1]);
            f.action(step(c) + (open ? "; until then only a restart frees the threads." : "."))
                    .impact(open ? "these threads, and every request that needs their locks, stay stuck until the restart" : null)
                    .seen(c.longestFirst, c.longestLast);
            if (open) f.deadline(c.longestLast, "threads are deadlocked");
            out.add(f.fact("Seen", c.longestRun + " samples in a row, " + Fmt.time(c.longestFirst) + " – " + Fmt.time(c.longestLast))
                    .fact("Owner side", c.ownersChecked ? "confirmed: each owner's own record holds the monitor the other thread waits for" : null)
                    .fact("Stuck all that time", c.longestKnown ? "yes: their blocked/waiting counts did not move" : "probably: no CPU used (the log has no blocked/waiting counts)")
                    .fact("CPU used by these threads", Fmt.ms(c.longestCpu) + " in that time")
                    .fact("Resolved", open ? "no, still there at the last sample of the run" : c.resolvedAt > 0 ? "yes, gone at " + Fmt.time(c.resolvedAt) : "yes")
                    .about(c.subject));
        }
    }
}
