package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.Thresholds;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Heap use and leaks, from what the old generation holds after each clean-up ({@link OldGenReadings}): one reading per
 * concurrent cycle, which is at most the live data, and one per full GC, which is exact. The two are never mixed.
 * <p>
 * How much can be said depends on how many readings there are: one gives a level, two can give a note, three that keep
 * rising a warning, four or more a trend. Few readings also mean that the collector has little to do, so the heap still
 * has room. The growth has to be more than a tenth of the limit (G1 leaves up to 5 % of it as waste) and go on: a cache
 * that fills also raises the readings, but then levels off.
 * <p>
 * "Full" is two readings in a row, or two full GCs, at {@link #FULL} of the limit. A date is only given for a heap that
 * is not full yet, as a range.
 */
public final class HeapCheck implements Check {
    static final double FULL = 0.85;                // of the limit, after GC
    static final double MIN_RISE = 0.10;            // a leak has to add this part of the limit
    static final double STILL_GROWING = 0.5;        // the later part of the readings must rise at least this fast, compared with all of them
    static final int MIN_TREND = 4;                 // readings for a trend
    static final double WORKING_HARD = 0.7;         // share of the limit above which GC work is put down to the full heap

    static final Kind LEAK = Kind.problem("heap-leak", "Memory leak suspected");
    static final Kind HIGH = Kind.problem("heap-high", "Heap full");

    public static final Metric LIVE_START = Metric.of("liveStart", "Old generation after GC, first reading after warm-up", "bytes", 29).rangeIn(Charts.RUN_HEAP, "After warm-up", false);
    public static final Metric LIVE_END = Metric.of("liveEnd", "Old generation after GC (at most this is live)", "bytes", 30).notable(50 * Fmt.MB).rangeIn(Charts.RUN_HEAP, "At the end", true)
            .column("Old gen after GC").growsWithUptime();
    public static final Metric LIVE_TREND = Metric.of("liveTrend", "Old generation after GC, trend within the run", "mbh", 40).column("Heap trend")
            .tooltipIn(Charts.RUN_HEAP, "Trend within the run");

    private final DoubleList used = new DoubleList(), committed = new DoubleList(), old = new DoubleList();
    private final OldGenReadings readings = new OldGenReadings();
    private String oldName;

    /** The limit for live data: the old generation's maximum, or the heap's. -1 when unknown. */
    static long limit(Snapshot last, String oldName) {
        long oldMax = oldName == null || last.pools.get(oldName) == null ? -1 : last.pools.get(oldName).max;
        return oldMax > 0 ? oldMax : last.heapMax;
    }

    /** The old generation after the last GC as a share of its limit (an upper bound of the live share), NaN when unknown. From {@link #WORKING_HARD} on, GC work is put down to it. */
    static double liveShare(Snapshot s, String oldName) {
        long live = s.poolAfterGc(oldName), limit = limit(s, oldName);
        return live >= 0 && limit > 0 ? (double) live / limit : Double.NaN;
    }

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("memory"); }

    @Override
    public void onSample(Sample s) {
        if (oldName == null) oldName = s.snap.oldGenName();
        used.add(s.snap.heapUsed);
        committed.add(s.snap.heapCommitted);
        old.add(s.snap.poolAfterGc(oldName));
        readings.add(s.snap, oldName);
    }

    /** What the readings of one kind say about growth. */
    private record Growth(double slope, double lateSlope, double from, double to, long fromTs, long toTs, int readings, double r2, boolean sure) { }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        double[] heap = used.toArray();
        long limit = limit(run.last(), oldName);
        readings.finish();
        List<double[]> cycles = OldGenReadings.points(readings.cycles, run.trendsFrom()), fulls = OldGenReadings.points(readings.full, run.trendsFrom());
        boolean byFloor = oldName == null;   // a collector without an old generation: the lowest heap used per window
        if (byFloor) cycles = Stats.floor(run.times(), heap, run.trendsFrom(), Math.max(30 * 60_000L, (run.end() - run.firstTs()) / 40));

        out.series(Charts.HEAP, "heapUsed", "Heap used", 1, heap);
        out.series(Charts.HEAP, "heapComm", "Heap committed", 4, committed.toArray());
        if (oldName != null) out.series(Charts.HEAP, "oldUsed", oldName + " after the last GC that measured it", 2, old.toArray());
        out.points(Charts.HEAP, "floor", byFloor ? "Heap, lowest per window" : oldName + ", lowest per concurrent cycle (at most this is live)", 3, true, cycles);
        out.points(Charts.HEAP, "afterFull", (oldName == null ? "Heap" : oldName) + " after a full GC (live)", 5, true, fulls);

        Growth byCycle = growth(cycles, limit, run), byFull = growth(fulls, limit, run), g = better(byCycle, byFull);
        String kind = byFloor ? "window of the run" : g == byFull ? "full GC" : "concurrent cycle";
        List<double[]> last = readings(cycles, fulls);
        double level = last.isEmpty() ? Double.NaN : last.get(last.size() - 1)[1];
        long fullSince = fullSince(cycles, fulls, limit);
        if (fullSince > 0)
            out.add(Finding.critical(HIGH, "Heap full: the old generation is at " + Fmt.share(level / limit) + " of its limit after GC")
                    .action(histogramStep(run, true)).actionWhenEnded(histogramStep(run, false))
                    .impact("GC runs constantly and an OutOfMemoryError is likely")
                    .rate(100.0 * level / limit, "pct")
                    .seen(fullSince, run.end())
                    .deadline(run.end(), "the heap is full")
                    .partOf("the same readings of the old generation", LEAK)
                    .fact("After GC", Fmt.bytes(level) + " of " + Fmt.bytes(limit) + " (" + Fmt.share(level / limit) + ")")
                    .fact("Full since", Fmt.time(fullSince))
                    .evidence(heapEvidence())
                    .detail("Two clean-ups in a row left the old generation at " + Fmt.share(FULL) + " of its limit or more. What they leave is at most the live data, "
                            + "but a collector that cannot get below that has no room to work."));
        if (g != null) out.add(leak(run, g, kind, limit, fullSince > 0));

        long heapMax = run.last().heapMax;
        out.tile("Max heap", heapMax > 0 ? heapMax : null, "bytes", null);
        out.tile("Old gen after GC", Double.isNaN(level) ? null : (Object) level, "bytes", "at most this is live" + (limit > 0 && !Double.isNaN(level) ? "; " + Fmt.share(level / limit) + " of the limit" : ""));
        out.tile("Readings of the old gen", cycles.size() + fulls.size(), "int", cycles.size() + " concurrent cycles, " + fulls.size() + " full GCs after warm-up"
                + (cycles.size() < MIN_TREND && fulls.size() < MIN_TREND ? ": too few for a trend" : ""));
        out.metric(LIVE_START, cycles.isEmpty() ? null : cycles.get(0)[1]);
        out.metric(LIVE_END, Double.isNaN(level) ? null : (Double) level);
        out.metric(LIVE_TREND, g == null ? null : (Double) g.slope);
    }

    /** All readings in time order, for the level now. */
    private static List<double[]> readings(List<double[]> a, List<double[]> b) {
        List<double[]> all = new ArrayList<>(a);
        all.addAll(b);
        all.sort((x, y) -> Double.compare(x[0], y[0]));
        return all;
    }

    private static Growth better(Growth a, Growth b) { return a == null ? b : b == null ? a : b.sure && !a.sure ? b : a; }

    /** Whether readings keep rising by enough to be a leak; null when they do not. {@code sure} is false for the two readings that only make a note. */
    private static Growth growth(List<double[]> pts, long limit, RunInfo run) {
        int n = pts.size();
        if (n < 2 || limit <= 0) return null;
        double from = pts.get(0)[1], to = pts.get(n - 1)[1];
        if (to - from < MIN_RISE * limit) return null;
        long t0 = (long) pts.get(0)[0], t1 = (long) pts.get(n - 1)[0];
        double hours = (t1 - t0) / 3.6e6;
        if (hours <= 0) return null;
        double perHour = (to - from) / hours;
        if (n == 2) return new Growth(perHour, perHour, from, to, t0, t1, n, 1, false);
        if (n < MIN_TREND) {
            double a = (pts.get(1)[1] - from) / ((pts.get(1)[0] - t0) / 3.6e6), b = (to - pts.get(1)[1]) / ((t1 - pts.get(1)[0]) / 3.6e6);
            return a > 0 && b >= STILL_GROWING * a ? new Growth(perHour, b, from, to, t0, t1, n, 1, true) : null;
        }
        if (!run.longEnoughForTrends()) return null;
        Stats.Fit fit = Stats.fit(pts, t0), late = Stats.fit(pts.subList(n / 2, n), t0);
        if (fit.slope() <= 0 || fit.r2() < Thresholds.MIN_R2 || late.slope() < STILL_GROWING * fit.slope()) return null;
        return new Growth(fit.slope(), late.slope(), from, to, t0, t1, n, fit.r2(), true);
    }

    /** Since when the last readings have all been at {@link #FULL} of the limit or more; -1 when the last two are not. */
    private static long fullSince(List<double[]> cycles, List<double[]> fulls, long limit) {
        long since = -1;
        for (List<double[]> pts : List.of(cycles, fulls)) {
            int k = pts.size();
            while (k > 0 && limit > 0 && pts.get(k - 1)[1] >= FULL * limit) k--;
            if (pts.size() - k >= 2 && (since < 0 || pts.get(k)[0] < since)) since = (long) pts.get(k)[0];
        }
        return since;
    }

    private static Finding leak(RunInfo run, Growth g, String kind, long limit, boolean full) {
        double fast = Math.max(g.slope, g.lateSlope), slow = Math.min(g.slope, g.lateSlope), room = FULL * limit - g.to;
        double hours = room / fast;
        boolean soon = !full && g.sure && g.readings >= MIN_TREND && hours < 24;
        Finding f = Finding.of(!g.sure ? Severity.INFO : full || soon ? Severity.CRITICAL : Severity.WARNING, LEAK,
                        g.sure ? "Memory leak suspected: what is left after GC grows " + Fmt.bytes(g.slope) + "/h" : "Old generation rising after GC; whether it is a leak is not known yet")
                .fact("Growth", Fmt.bytes(g.slope) + " per hour" + (Math.abs(g.lateSlope - g.slope) > 0.1 * g.slope ? ", " + Fmt.bytes(g.lateSlope) + " per hour lately" : ""))
                .fact("After GC", Fmt.bytes(g.from) + " → " + Fmt.bytes(g.to) + " over " + Fmt.dur(g.toTs - g.fromTs))
                .fact("Readings", g.readings + ", one per " + kind + (g.readings >= MIN_TREND ? Fmt.f(" (R² %.2f, 1.00 = perfectly steady)", g.r2) : ""))
                .fact("Limit", limit > 0 ? Fmt.bytes(limit) : "unknown")
                .action(histogramStep(run, soon || full)).actionWhenEnded(histogramStep(run, false))
                .rate(g.slope / Fmt.MB, "MB/h")
                .detail("Each reading is what a clean-up left in the old generation, so at most the live data of that moment. They keep rising, and go on doing so in the later part of the run, "
                        + "so memory is held that is never released.")
                .evidence(heapEvidence());
        if (!full && g.sure && room > 0 && hours < 24 * 365)
            f.deadline(run.end() + (long) (hours * 3.6e6), slow > 0 ? run.end() + (long) (room / slow * 3.6e6) : -1, "the old generation reaches " + Fmt.share(FULL) + " of its limit");
        return f;
    }

    /** What to do about a heap that fills up; {@code soon}: while the JVM still runs. */
    private static String histogramStep(RunInfo run, boolean soon) {
        String jcmd = "jcmd " + (soon && run.last().pid >= 0 ? run.last().pid : "<pid>") + " GC.class_histogram";
        return soon ? "If this JVM still runs, take a class histogram at once (" + jcmd + "); otherwise early in the next run and again some hours later. "
                + "The classes whose count keeps rising are the leak. More heap (-Xmx) only buys time."
                : "Compare two class histograms taken some hours apart in one run (" + jcmd + "): the classes whose count keeps rising are the leak.";
    }

    private static Evidence heapEvidence() { return Evidence.series("Heap", "bytes", "heapUsed", "oldUsed", "floor", "afterFull").sparkline("floor"); }
}
