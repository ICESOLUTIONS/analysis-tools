package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Allocation: bytes allocated per second by all threads and by the application's threads (the thread groups that run
 * application code), and which endpoints and thread groups allocate most. Allocation is what makes GC work. A thread's bytes since the previous sample are
 * credited to what it was doing at the sample, so per endpoint it is an estimate; it is exact for a thread that
 * worked on one request the whole interval.
 */
public final class AllocationCheck implements Check {
    private static final String APP = Settings.get().appPrefix() + "*";
    static final ChartDef CHART = new ChartDef("alloc", ChartDef.MEMORY, "Allocation rate", "bps", 35);
    public static final Metric RATE = Metric.of("allocRate", "Allocation rate", "bps", 52).notable(1 << 20).column("Allocation").byLoad();

    private final DoubleList all = new DoubleList(), app = new DoubleList(), totalRate = new DoubleList();
    private final Tally byWork = new Tally(1);
    private long bytes, appBytes, wallMs;
    private long totalBytes, totalMs, endedBytes, comparedBytes;   // from the JVM's own total, which counts threads that ended between two samples too
    private boolean has;
    private final com.icesolutions.tools.trendanalyser.analysis.AppTotals appAlloc = new com.icesolutions.tools.trendanalyser.analysis.AppTotals(t -> t.allocBytes);

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        appAlloc.add(s, s.threadDeltasKnown && s.allocBytes >= 0);
        long total = s.prev != null && s.snap.allocatedTotal >= 0 && s.prev.allocatedTotal >= 0 && s.snap.allocatedTotal >= s.prev.allocatedTotal
                ? s.snap.allocatedTotal - s.prev.allocatedTotal : -1;
        if (total >= 0 && s.hasInterval()) {
            totalBytes += total;
            totalMs += s.dt;
            if (s.threadDeltasKnown && s.threadDt == s.dt && s.allocBytes >= 0) { endedBytes += Math.max(0, total - s.allocBytes); comparedBytes += total; }
        }
        totalRate.add(total >= 0 && s.hasInterval() ? 1000.0 * total / s.dt : Double.NaN);
        if (!s.threadDeltasKnown || s.allocBytes < 0) { all.add(Double.NaN); app.add(Double.NaN); return; }
        has = true;
        all.add(1000.0 * s.allocBytes / s.threadDt);
        app.add(s.threadDt);
        bytes += s.allocBytes;
        wallMs += s.threadDt;
        byWork(s).forEach((k, v) -> byWork.add(k, v));
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (totalMs > 0) out.series(CHART, "allocTotal", "All threads, also those that ended between samples", 3, totalRate.toArray());
        if (!has || wallMs == 0) return;
        double[] rate1 = app.toArray(), bytesOfApp = appAlloc.values();
        for (int i = 0; i < rate1.length; i++) if (!Double.isNaN(rate1[i])) { appBytes += (long) bytesOfApp[i]; rate1[i] = 1000.0 * bytesOfApp[i] / rate1[i]; }
        out.threadSeries(CHART, "allocAll", "All threads", 1, all.toArray());
        out.threadSeries(CHART, "allocApp", "Threads that run " + APP + " code", 2, rate1);
        double rate = totalMs > 0 ? 1000.0 * totalBytes / totalMs : 1000.0 * bytes / wallMs;
        out.tile("Allocation", rate, "bps", Fmt.pct1(bytes > 0 ? 100.0 * appBytes / bytes : 0) + " by threads that run " + APP + " code"
                + (comparedBytes > 0 ? "; " + Fmt.pct1(100.0 * endedBytes / comparedBytes) + " by threads that ended between samples" : ""));
        out.metric(RATE, rate);
        Table t = Table.of("Allocation by endpoint or thread group (est.)",
                        "Bytes allocated since the previous sample, credited to the request the thread had at the sample. A thread that was between requests "
                                + "at the sample is under its thread group: for a pool, that row is the allocation of short requests no sample caught.")
                .col("Endpoint / thread group", "code").col("Allocated", "bytes").col("Per second", "bps")
                .mergeByKey(1, "Allocated", Agg.SUM);
        for (Map.Entry<String, long[]> e : byWork.sortedBy(0)) t.row(e.getKey(), e.getValue()[0], 1000.0 * e.getValue()[0] / wallMs);
        out.table(t);
    }

    /** Bytes allocated in the interval before a sample, per endpoint (requests) or thread group. Empty when the file has no allocation. */
    static Map<String, Long> byWork(Sample s) {
        Map<String, Long> m = new HashMap<>();
        for (ThreadSample t : s.threads) if (t.allocBytes > 0) m.merge(t.endpointOrGroup(), t.allocBytes, Long::sum);
        return m;
    }

    /** The biggest allocators as lines: "GET /api/report/{id}/xlsx: 1.20 GB (45 %)". */
    static List<String> top(Tally t, int n) {
        long total = t.total(0);
        return t.sortedBy(0).stream().limit(n)
                .map(e -> e.getKey() + ": " + Fmt.bytes(e.getValue()[0]) + (total > 0 ? Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / total) : ""))
                .toList();
    }
}
