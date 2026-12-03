package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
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
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * CPU-bound loops: a thread that stays busy (at least half a core) in the same application code over several
 * samples. The loop method is the deepest method all those stacks share, even when the deepest frame changes
 * every sample (the loop calls different methods). Samples are minutes apart, so a worker that runs many short
 * jobs through the same code looks the same; it is only one loop when the thread never paused in between
 * ({@link ThreadSample#uninterrupted()}).
 */
public final class LoopCheck implements Check {
    static final double HOT = 0.5;          // share of one core in the interval
    static final int MIN_SAMPLES = 3;       // samples in a row
    static final long WARN_AFTER_MS = 30 * 60_000L;

    static final Kind LOOP = Kind.problem("cpu-loop", "CPU-bound loops");

    /** A thread followed while it stays hot. */
    private static final class Loop {
        List<String> common;   // application methods all samples so far share, caller first
        String who, whoId, leaf;   // the request (and its id, when the name has one) or thread group; the top frame at the last sample
        int samples;
        long first, last, cpuMs, pauses;
        boolean stillRunning, pausesKnown = true;

        /** Certainly one piece of work: the thread never blocked or waited between the samples. */
        boolean oneLoop() { return pausesKnown && pauses == 0; }

        String method() { return common.get(common.size() - 1); }

        long duration() { return last - first; }
    }

    private final Map<Long, Loop> open = new HashMap<>();   // per thread id
    private final List<Loop> found = new ArrayList<>();

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (!s.threadDeltasKnown && !s.isFirst()) return;   // CPU per thread unknown: followed loops carry on
        Set<Long> hot = new HashSet<>();
        if (s.threadDeltasKnown) {
            for (ThreadSample t : s.threads) {
                if (!t.inApp() || !t.info.isRunnable() || t.cpuMs < HOT * s.threadDt) continue;
                hot.add(t.info.id);
                follow(t, s.ts);
            }
        }
        for (Iterator<Map.Entry<Long, Loop>> it = open.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Loop> e = it.next();
            if (!hot.contains(e.getKey())) { end(e.getValue(), false); it.remove(); }
        }
    }

    private void follow(ThreadSample t, long ts) {
        String who = t.request != null ? t.request : t.endpointOrGroup();
        Loop l = open.get(t.info.id);
        if (l != null) {
            int c = 0;
            while (c < l.common.size() && c < t.path.size() && l.common.get(c).equals(t.path.get(c))) c++;
            if (c >= 1 && l.who.equals(who) && java.util.Objects.equals(l.whoId, t.requestId)) {
                l.common = new ArrayList<>(l.common.subList(0, c));
                l.samples++;
                l.last = ts;
                l.cpuMs += t.cpuMs;
                l.leaf = t.info.topFrame;
                if (t.pausesKnown()) l.pauses += t.pauses; else l.pausesKnown = false;
                return;
            }
            end(l, false);
        }
        l = new Loop();
        l.common = new ArrayList<>(t.path);
        l.who = who;
        l.whoId = t.requestId;
        l.leaf = t.info.topFrame;
        l.samples = 1;
        l.first = ts;
        l.last = ts;
        l.cpuMs = t.cpuMs;
        open.put(t.info.id, l);
    }

    /** Warning for a long, uninterrupted loop; info for a short one, or a busy stretch with pauses (maybe many jobs). */
    private static Severity severity(Loop l) {
        return l.duration() >= WARN_AFTER_MS && !(l.pausesKnown && l.pauses > 0) ? Severity.WARNING : Severity.INFO;
    }

    private void end(Loop l, boolean stillRunning) {
        if (l.samples < MIN_SAMPLES || l.common.isEmpty() || found.size() >= Tally.MAX_KEYS) return;
        l.stillRunning = stillRunning;
        found.add(l);
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        open.values().forEach(l -> end(l, true));
        open.clear();
        found.sort((a, b) -> Long.compare(b.duration(), a.duration()));

        Table t = Table.of("CPU-bound loops", "A thread that used at least half a core in " + MIN_SAMPLES + "+ samples in a row while staying inside the same application code. "
                        + "Loop method is the deepest method all those stacks share; it is where the repeated work is driven from. Paused = how often the thread "
                        + "blocked or waited in between: 0 means one uninterrupted piece of work; more can also be many shorter jobs through the same code.")
                .col("Loop method", "code").col("Thread / request", "code").col("First seen", "time").col("Busy for", "dur")
                .col("Samples", "int").col("CPU", "ms").col("Paused", "int").col("Busy in at the end", "code").col("Still running", "text")
                .mergeAsEvents("Busy for");
        for (Loop l : found)
            t.row(l.method(), l.who, l.first, l.duration(), l.samples, l.cpuMs, l.pausesKnown ? l.pauses : null, l.leaf == null ? "" : l.leaf, l.stillRunning ? "yes" : "")
                    .mark(severity(l));
        out.table(t);

        int cores = run.last().cpuCount;
        // uninterrupted loops first, so each method is described by its most certain occurrence
        found.sort((a, b) -> a.oneLoop() != b.oneLoop() ? (a.oneLoop() ? -1 : 1) : Long.compare(b.duration(), a.duration()));
        // one finding per method, and separately for uninterrupted loops and busy stretches with pauses
        Map<String, List<Loop>> byMethod = found.stream().collect(Collectors.groupingBy(l -> (l.pausesKnown && l.pauses > 0 ? "~" : "") + l.method(),
                LinkedHashMap::new, Collectors.toList()));
        byMethod.entrySet().stream().limit(5).forEach(e -> {
            Loop l = e.getValue().get(0);
            boolean repeatedJobs = l.pausesKnown && l.pauses > 0;
            Severity sev = severity(l);
            String what = repeatedJobs ? "Busy across samples in " : "CPU-bound loop in ";
            out.add(Finding.of(sev, LOOP, what + Names.shortMethod(l.method()) + (e.getValue().size() > 1 ? " (" + e.getValue().size() + " times)" : ""))
                    .code("Loop method", l.method())
                    .code("Thread / request", l.who)
                    .fact("From", Fmt.time(l.first))
                    .fact("Busy for", Fmt.dur(l.duration()) + ", " + Fmt.ms(l.cpuMs) + " CPU")
                    .fact("Paused in between", l.pausesKnown ? (l.pauses == 0 ? "never" : Fmt.count(l.pauses, "time")) : "not known")
                    .code("At the end in", l.leaf)
                    .fact("Occurrences", e.getValue().size())
                    .detail(l.oneLoop() ? "The thread used at least half a core in every interval and never blocked or waited in between: one piece of work, "
                                    + "driven from this method, even if the deepest frame changes."
                            : repeatedJobs ? "The thread used at least half a core in every interval, but blocked or waited in between, so this may be many shorter "
                                    + "jobs passing through the same code rather than one loop."
                            : "A thread stayed busy inside this method across several samples. The log has no blocked/waiting counts, so it is not certain that it is one loop.")
                    .action(sev == Severity.INFO ? null : "Check whether " + Names.shortMethod(l.method()) + " is meant to run this long in one go"
                            + (l.who.contains(" /") ? "; inside a web request it holds a server thread all that time." : "."))
                    .share(cores > 0 && run.end() > run.firstTs() ? (double) e.getValue().stream().mapToLong(x -> x.cpuMs).sum() / cores / (run.end() - run.firstTs()) : Double.NaN, "of the machine's CPU")
                    .seen(e.getValue().stream().mapToLong(x -> x.first).min().orElse(l.first), e.getValue().stream().mapToLong(x -> x.last).max().orElse(l.last))
                    .evidence(Evidence.series("CPU", "pct", "cpuPct", "appCpuPct", "cpuPct1", "appCpuPct1").sparkline(run.last().cpuCount > 0 ? "appCpuPct" : "appCpuPct1"))
                    .about(l.method()));
        });
    }
}
