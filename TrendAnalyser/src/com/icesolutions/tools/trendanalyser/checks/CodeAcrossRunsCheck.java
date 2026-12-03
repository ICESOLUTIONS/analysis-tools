package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.analysis.Thresholds;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Application code over all runs: one call tree for all runs, a method table with each method's share per run,
 * and methods that take more time per request from run to run (data that grows across restarts, or a change that made
 * it slower). Time per request is the time requests spend on a thread as the web server counts it, per completed request,
 * and the part of the sightings of requests that were in the method: unlike a share of the working time it does not
 * move with the traffic, nor with what the rest of the application does.
 */
public final class CodeAcrossRunsCheck implements CrossRunCheck {
    static final int MIN_WORKING_SAMPLES = 50;   // runs with less application work are left out of the shares
    static final int FLAME_NODES = 24_000;
    static final int WORKLOAD_GROUPS = 6;
    static final int MIN_SEEN = 5;               // a method must be seen this often on request threads in the first runs (or it is new, not growing)...
    static final double SURE = 4;                // ...and the growth be this many standard deviations of what chance sampling gives
    static final double MORE_OF_IT = 1.15;       // its part of the working time must grow too: when everything gets slower, that is the cost per request, not this method
    static final double EXPLAINS = 0.7;          // a method that makes up this part of its caller's growth stands for it
    static final int MAX_FINDINGS = 5;
    static final double GROWTH_FACTOR = 1.5, GROWTH_MS = 2, MIN_SHARE = 0.05;   // time per request must grow by this factor and this much, and the method take this share in the last runs

    static final Kind GROWTH = Kind.problem("method-growth-runs", "Methods growing from run to run");

    private final CallTree tree = new CallTree(600_000);

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    /** Merges each run's call tree as soon as the run is done, so the per-run trees can be freed. */
    @Override
    public void onRun(RunResult run) {
        CallTree t = run.attachment(CodeProfileCheck.TREE);
        if (t == null) return;
        synchronized (tree) { tree.merge(t); }
        t.clear();
        run.detach(CodeProfileCheck.TREE);
    }

    private static Map<String, long[]> stats(RunResult r) { Map<String, long[]> s = r.attachment(CodeProfileCheck.METHOD_STATS); return s == null ? Map.of() : s; }

    private static long working(RunResult r) { Long v = r.attachment(CodeProfileCheck.WORKING_SAMPLES); return v == null ? 0 : v; }

    private static long cpu(RunResult r) { Long v = r.attachment(CodeProfileCheck.CPU_MS); return v == null ? 0 : v; }

    private static String ms(double v) { return v >= 100 ? Fmt.f("%.0f ms", v) : v >= 1 ? Fmt.f("%.1f ms", v) : Fmt.f("%.2f ms", v); }

