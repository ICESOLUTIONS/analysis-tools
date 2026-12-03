package com.icesolutions.tools.trendanalyser.analysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;

/** Turns the snapshots of one run into {@link Sample}s; remembers the previous snapshot for the deltas. */
final class SampleBuilder {

    private int index;
    private Snapshot prev;
    /** Per thread id, its counters at the last snapshot that had a thread dump (see {@link #COUNTERS}), and when that was. */
    private Map<Long, long[]> prevCounters = new HashMap<>();
    private long prevDumpTs = -1, elapsed, prevDumpElapsed;   // elapsed: how long the JVM ran since the first snapshot
    /** Index of each counter in the arrays of {@link #prevCounters}. */
    private static final int CPU = 0, BLOCKED_COUNT = 1, WAITED_COUNT = 2, ALLOCATED = 3, BLOCKED_MS = 4, WAITED_MS = 5, COUNTERS = 6;
    /** Thread groups seen in application code so far in this run: their threads are the application's. */
    private final Set<String> appGroups = new HashSet<>();
    /** Per application thread group: CPU its threads used that no sample has caught in application code yet. */
    private final Map<String, Long> unseenCpu = new HashMap<>();
    /** A live class histogram came with the previous snapshot, and its full GC has not shown in the GC counters yet. */
    private boolean histogramGcDue;

    Sample next(Snapshot s) {
        long dt = prev != null ? Snapshot.between(prev, s) : 0;
        elapsed += dt;
        boolean interval = prev != null && dt > 0;
        // a block the writer left out makes its numbers unknown; GC deltas need <memory> at both ends of the interval
        boolean gcKnown = interval && s.memoryLogged && prev.memoryLogged && !s.gcs.isEmpty() && !prev.gcs.isEmpty();
        // per-thread amounts count from the last snapshot that had a thread dump, which need not be the previous one
        long threadDt = s.threadsLogged && prevDumpTs >= 0 ? Math.max(0, elapsed - prevDumpElapsed) : 0;
        boolean threadDeltas = threadDt > 0;

        // GC since the previous sample
        long gcMs = 0, fullGcs = 0, fullGcMs = 0, histogramGcs = 0, histogramGcMs = 0;
        if (gcKnown) {
            for (Map.Entry<String, long[]> e : s.gcs.entrySet()) {
                long[] c = e.getValue(), p = prev.gcs.get(e.getKey());
                if (p == null || c[1] < p[1]) continue;
                gcMs += c[1] - p[1];
                String name = e.getKey();
                if (Snapshot.isFullGc(name) && c[0] > p[0]) {
                    fullGcs += c[0] - p[0];
                    fullGcMs += c[1] - p[1];
                }
            }
        }
        // a live class histogram runs a full GC of its own; it shows in the counters of the snapshot it came with, or of the next one
        if (fullGcs > 0 && (s.histogramLive || histogramGcDue)) {
            histogramGcs = 1;
            histogramGcMs = fullGcMs / fullGcs;
            fullGcs--;
            fullGcMs -= histogramGcMs;
            histogramGcDue = false;
        } else histogramGcDue = s.histogramLive;

        // threads
        List<ThreadSample> threads = new ArrayList<>(s.threads.size());
        Map<Long, ThreadSample> byId = new HashMap<>();
        Map<Long, long[]> countersNow = new HashMap<>(s.threads.size() * 2);
        for (ThreadInfo th : s.threads) {
            long[] c = new long[COUNTERS];
            c[CPU] = th.cpu; c[BLOCKED_COUNT] = th.blockedCount; c[WAITED_COUNT] = th.waitedCount;
            c[ALLOCATED] = th.allocated; c[BLOCKED_MS] = th.blockedMs; c[WAITED_MS] = th.waitedMs;
            countersNow.put(th.id, c);
            // the counters from the last snapshot with a thread dump: amounts (CPU, bytes, ms) are for the time since then,
            // and a thread that never paused since then is still in the same work
            long[] p = prevCounters.get(th.id);
            long d = threadDeltas ? Math.max(0, delta(c, p, CPU, threadDt * 4)) : 0;
            long a = threadDeltas ? delta(c, p, ALLOCATED, Long.MAX_VALUE) : -1;
            long b = threadDeltas ? delta(c, p, BLOCKED_MS, threadDt * 2) : -1, w = threadDeltas ? delta(c, p, WAITED_MS, threadDt * 2) : -1;
            long pauses = -1, blockedTimes = -1;
            if (p != null && c[BLOCKED_COUNT] >= p[BLOCKED_COUNT] && c[WAITED_COUNT] >= p[WAITED_COUNT] && p[BLOCKED_COUNT] >= 0 && p[WAITED_COUNT] >= 0) {
                blockedTimes = c[BLOCKED_COUNT] - p[BLOCKED_COUNT];
                pauses = blockedTimes + c[WAITED_COUNT] - p[WAITED_COUNT];
            }
            String raw = Names.request(th.name);
            Names.RequestName rn = raw == null ? null : Names.requestName(raw);
            String request = rn == null ? null : rn.text();
            String group = Names.group(th.name);
            if (th.inApp()) appGroups.add(group);
            ThreadSample ts = new ThreadSample(th, group, d, th.inApp() ? appPath(th.frames) : List.of(),
                    request, request == null ? null : Names.endpoint(request), request == null && !th.ignored ? Names.task(th.name) : null, pauses, blockedTimes, a, b, w,
                    rn == null ? null : rn.id(), rn == null || rn.start() < 0 ? -1 : started(rn.start(), s));
            threads.add(ts);
            byId.put(th.id, ts);
        }
        // totals: all threads, and the application's (the thread groups that run application code)
        long cpu = 0, alloc = -1, appBlocked = -1, appBlockedTimes = -1;
        for (ThreadSample t : threads) {
            boolean app = appGroups.contains(t.group);
            cpu += t.cpuMs;
            if (t.allocBytes >= 0) {
                alloc = Math.max(0, alloc) + t.allocBytes;
            }
            if (t.blockedMs >= 0 && app) appBlocked = Math.max(0, appBlocked) + t.blockedMs;
            if (app && t.pausesKnown()) appBlockedTimes = Math.max(0, appBlockedTimes) + t.blockedTimes;
        }
        if (threadDeltas) creditCpu(threads, threadDt);
        long processCpuMs = interval && s.processCpuNs >= 0 && prev.processCpuNs >= 0 && s.processCpuNs >= prev.processCpuNs
                ? (s.processCpuNs - prev.processCpuNs) / 1_000_000 : -1;

        Sample sample = new Sample(index++, s.ts, dt, s, prev, threads, byId, s.threadsLogged, threadDt, cpu, gcKnown, gcMs, fullGcs, fullGcMs,
                histogramGcs, histogramGcMs, alloc, appBlocked, appBlockedTimes, interval ? Requests.between(prev, s) : null, processCpuMs);
        prev = s;
        if (s.threadsLogged) { prevCounters = countersNow; prevDumpTs = s.ts; prevDumpElapsed = elapsed; }
        return sample;
    }

