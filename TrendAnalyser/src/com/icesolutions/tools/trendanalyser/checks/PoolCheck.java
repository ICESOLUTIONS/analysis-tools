package com.icesolutions.tools.trendanalyser.checks;

import java.util.LinkedHashMap;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.model.ServiceInfo;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/** Server thread pools (e.g. the web server): busy, queued, saturated. */
public final class PoolCheck implements Check {
    static final double SATURATED = 0.9;   // busy threads at this share of the maximum

    static final Kind SATURATION = Kind.problem("pool-saturated", "Thread pool saturated");
    static final Kind QUEUED = Kind.problem("pool-queued", "Work queued in thread pool");
    public static final Metric PEAK_BUSY = Metric.of("peakBusy", "Peak busy web server threads", "int", 75).chartWith(Charts.RUN_REQUESTS, "Busy web server threads").byLoad();

    /** Per pool: busy, size, queued, max; one value per sample. */
    private final Map<String, DoubleList[]> pools = new LinkedHashMap<>();
    private int samples;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("server"); }

    @Override
    public void onSample(Sample s) {
        for (ServiceInfo svc : s.snap.services) {
            DoubleList[] l = pools.computeIfAbsent(svc.name, k -> {
                DoubleList[] lists = {new DoubleList(), new DoubleList(), new DoubleList(), new DoubleList()};
                for (DoubleList d : lists) d.fill(samples);   // the pool appeared later in the run
                return lists;
            });
            l[0].add(svc.busy());
            l[1].add(svc.count);
            l[2].add(svc.queued);
            l[3].add(svc.capacity());   // the most that can serve requests: Jetty's acceptors and selectors never do
        }
        samples++;
        for (DoubleList[] l : pools.values()) for (DoubleList d : l) d.fill(samples);
    }

    private static Evidence poolEvidence(String name) {
        return Evidence.series(name + " pool", "int", "svc:" + name + ":busy", "svc:" + name + ":queued", "svc:" + name + ":max");
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        double peakBusy = Double.NaN;
        long[] t = run.times();
        for (Map.Entry<String, DoubleList[]> e : pools.entrySet()) {
            String name = e.getKey();
            double[] busy = e.getValue()[0].toArray(), size = e.getValue()[1].toArray(), queued = e.getValue()[2].toArray(), max = e.getValue()[3].toArray();
            ChartDef chart = Charts.pool(name);
            out.series(chart, "svc:" + name + ":busy", "Busy", 1, busy);
            out.series(chart, "svc:" + name + ":size", "Pool size", 3, size);
            out.series(chart, "svc:" + name + ":queued", "Queued", 2, queued);
            out.series(chart, "svc:" + name + ":max", "Most that can serve requests", 7, true, max);
            double b = Stats.max(busy);
            if (!Double.isNaN(b) && (Double.isNaN(peakBusy) || b > peakBusy)) peakBusy = b;

            int queuedSamples = 0, saturated = 0;
            double queuedMax = 0, busyMax = 0;
            long queuedTs = 0, queuedFirst = 0, queuedLast = 0, saturatedTs = 0, saturatedFirst = 0, saturatedLast = 0;
            for (int i = 0; i < t.length; i++) {
                if (queued[i] > 0) { if (queuedSamples++ == 0) queuedFirst = t[i]; queuedLast = t[i]; if (queued[i] > queuedMax) { queuedMax = queued[i]; queuedTs = t[i]; } }
                if (max[i] > 0 && busy[i] >= SATURATED * max[i]) {
                    if (saturated++ == 0) saturatedFirst = t[i];
                    saturatedLast = t[i];
                    if (busy[i] > busyMax) { busyMax = busy[i]; saturatedTs = t[i]; }
                }
            }
            if (saturated > 0)
                out.add(Finding.warning(SATURATION, name + " pool saturated in " + Fmt.count(saturated, "sample"))
                        .fact("Pool", name)
                        .fact("Busy threads", Fmt.f("up to %.0f, at %s", busyMax, Fmt.time(saturatedTs)))
                        .fact("Samples", saturated)
                        .detail("90 % or more of the threads that can serve requests were busy; new work has to wait.")
                        .action("See what kept the threads busy at " + Fmt.time(saturatedTs) + ": long-running requests, lock waits, or requests waiting for a resource. "
                                + "A larger pool only helps when the work itself is fast.")
                        .impact("new requests had to wait for a free thread")
                        .share((double) saturated / t.length, "of the samples")
                        .rate(100.0 * saturated / t.length, "pct")
                        .seen(saturatedFirst, saturatedLast)
                        .evidence(poolEvidence(name))
                        .about(name));
            if (queuedSamples > 0)
                out.add(Finding.of(queuedSamples > 3 ? Severity.WARNING : Severity.INFO, QUEUED, name + ": work queued in " + Fmt.count(queuedSamples, "sample"))
                        .fact("Pool", name)
                        .fact("Queued", Fmt.f("up to %.0f, at %s", queuedMax, Fmt.time(queuedTs)))
                        .fact("Samples", queuedSamples)
                        .detail("Queued work waits for a free thread.")
                        .action("See what kept the pool's threads busy at " + Fmt.time(queuedTs) + ".")
                        .share((double) queuedSamples / t.length, "of the samples")
                        .rate(100.0 * queuedSamples / t.length, "pct")
                        .seen(queuedFirst, queuedLast)
                        .partOf("the same pool", SATURATION)
                        .evidence(poolEvidence(name))
                        .about(name));
        }
        out.metric(PEAK_BUSY, peakBusy);
    }
}
