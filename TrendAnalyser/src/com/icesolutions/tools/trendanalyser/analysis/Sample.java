package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.model.Snapshot;

/**
 * One snapshot as the checks see it: the raw data plus what is derived once for all checks
 * (CPU and GC since the previous sample, application call paths, requests).
 */
public final class Sample {
    /** Position in the run, 0 for the first sample. */
    public final int index;
    /** Time of the sample, and how long the JVM ran since the previous one, ms (0 for the first). */
    public final long ts, dt;
    public final Snapshot snap;
    /** The previous snapshot of the run, null for the first. */
    public final Snapshot prev;
    public final List<ThreadSample> threads;
    public final Map<Long, ThreadSample> byId;
    /**
     * False when this snapshot has no thread dump (&lt;threads&gt; left out): {@link #threads} is empty because the
     * threads are unknown, not because there are none. Per-thread amounts (CPU, allocation, blocked time) also need
     * an earlier snapshot with a dump to count from: {@link #threadDeltasKnown}.
     */
    public final boolean threadsKnown, threadDeltasKnown;
    /**
     * The time the per-thread amounts cover, ms: since the last snapshot that had a thread dump. That is {@link #dt}
     * when every snapshot has one, and longer when dumps are only in some snapshots. 0 when
     * {@link #threadDeltasKnown} is false. Divide per-thread amounts by this, not by {@link #dt}.
     */
    public final long threadDt;
    /** CPU used in {@link #threadDt} by all threads, ms. For the application's threads see {@link AppTotals}. */
    public final long cpuMs;
    /** False when GC numbers since the previous sample are unknown (first sample, &lt;memory&gt; left out at either end). */
    public final boolean gcKnown;
    /**
     * Time in GC since the previous sample, and how many full (stop-the-world) collections and how long they took.
     * The full GC that a live class histogram of the trend writer runs is not in {@link #fullGcs} and
     * {@link #fullGcMs} (it is in {@link #gcMs}: the application did pause); see {@link #histogramGcs}.
     */
    public final long gcMs, fullGcs, fullGcMs;
    /** Full GCs since the previous sample that a live class histogram ran, and how long they took. */
    public final long histogramGcs, histogramGcMs;
    /** Bytes allocated in {@link #threadDt} by all threads; -1 when not in the file. */
    public final long allocBytes;
    /** ms that the application's threads spent BLOCKED on monitors in {@link #threadDt}, summed; -1 when not in the file. */
    public final long appBlockedMs;
    /** How often the application's threads blocked on a monitor in {@link #threadDt}; -1 when not in the file. */
    public final long appBlockedTimes;
    /** What the web server counted since the previous sample; null when unknown. */
    public final Requests requests;
    /** CPU used by the whole JVM process since the previous sample (Java threads, GC, JIT), ms; -1 when not in the file. */
    public final long processCpuMs;

    Sample(int index, long ts, long dt, Snapshot snap, Snapshot prev, List<ThreadSample> threads, Map<Long, ThreadSample> byId,
           boolean threadsKnown, long threadDt, long cpuMs, boolean gcKnown, long gcMs, long fullGcs, long fullGcMs,
           long histogramGcs, long histogramGcMs, long allocBytes, long appBlockedMs, long appBlockedTimes, Requests requests, long processCpuMs) {
        this.index = index;
        this.ts = ts;
        this.dt = dt;
        this.snap = snap;
        this.prev = prev;
        this.threads = threads;
        this.byId = byId;
        this.threadsKnown = threadsKnown;
        this.threadDt = threadDt;
        this.threadDeltasKnown = threadDt > 0;
        this.cpuMs = cpuMs;
        this.gcKnown = gcKnown;
        this.gcMs = gcMs;
        this.fullGcs = fullGcs;
        this.fullGcMs = fullGcMs;
        this.histogramGcs = histogramGcs;
        this.histogramGcMs = histogramGcMs;
        this.allocBytes = allocBytes;
        this.appBlockedMs = appBlockedMs;
        this.appBlockedTimes = appBlockedTimes;
        this.requests = requests;
        this.processCpuMs = processCpuMs;
    }

    public boolean isFirst() { return index == 0; }

    /** True when there is a previous sample, so "since the previous sample" numbers (GC, process CPU, requests) mean something. */
    public boolean hasInterval() { return index > 0 && dt > 0; }
}