    @Override
    public void finish(List<RunResult> runs, AllRunsOutput out) {
        out.pageData("flame", tree.toJson(FLAME_NODES));
        out.pageData("workload", workload(runs));
        List<RunResult> withData = runs.stream().filter(r -> working(r) >= MIN_WORKING_SAMPLES).toList();
        if (withData.isEmpty()) return;

        // totals over all runs: working, self, cpu, waits
        Map<String, long[]> sum = new HashMap<>();
        long totalWorking = 0, totalCpu = 0;
        for (RunResult r : runs) {
            totalWorking += working(r);
            totalCpu += cpu(r);
            stats(r).forEach((m, v) -> { long[] a = sum.computeIfAbsent(m, x -> new long[5]); for (int i = 0; i < 5; i++) a[i] += v[i]; });
        }
        Set<String> pick = new LinkedHashSet<>();
        sum.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).limit(60).forEach(e -> pick.add(e.getKey()));
        sum.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[2], a.getValue()[2])).limit(20).forEach(e -> pick.add(e.getKey()));
        sum.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[3], a.getValue()[3])).limit(10).forEach(e -> pick.add(e.getKey()));

        List<Object> rows = new ArrayList<>();
        Map<String, double[]> growing = new HashMap<>();   // method -> {early, late, R², slope}
        Map<String, double[]> perRun = new HashMap<>();    // method -> share per run with data
        for (String m : pick) {
            int n = withData.size();
            double[] share = new double[n], ms = new double[n], seen = new double[n], per = new double[n];   // seen on request threads, and how many sightings make 1 ms per request
            for (int i = 0; i < n; i++) {
                RunResult r = withData.get(i);
                long[] c = stats(r).get(m);
                share[i] = c == null ? 0 : (double) c[0] / working(r);
                Double perSighting = r.attachment(RequestCheck.MS_PER_SIGHTING);
                seen[i] = c == null ? 0 : c[4];
                per[i] = perSighting == null || perSighting <= 0 ? Double.NaN : 1 / perSighting;
                ms[i] = seen[i] / per[i];
            }
            perRun.put(m, ms);
            double change = Double.NaN;
            if (share.length >= 4) {
                double[] t = trend(share, ms);
                change = t[1] - t[0];
                if (t[3] > 0 && t[2] >= Thresholds.MIN_R2 && t[1] >= MIN_SHARE && t[1] >= MORE_OF_IT * t[0] && t[5] >= GROWTH_FACTOR * t[4] && t[5] - t[4] >= GROWTH_MS && sure(seen, per)) growing.put(m, t);
            }
            long[] a = sum.get(m);
            rows.add(List.of(m, totalWorking > 0 ? (double) a[0] / totalWorking : 0.0, totalWorking > 0 ? (double) a[1] / totalWorking : 0.0,
                    a[2], totalCpu > 0 ? (double) a[2] / totalCpu : 0.0, a[3], Stats.rounded(share), change));
        }
        Map<String, Object> methods = new LinkedHashMap<>();
        methods.put("runs", withData.stream().map(RunResult::key).toList());
        methods.put("rows", rows);
        methods.put("total", totalWorking);
        methods.put("totalCpu", totalCpu);
        Set<String> flagged = reportGrowth(growing, perRun, withData, out);
        if (!flagged.isEmpty()) methods.put("marks", flagged.stream().collect(Collectors.toMap(m -> m, m -> "WARNING")));
        out.pageData("methods", methods);
    }

    /**
     * Where application CPU goes, run by run: the share of each run's CPU per endpoint or thread group (the call
     * tree's top level), for the {@link #WORKLOAD_GROUPS} largest overall plus "Other". CPU is credited to what a
     * thread was doing at the sample, so the shares are estimates that even out over a run.
     */
    private static Map<String, Object> workload(List<RunResult> runs) {
        Map<String, Long> overall = new HashMap<>();
        for (RunResult r : runs) {
            Map<String, long[]> top = r.attachment(CodeProfileCheck.TOP_LEVEL);
            if (top != null) top.forEach((k, v) -> overall.merge(k, v[1], Long::sum));
        }
        List<String> groups = overall.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(WORKLOAD_GROUPS).map(Map.Entry::getKey).toList();
        Map<String, double[]> values = new LinkedHashMap<>();
        for (String g : groups) { double[] v = new double[runs.size()]; Arrays.fill(v, Double.NaN); values.put(g, v); }
        double[] other = new double[runs.size()];
        Arrays.fill(other, Double.NaN);
        for (int i = 0; i < runs.size(); i++) {
            Map<String, long[]> top = runs.get(i).attachment(CodeProfileCheck.TOP_LEVEL);
            long total = top == null ? 0 : top.values().stream().mapToLong(v -> v[1]).sum();
            if (total == 0) continue;
            double rest = 100;
            for (String g : groups) {
                long[] v = top.get(g);
                double pct = v == null ? 0 : 100.0 * v[1] / total;
                values.get(g)[i] = pct;
                rest -= pct;
            }
            other[i] = Math.max(0, rest);
        }
        List<Object> series = new ArrayList<>();
        values.forEach((g, v) -> series.add(Map.of("name", g, "values", v)));
        if (overall.size() > groups.size()) series.add(Map.of("name", "Other", "values", other));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("runs", runs.stream().map(RunResult::key).toList());
        json.put("series", series);
        return json;
    }

    /** Whether the rise from the first to the last quarter of the runs is more than sampling gives by chance (a method seen a few times in each). */
    private static boolean sure(double[] seen, double[] per) {
        double[] known = java.util.stream.IntStream.range(0, per.length).filter(i -> !Double.isNaN(per[i])).mapToDouble(i -> i).toArray();
        int q = Math.max(1, known.length / 4);
        double s0 = 0, p0 = 0, s1 = 0, p1 = 0;
        for (int k = 0; k < q; k++) {
            int a = (int) known[k], b = (int) known[known.length - 1 - k];
            s0 += seen[a]; p0 += per[a]; s1 += seen[b]; p1 += per[b];
        }
        return s0 >= MIN_SEEN && s1 / p1 - s0 / p0 >= SURE * Math.sqrt(s0 / (p0 * p0) + s1 / (p1 * p1));
    }

    /** {share in the first and the last quarter of the runs, R² and slope of the time per request, its mean in the first and the last quarter}; NaN where unknown. */
    private static double[] trend(double[] share, double[] ms) {
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < ms.length; i++) if (!Double.isNaN(ms[i])) pts.add(new double[]{i * 3.6e6, ms[i]});
        int k = Math.max(1, share.length / 4), q = Math.max(1, pts.size() / 4);
        double early = 0, late = 0, earlyMs = 0, lateMs = 0;
        for (int i = 0; i < k; i++) { early += share[i]; late += share[share.length - 1 - i]; }
        if (pts.size() < 4) return new double[]{early / k, late / k, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        for (int i = 0; i < q; i++) { earlyMs += pts.get(i)[1]; lateMs += pts.get(pts.size() - 1 - i)[1]; }
        Stats.Fit f = Stats.fit(pts, 0);
        return new double[]{early / k, late / k, f.r2(), f.slope(), earlyMs / q, lateMs / q};
    }

    /** Per method that grows, the methods that grow and call it, directly or not. */
    private Map<String, Set<String>> callers(Set<String> growing) {
        Map<String, Set<String>> out = new HashMap<>();
        walk(tree.root, new ArrayList<>(), growing, out);
        return out;
    }

    private void walk(CallTree.Node n, List<String> above, Set<String> growing, Map<String, Set<String>> out) {
        boolean one = n != tree.root && n.kind == CallTree.APP && growing.contains(tree.name(n));
        if (one) {
            out.computeIfAbsent(tree.name(n), k -> new HashSet<>()).addAll(above);
            above.add(tree.name(n));
        }
        if (n.kids != null) for (CallTree.Node k : n.kids.values()) walk(k, above, growing, out);
        if (one) above.remove(above.size() - 1);
    }

    /**
     * Methods on one call chain rise together: a caller is not reported when a method it calls makes up most of its
     * growth, but listed there as "rising with it". The finding belongs to the latest run.
     * @return the methods reported, for marking in the method table and the call tree
     */
    private Set<String> reportGrowth(Map<String, double[]> growing, Map<String, double[]> perRun, List<RunResult> withData, AllRunsOutput out) {
        Set<String> reportedMethods = new LinkedHashSet<>();
        RunResult latest = withData.get(withData.size() - 1);
        List<String> runKeys = withData.stream().map(RunResult::key).toList();
        Map<String, Set<String>> callers = callers(growing.keySet());
        java.util.function.ToDoubleFunction<String> growth = m -> growing.get(m)[5] - growing.get(m)[4];
        Map<String, String> explained = new HashMap<>();   // caller -> the method it calls that makes up most of its growth
        for (String m : growing.keySet())
            for (String caller : callers.getOrDefault(m, Set.of()))
                if (!caller.equals(m) && growth.applyAsDouble(m) >= EXPLAINS * growth.applyAsDouble(caller) && growth.applyAsDouble(m) <= growth.applyAsDouble(caller) / EXPLAINS
                        && !callers.getOrDefault(caller, Set.of()).contains(m))
                    explained.put(caller, m);
        List<String> order = new ArrayList<>(growing.keySet());
        order.removeIf(explained::containsKey);
        order.sort(Comparator.comparingDouble(growth).reversed());
        int reported = 0;
        for (String m : order) {
            if (reported >= MAX_FINDINGS) break;
            List<String> chain = explained.keySet().stream().filter(c -> callers.getOrDefault(m, Set.of()).contains(c)).sorted(Comparator.comparingDouble(growth)).toList();
            reportedMethods.add(m);
            double[] v = growing.get(m);
            Finding f = Finding.warning(GROWTH, "Across runs: " + Names.shortMethod(m) + " takes " + ms(v[4]) + " → " + ms(v[5]) + " per request")
                    .code("Method", m)
                    .fact("Time per request", ms(v[4]) + " in the first runs → " + ms(v[5]) + Fmt.f(" in the last (R² %.2f; the time the server counted, divided by the sightings)", v[2]))
                    .fact("Share of working time", Fmt.f("%.1f %% → %.1f %%", v[0] * 100, v[1] * 100));
            if (!chain.isEmpty()) f.code("Rising with it", chain.stream().map(Names::shortMethod).collect(Collectors.joining(", ")));
            f.action("Check the data or configuration " + Names.shortMethod(m) + " works on: it grows across restarts, or a release made it slower.")
                    .share(Math.max(0, v[1] - v[0]), "of working time more than in the first runs")
                    .acrossRuns(null);
            out.add(latest, f.detail("Each request spends more time in it than it used to, whatever the traffic. Something it works on grows across restarts (data volume, configuration), or a change made it slower.").about(m)
                    .evidence(Evidence.perRun("Time per request in " + Names.shortMethod(m), "ms", runKeys, perRun.get(m))));
            reported++;
        }
        return reportedMethods;
    }
}
