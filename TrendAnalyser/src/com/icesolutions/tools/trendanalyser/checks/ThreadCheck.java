package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;
import com.icesolutions.tools.trendanalyser.util.Tally;

/** Thread counts, threads in application code by state, and thread leaks per thread group. */
public final class ThreadCheck implements Check {
    static final int LEAK_MIN_THREADS = 20;        // thread count growth needed for a thread-leak verdict
    static final long BUCKET_MS = 15 * 60_000L;    // thread groups are averaged per bucket

    static final Kind LEAK = Kind.problem("thread-leak", "Thread leak suspected");
    public static final Metric PEAK = Metric.of("peakThreads", "Peak live threads", "int", 60).notable(20).column("Peak threads").growsWithUptime();
    public static final Metric STARTED = Metric.of("threadsStarted", "Threads started per hour", "int", 62).column("Threads started/h").noChart();

    private final DoubleList outsidePools = new DoubleList();   // live threads without those of the server's pools, which grow and shrink with the load up to their maximum
    private final DoubleList live = new DoubleList(), daemons = new DoubleList(), inApp = new DoubleList(),
            appRunnable = new DoubleList(), appBlocked = new DoubleList();
    /** Per time bucket: threads per group summed over the bucket's samples, and the number of samples. */
    private final TreeMap<Long, Tally> groupsPerBucket = new TreeMap<>();
    private final TreeMap<Long, long[]> samplesPerBucket = new TreeMap<>();
    private final Tally groupMax = new Tally(1);
    private long start = -1;
    private int peakThreads = -1;   // the JVM's own highest count
    private long createdFirst = -1, createdLast = -1, createdFirstTs, createdLastTs;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (start < 0) start = s.snap.uptime >= 0 ? s.ts - s.snap.uptime : s.ts;
        if (!s.threadsKnown) {   // no thread dump in this snapshot: unknown, not zero
            outsidePools.add(Double.NaN); live.add(Double.NaN); daemons.add(Double.NaN); inApp.add(Double.NaN); appRunnable.add(Double.NaN); appBlocked.add(Double.NaN);
            return;
        }
        live.add(s.snap.threadCount);
        peakThreads = Math.max(peakThreads, s.snap.peakThreads);
        int pooled = 0;
        for (com.icesolutions.tools.trendanalyser.model.ServiceInfo svc : s.snap.services) pooled += Math.max(0, svc.count);
        outsidePools.add(s.snap.threadCount - pooled);
        daemons.add(s.snap.daemons);
        if (s.snap.threadsCreated >= 0) {
            if (createdFirst < 0) { createdFirst = s.snap.threadsCreated; createdFirstTs = s.ts; }
            createdLast = s.snap.threadsCreated;
            createdLastTs = s.ts;
        }
        int app = 0, runnable = 0, blocked = 0;
        Map<String, Integer> groups = new HashMap<>();
        for (ThreadSample t : s.threads) {
            groups.merge(t.group, 1, Integer::sum);
            if (!t.inApp()) continue;
            app++;
            if (t.info.isRunnable()) runnable++;
            if (t.info.isBlocked()) blocked++;
        }
        inApp.add(app);
        appRunnable.add(runnable);
        appBlocked.add(blocked);

        long bucket = (s.ts - start) / BUCKET_MS;
        Tally g = groupsPerBucket.computeIfAbsent(bucket, b -> new Tally(1));
        samplesPerBucket.computeIfAbsent(bucket, b -> new long[1])[0]++;
        groups.forEach((name, n) -> {
            g.add(name, n);
            long[] mx = groupMax.of(name);
            if (mx != null) mx[0] = Math.max(mx[0], n);
        });
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        double[] liveThreads = live.toArray();
        String app = Settings.get().appPrefix();
        out.threadSeries(Charts.THREADS, "thr", "Live threads", 1, liveThreads);
        out.threadSeries(Charts.THREADS, "daemons", "Daemon", 2, daemons.toArray());
        out.threadSeries(Charts.THREADS, "appThreads", "In " + app + "* code", 3, inApp.toArray());
        out.threadSeries(Charts.APP_STATES, "appRunnable", "RUNNABLE", 1, appRunnable.toArray());
        out.threadSeries(Charts.APP_STATES, "appBlocked", "BLOCKED", 8, appBlocked.toArray());