    /**
     * Sets {@link ThreadSample#creditCpuMs}: the CPU to credit to what each thread was doing when sampled.
     * <p>
     * A thread's own CPU says what its code used only when the thread worked through the whole interval. A pool
     * thread that served many short requests is idle at most samples, and what it used would never reach the
     * application code that used it. So the CPU of an application thread group's threads that were not caught running
     * application code is shared among the threads of that group that were: those are the short work a sample did
     * catch. A thread that worked through the whole interval keeps exactly its own CPU and takes no share. When no
     * thread can take it, the CPU waits for the next sample that has one. Over a run, what is credited adds up to
     * what the group's threads used; how it is split among the work that was caught is an estimate.
     */
    private void creditCpu(List<ThreadSample> threads, long threadDt) {
        Map<String, Double> takers = new HashMap<>();   // per group: summed weights of the threads that take a share
        for (ThreadSample t : threads) {
            if (!appGroups.contains(t.group)) { t.creditCpuMs = t.cpuMs; continue; }
            if (caughtRunning(t, threadDt)) {
                t.creditCpuMs = t.cpuMs;
                double w = shareWeight(t, threadDt);
                if (w > 0) takers.merge(t.group, w, Double::sum);
            } else if (t.cpuMs > 0) unseenCpu.merge(t.group, t.cpuMs, Long::sum);
        }
        for (ThreadSample t : threads) {
            Double total = takers.get(t.group);
            Long unseen = unseenCpu.get(t.group);
            if (total == null || unseen == null || !caughtRunning(t, threadDt)) continue;
            t.creditCpuMs += Math.round(unseen * shareWeight(t, threadDt) / total);
        }
        takers.keySet().forEach(unseenCpu::remove);
    }

    /** A request's start on the clock of the run: it was taken with the clock as set then. */
    private static long started(long start, Snapshot s) { return s.clockBack > 0 && start <= s.ts - s.clockBack ? start + s.clockBack : start; }

    /** In application code and running: not in a native wait, unless its own CPU shows that the native code works. */
    private static boolean caughtRunning(ThreadSample t, long threadDt) {
        return t.inApp() && t.info.isRunnable() && (!t.info.inNative() || t.cpuMs >= threadDt / 2);
    }

    /**
     * How much of its group's unseen CPU a thread caught in application code takes. None when it worked through the
     * whole interval (it never paused, or its request started before the interval): its own CPU is all it used.
     * Otherwise more the less of the interval its own CPU fills.
     */
    private double shareWeight(ThreadSample t, long threadDt) {
        if (t.uninterrupted() || (t.requestStart >= 0 && t.requestStart <= prevDumpTs)) return 0;
        return Math.max(0, 1 - (double) t.cpuMs / threadDt);
    }

    /**
     * Growth of a counter since the previous thread dump; for a thread that is new since then, everything it counted
     * (it all happened in this interval). -1 when unknown: not in the file, the counter went backwards (a recycled
     * thread id), or the growth is beyond {@code max}.
     */
    private static long delta(long[] now, long[] prev, int i, long max) {
        if (now[i] < 0) return -1;
        long d = prev == null ? now[i] : prev[i] < 0 || now[i] < prev[i] ? -1 : now[i] - prev[i];
        return d > max ? -1 : d;
    }

    /** Application methods on the stack, caller first, repeated calls of the same method collapsed. */
    private static List<String> appPath(List<String> frames) {
        List<String> path = new ArrayList<>();
        for (int k = frames.size() - 1; k >= 0; k--) {
            String f = frames.get(k);
            if (!Names.isApp(f)) continue;
            String m = Names.method(f);
            if (path.isEmpty() || !path.get(path.size() - 1).equals(m)) path.add(m);
        }
        return path;
    }
}
