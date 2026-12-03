package com.icesolutions.tools.trendanalyser.checks;

import java.util.LinkedHashMap;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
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
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Share of time spent in garbage collection, how often each collector runs, and (when the file has it) the
 * allocation behind it. The GC counters in the files are cumulative: per interval the analyser takes the difference
 * between two snapshots, and run totals are the last value minus the first.
 * <p>
 * Time divided by collections gives the mean pause per collection of each collector, per interval and for the run. The
 * files have no single pauses, but the longest one of an interval is at least the mean of a collector, and at least the
 * last collection when the file says how long that took. An interval in which GC stopped the application for
 * {@link #STOP_MS} or more, with one pause of {@link #PAUSE_MS} or more, is reported, and so is one spent mostly in GC.
 * A mean over the whole run is not: it hides the one long pause, and means little when it is made of many short ones.
 * A concurrent collector that starts a cycle in nearly every interval of the last hour while much of the heap is live
 * data is working without a break: the stage before full GCs.
 */
public final class GcCheck implements Check {
    static final double OVERHEAD_WARN_PCT = 5.0;   // average share of wall time in GC (critical from twice this)
    static final double SPIKE_PCT = 25.0;          // a single interval above this is reported
    static final long STOP_MS = 5000;              // ...and one with this much GC...
    static final long PAUSE_MS = 1000;             // ...when at least one pause in it took this long

    static final Kind OVERHEAD = Kind.problem("gc-overhead", "High GC overhead");
    static final Kind SPIKE = Kind.problem("gc-spike", "Long stops for GC");
    static final Kind NO_BREAK = Kind.problem("gc-concurrent", "Concurrent GC without a break");
    static final double BUSY_INTERVALS = 0.9;       // share of the last hour's intervals in which a concurrent cycle ran
    static final double LIVE_SHARE = 0.6;           // ...while this share of the heap limit is live data
    static final ChartDef PAUSE_CHART = new ChartDef("gc-pause", ChartDef.MEMORY, "Mean pause per collection, by collector", "ms", 32);
    static final String RUN_PAUSE_CHART = "Mean GC pause per collection, by collector";

    static Metric pauseMetric(String collector) {
        return Metric.of("gcPause:" + collector, collector + ": mean pause per collection", "ms", 53).chartWith(RUN_PAUSE_CHART, collector);
    }
    static final Metric LAST_HOUR = Metric.of("gcLast", "GC overhead in the last hour", "pct", 0).noChart();
    public static final Metric OVERHEAD_METRIC = Metric.of("gcAvg", "GC overhead", "pct", 50).notable(1).column("GC").byLoad().lastHour(LAST_HOUR);
    /** Collections per minute of each collector (G1: young and mixed in "G1 Young Generation", full GCs in "G1 Old Generation"). */
    static final ChartDef COUNT_CHART = new ChartDef("gc-count", ChartDef.MEMORY, "GC collections per minute, by collector", "num", 31);
    static final String RUN_COUNT_CHART = "GC collections per hour, by collector";

    /** A per-run metric for one collector; collectors differ per GC algorithm, so they are made from the names in the files. */
    static Metric countMetric(String collector) {
        return Metric.of("gcRate:" + collector, collector + " collections per hour", "num", 51).chartWith(RUN_COUNT_CHART, collector);
    }

    private final DoubleList pct = new DoubleList(), allocRate = new DoubleList();
    private final Tally alloc = new Tally(1);
    private long gcMs, wallMs, maxTs;
    private long firstTs = -1, lastTs, firstGcMs, lastGcMs;   // cumulative GC time at the first and last snapshot that has it
    private double maxPct;
    private final Map<String, DoubleList> perMinute = new LinkedHashMap<>();   // per collector, per sample
    private final Map<String, DoubleList> pause = new LinkedHashMap<>();       // per collector, per sample: mean ms per collection in the interval
    private final Map<String, long[]> counts = new LinkedHashMap<>();         // per collector: first count, its sample time, last count, its sample time, first and last GC time
    private String oldName;
    private double liveShare = Double.NaN;
    private long gcLow, wallLow;   // time in GC and wall time while the heap still had room (live share below HeapCheck.WORKING_HARD)
    private int samples;

    /** An interval in which GC stopped the application for long. {@code longest}: at least this long, in one pause; {@code measured} when the file has that pause. */
    private record Stop(long ts, long dt, long gcMs, long fullMs, long longest, boolean measured, double live, Map<String, Long> alloc, double allocRate) {
        double pct() { return 100.0 * gcMs / dt; }
    }

    private Stop worst;
    private int stops;
    private long stopMs, firstStop, lastStop;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("memory"); }

    @Override
    public void onSample(Sample s) {
        countPerCollector(s);
        long[] totals = s.snap.gcTotals();
        if (totals != null) {
            if (firstTs < 0) { firstTs = s.ts; firstGcMs = totals[0]; }
            lastTs = s.ts;
            lastGcMs = totals[0];
        }
        if (!s.gcKnown) { pct.add(Double.NaN); return; }
        double p = 100.0 * s.gcMs / s.dt;
        pct.add(p);
        if (!(liveShare >= HeapCheck.WORKING_HARD)) {
            gcLow += s.gcMs;
            wallLow += s.dt;
        }
        gcMs += s.gcMs;
        wallMs += s.dt;
        Map<String, Long> a = AllocationCheck.byWork(s);
        if (s.allocBytes >= 0) {
            allocRate.add(1000.0 * s.allocBytes / s.threadDt);
            a.forEach((k, v) -> alloc.add(k, v));
        }
        if (p > maxPct) { maxPct = p; maxTs = s.ts; }
        long[] pause = longestPause(s);
        if (p <= SPIKE_PCT && (s.gcMs < STOP_MS || pause[0] < PAUSE_MS)) return;
        stops++;
        stopMs += s.gcMs;
        if (firstStop == 0) firstStop = s.ts - s.dt;
        lastStop = s.ts;
        if (worst == null || s.gcMs > worst.gcMs)
            worst = new Stop(s.ts, s.dt, s.gcMs, s.fullGcMs, pause[0], pause[1] > 0, liveShare, a, s.allocBytes >= 0 ? 1000.0 * s.allocBytes / s.threadDt : Double.NaN);
    }

    /** {the longest single pause in the interval was at least this many ms, 1 when that is a measured pause and not a mean}. */
    private static long[] longestPause(Sample s) {
        long longest = 0, measured = 0;
        for (Map.Entry<String, long[]> e : s.snap.gcs.entrySet()) {
            if (e.getKey().contains("Cycles")) continue;   // a cycle of a concurrent collector is not a pause
            long[] c = e.getValue(), p = s.prev.gcs.get(e.getKey());
            if (p == null || c[0] <= p[0] || c[1] < p[1]) continue;
            long mean = (c[1] - p[1]) / (c[0] - p[0]), last = Math.min(c[1] - p[1], s.snap.lastGcMs.getOrDefault(e.getKey(), -1L));
            if (mean > longest) { longest = mean; measured = c[0] - p[0] == 1 ? 1 : 0; }
            if (last > longest) { longest = last; measured = 1; }
        }
        return new long[]{longest, measured};
    }

    /** Collections per minute of each collector in the interval before this sample (NaN when unknown), and the first and last count. */
    private void countPerCollector(Sample s) {
        int k = samples++;
        if (oldName == null) oldName = s.snap.oldGenName();
        double live = HeapCheck.liveShare(s.snap, oldName);
        if (!Double.isNaN(live)) liveShare = live;
        s.snap.gcs.forEach((name, c) -> {
            long[] fl = counts.computeIfAbsent(name, x -> new long[]{c[0], s.ts, c[0], s.ts, c[1], c[1]});
            fl[2] = c[0];
            fl[3] = s.ts;
            fl[5] = c[1];
            perMinute.computeIfAbsent(name, x -> { DoubleList d = new DoubleList(); for (int i = 0; i < k; i++) d.add(Double.NaN); return d; });
            pause.computeIfAbsent(name, x -> { DoubleList d = new DoubleList(); for (int i = 0; i < k; i++) d.add(Double.NaN); return d; });
        });
        perMinute.forEach((name, list) -> {
            long[] c = s.snap.gcs.get(name), p = s.gcKnown ? s.prev.gcs.get(name) : null;
            boolean known = c != null && p != null && c[0] >= p[0];
            list.add(known ? 60_000.0 * (c[0] - p[0]) / s.dt : Double.NaN);
            pause.get(name).add(known && c[0] > p[0] && c[1] >= p[1] ? (double) (c[1] - p[1]) / (c[0] - p[0]) : Double.NaN);
        });
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        int slot = 1;
        for (Map.Entry<String, DoubleList> e : perMinute.entrySet()) out.series(COUNT_CHART, "gcCount:" + e.getKey(), e.getKey(), slot++, e.getValue().toArray());
        counts.forEach((name, fl) -> { if (fl[3] > fl[1]) out.metric(countMetric(name), 3_600_000.0 * (fl[2] - fl[0]) / (fl[3] - fl[1])); });
        pauses(out);
        concurrentWithoutBreak(run, out);
        // the counters are cumulative: the average over the run is exact, also across stretches without <memory>
        if (firstTs >= 0 && lastTs > firstTs) { gcMs = lastGcMs - firstGcMs; wallMs = lastTs - firstTs; }
        double avg = wallMs > 0 ? 100.0 * gcMs / wallMs : Double.NaN;
        out.series(Charts.GC_TIME, "gcPct", "GC time", 1, pct.toArray());
        double last = Stats.mean(Stats.lastHour(run.times(), pct.toArray()));
        out.tile("GC overhead", avg, "pct", (Double.isNaN(last) ? "" : "last hour " + Fmt.pct1(last) + "; ") + "max " + Fmt.pct1(maxPct));   // left out when <memory> is not in the files
        out.metric(OVERHEAD_METRIC, avg);
        out.metric(LAST_HOUR, Double.isNaN(last) ? null : last);
        double[] rates = allocRate.toArray();
        double medianRate = Stats.median(rates);

        if (avg > OVERHEAD_WARN_PCT) {
            Finding f = Finding.of(avg > 2 * OVERHEAD_WARN_PCT ? Severity.CRITICAL : Severity.WARNING, OVERHEAD,
                            "High GC overhead: " + Fmt.pct1(avg) + " of the time on average")
                    .fact("In GC", Fmt.dur(gcMs) + " of " + Fmt.dur(wallMs))
                    .fact("Worst interval", Fmt.pct1(maxPct) + " at " + Fmt.time(maxTs));
            if (!alloc.isEmpty()) {
                f.fact("Allocation", Fmt.bytes(Stats.mean(rates)) + "/s on average");
                f.codeLines("Most allocation (est.)", AllocationCheck.top(alloc, 3));
            }
            if (wallLow < wallMs && (wallLow == 0 || 100.0 * gcLow / wallLow <= OVERHEAD_WARN_PCT))
                f.partOf(wallLow == 0 ? "the old generation was nearly full after GC all the time"
                        : "GC took " + Fmt.pct1(100.0 * gcLow / wallLow) + " of the time while the heap still had room", HeapCheck.LEAK, HeapCheck.HIGH);
            out.add(f.detail("Time in GC is time not spent on requests. Check the heap trend and the allocation rate.")
                    .action(alloc.isEmpty() ? "Check the heap trend first (a heap full of live data makes GC work constantly); otherwise the application allocates too much for this heap."
                            : "Check the heap trend first (a full heap makes GC work constantly); otherwise cut the allocation of the work listed under “Most allocation”.")
                    .share(avg / 100, "of the time the application stands still for GC")
                    .rate(avg, "pct")
                    .evidence(Evidence.series("Time in GC", "pct", "gcPct").sparkPeak()));
        }
        if (worst != null) out.add(stop(run, medianRate));
    }

    private Finding stop(RunInfo run, double medianRate) {
        Finding f = Finding.warning(SPIKE, "GC stopped the application for " + Fmt.ms(worst.gcMs) + " within " + Fmt.dur(worst.dt))
                .fact("When", "in the interval ending " + Fmt.time(worst.ts) + Fmt.f(" (%.0f %% of it)", worst.pct()))
                .fact("Longest pause in it", (worst.measured ? "" : "at least ") + Fmt.ms(worst.longest))
                .fact("Intervals like it", stops < 2 ? null : stops + ", " + Fmt.ms(stopMs) + " in total");
        if (!Double.isNaN(worst.allocRate)) {
            f.fact("Allocation then", Fmt.bytes(worst.allocRate) + "/s" + (medianRate > 0 ? Fmt.f(", %.1f× the median of the run", worst.allocRate / medianRate) : ""));
            Tally t = new Tally(1);
            worst.alloc.forEach((k, v) -> t.add(k, v));
            f.codeLines("Most allocation then (est.)", AllocationCheck.top(t, 3));
        }
        boolean full = worst.fullMs >= worst.gcMs / 2;
        if (worst.live >= HeapCheck.WORKING_HARD) f.partOf("the old generation was at " + Fmt.share(worst.live) + " of its limit after GC then", HeapCheck.LEAK, HeapCheck.HIGH);
        else if (full) f.partOf("full GCs took " + Fmt.ms(worst.fullMs) + " of it", FullGcCheck.FULL_GC);
        return f.detail("Every request that was running then took that much longer, or its part of it: a GC pause stops all threads.")
                .action(full ? "See the full GCs of this run: they caused the stop."
                        : "Turn on GC logging (-Xlog:gc*,safepoint): it says what the pause consisted of. Swapping and a machine without free CPU also make GC pauses long.")
                .impact("every request waits for the length of a pause")
                .rate(run.sampledHours() > 0 ? stopMs / run.sampledHours() : Double.NaN, "ms/h")
                .share(run.end() > run.firstTs() ? (double) stopMs / (run.end() - run.firstTs()) : Double.NaN, "of the run the application stood still in such intervals")
                .seen(firstStop, lastStop)
                .evidence(Evidence.series("Time in GC", "pct", "gcPct").sparkPeak());
    }

    /** Mean pause per collection: a chart per collector and a number per run. */
    private void pauses(RunOutput out) {
        int slot = 1;
        for (Map.Entry<String, DoubleList> e : pause.entrySet()) out.series(PAUSE_CHART, "gcPause:" + e.getKey(), e.getKey(), slot++, e.getValue().toArray());
        counts.forEach((name, fl) -> {
            long n = fl[2] - fl[0], ms = fl[5] - fl[4];
            if (n > 0 && ms >= 0) out.metric(pauseMetric(name), (double) ms / n);
        });
    }

    /** A concurrent collector that ran a cycle in nearly every interval of the last hour while most of the heap is live data. */
    private void concurrentWithoutBreak(RunInfo run, RunOutput out) {
        if (!run.longEnoughForTrends() || Double.isNaN(liveShare) || liveShare < LIVE_SHARE) return;
        long[] t = run.times();
        for (Map.Entry<String, DoubleList> e : perMinute.entrySet()) {
            if (!e.getKey().contains("Concurrent")) continue;
            double[] v = e.getValue().toArray();
            int known = 0, busy = 0;
            for (int i = v.length - 1; i >= 0 && t[i] >= run.end() - 3_600_000L; i--)
                if (!Double.isNaN(v[i])) { known++; if (v[i] > 0) busy++; }
            if (known < 10 || busy < BUSY_INTERVALS * known) continue;
            out.add(Finding.info(NO_BREAK, e.getKey() + " ran in " + busy + " of the last " + known + " intervals")
                    .fact("Collector", e.getKey())
                    .fact("Last hour", "a concurrent cycle in " + busy + " of " + known + " intervals")
                    .fact("Old generation", Fmt.share(liveShare) + " of its limit after GC")
                    .detail("The old generation is back over its threshold as soon as a concurrent cycle ends, so the next one starts at once. "
                            + "That still works, but it is the stage before full GCs: when the cycles can no longer keep up, the JVM stops the application to clean up.")
                    .action("Watch the old generation after GC: more heap or less live data gives the collector room again.")
                    .rate(100 * liveShare, "pct")
                    .partOf("the old generation was at " + Fmt.share(liveShare) + " of its limit after GC", HeapCheck.LEAK, HeapCheck.HIGH)
                    .evidence(Evidence.series("GC collections per minute", "num", "gcCount:" + e.getKey()))
                    .about(e.getKey()));
        }
    }
}