        List<GroupGrowth> growth = groupGrowth();
        Set<String> leaking = run.longEnoughForTrends() ? reportLeak(run, out, outsidePools.toArray(), growth) : Set.of();
        Table groups = Table.of("Thread groups", "All threads, grouped by name with numbers removed. Early and late are the averages over the first and last tenth of the run after warm-up.")
                .col("Group", "text").col("Early", "num").col("Late", "num").col("Max", "int").col("Change", "num")
                .mergeByKey(1, "Max", Agg.MAX);
        for (GroupGrowth g : growth) groups.row(g.group, g.early, g.late, g.max, g.late - g.early).mark(leaking.contains(g.group) ? Severity.WARNING : null);
        out.table(groups);

        double seen = Stats.max(liveThreads), peak = peakThreads > 0 && !(seen > peakThreads) ? peakThreads : seen;
        out.tile("Peak threads", peak, "int", peakThreads > 0 ? "most at once since the JVM started" : "at a sample");
        out.metric(PEAK, peak);
        if (createdFirst >= 0 && createdLastTs > createdFirstTs) {
            // threads that start and end between two samples never show up in a sample; this counts them all
            double perHour = 3_600_000.0 * (createdLast - createdFirst) / (createdLastTs - createdFirstTs);
            out.tile("Threads started", createdLast - createdFirst, "int", Fmt.f("%,.0f per hour, %,d since the JVM started", perHour, createdLast));
            out.metric(STARTED, perHour);
        }
    }

    private record GroupGrowth(String group, double early, double late, long max) { }

    /** Average threads per group in the first and last tenth of the run after warm-up, most growing first. */
    private List<GroupGrowth> groupGrowth() {
        List<Long> buckets = new ArrayList<>(groupsPerBucket.tailMap(Settings.get().warmupMs() / BUCKET_MS, true).keySet());
        if (buckets.isEmpty()) buckets = new ArrayList<>(groupsPerBucket.keySet());
        int k = Math.max(1, buckets.size() / 10);
        List<Long> early = buckets.subList(0, Math.min(k, buckets.size())), late = buckets.subList(Math.max(0, buckets.size() - k), buckets.size());
        List<GroupGrowth> out = new ArrayList<>();
        groupMax.map().forEach((g, mx) -> out.add(new GroupGrowth(g, average(g, early), average(g, late), mx[0])));
        out.sort((a, b) -> Double.compare(b.late - b.early, a.late - a.early));
        return out;
    }

    private double average(String group, List<Long> buckets) {
        double sum = 0, samples = 0;
        for (Long b : buckets) {
            long[] v = groupsPerBucket.get(b).get(group);
            if (v != null) sum += v[0];
            samples += samplesPerBucket.get(b)[0];
        }
        return samples == 0 ? 0 : sum / samples;
    }

    /** Reports a thread leak; returns the thread groups named as growing (empty when there is no leak). */
    private static Set<String> reportLeak(RunInfo run, RunOutput out, double[] liveThreads, List<GroupGrowth> growth) {
        List<double[]> pts = Stats.after(run.times(), liveThreads, run.trendsFrom());
        if (pts.size() < 6) return Set.of();
        Stats.Fit fit = Stats.fit(pts, run.firstTs());
        double from = pts.get(0)[1], to = pts.get(pts.size() - 1)[1];
        if (fit.slope() <= 0 || fit.r2() < 0.6 || to - from < LEAK_MIN_THREADS || !Stats.rises(pts)) return Set.of();
        List<GroupGrowth> top = growth.stream().filter(g -> g.late - g.early >= 1).limit(3).toList();
        String growing = top.stream().map(g -> "\"" + g.group + "\" " + Fmt.f("%+.0f", g.late - g.early)).collect(Collectors.joining(", "));
        out.add(Finding.warning(LEAK, Fmt.f("Thread leak suspected: +%.1f threads/h", fit.slope()))
                .fact("Threads outside the server's pools", Fmt.f("%.0f → %.0f after warm-up", from, to))
                .fact("Growth", Fmt.f("+%.1f per hour (R² %.2f)", fit.slope(), fit.r2()))
                .code("Growing groups", growing.isEmpty() ? "–" : growing)
                .detail("Threads are created and never end; each one holds memory and often a connection or a task.")
                .action(top.isEmpty() ? "Find where threads are created and never stopped: the thread groups table shows which group grows."
                        : "Find where \"" + top.get(0).group + "\" threads are created: an executor, client or timer that is made anew instead of reused, or never shut down.")
                .rate(fit.slope(), "threads/h")
                .evidence(Evidence.series("Threads", "int", "thr", "appThreads")));
        return top.stream().map(GroupGrowth::group).collect(Collectors.toSet());
    }
}
