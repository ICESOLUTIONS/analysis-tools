package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * A cost that went up from one run to the next and stayed up: CPU or allocation per request, or the mean time per
 * request. A step between two runs is what a change that comes with a restart leaves (a new version, a configuration
 * change, data loaded at start), which a line fitted through all runs describes badly. The runs are split where the
 * medians before and after differ most; it counts when the later runs are at least {@link #MIN_RISE} higher and the
 * two sides hardly overlap. A rise that is spread over the runs instead of sitting at the split is reported as that.
 */
public final class StepChangeCheck implements CrossRunCheck {
    static final int MIN_RUNS_EACH_SIDE = 3;
    static final double MIN_RISE = 1.3;        // median after / median before
    static final double SEPARATED = 0.8;       // share of the runs on each side that must lie beyond the other side's median
    static final double AT_THE_SPLIT = 0.6;    // share of the rise that happens right at the split for it to be a step
    static final double MIN_HOURS = 1.0;       // shorter runs are left out

    static final Kind STEP = Kind.problem("cost-step", "Cost per request went up between runs");

    private static final List<Metric> METRICS = List.of(EfficiencyCheck.CPU_PER_REQUEST, EfficiencyCheck.ALLOC_PER_REQUEST, RequestStatsCheck.MEAN);

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("server", "threads"); }

    /** One measure that went up: from which run, by how much, and whether at once. */
    private record Rise(Metric metric, RunResult first, double before, double after, int runsBefore, int runsAfter, boolean step) {
        String name() { return metric.title; }

        String percent() { return Fmt.f("+%.0f %%", 100 * (after / before - 1)); }
    }

    @Override
    public void finish(List<RunResult> runs, AllRunsOutput out) {
        // measures that went up at the same run went up for the same reason: one finding
        Map<String, List<Rise>> changes = new LinkedHashMap<>();
        for (Metric metric : METRICS) {
            Rise r = rise(metric, runs);
            if (r != null) changes.computeIfAbsent(r.step ? r.first.key() : "", k -> new ArrayList<>()).add(r);
        }
        for (List<Rise> list : changes.values()) {
            Rise r = list.stream().max(Comparator.comparingDouble((Rise x) -> x.after / x.before)).orElseThrow();
            boolean step = r.step;
            String what = list.stream().map(x -> x.name().toLowerCase(java.util.Locale.ROOT).replace("cpu", "CPU") + " " + x.percent()).collect(Collectors.joining(", "));
            Finding f = Finding.warning(STEP, (step ? "Requests cost more since the run of " + r.first.label() : "Requests cost more and more over the runs") + ": " + what);
            for (Rise x : list)
                f.fact(x.name(), format(x.metric, x.before) + " → " + format(x.metric, x.after) + " (median of " + x.runsBefore + " runs before, " + x.runsAfter + " after)");
            int at = runs.indexOf(r.first);
            f.fact("The restart before it", step && at > 0 ? runs.get(at - 1).end().label() : null);
            out.add(runs.get(runs.size() - 1), f.fact(step ? "First run after the step" : "Shape", step ? r.first.label() : "a rise spread over several runs, not one step")
                    .detail(step ? "It changed with a restart and stayed: a new version, a configuration change, or data that was loaded at start. "
                            + "Per request, so more traffic does not explain it."
                            : "It grows from run to run rather than within one: data or configuration that grows across restarts. Per request, so more traffic does not explain it.")
                    .action(step ? "Find what changed with the restart of " + r.first.label() + " (version, configuration, data). The method table of all runs shows which code takes a larger share since then."
                            : "Look at what grows across restarts; the method table of all runs shows which code takes a growing share.")
                    .share(1 - r.before / r.after, "of what a request costs now is new")
                    .acrossRuns(step ? r.first.key() : null)
                    .evidence(Evidence.metric(r.metric))
                    .about(step ? r.first.key() : "rise"));
        }
    }

    /** Where a measure went up and stayed up, null when it did not. */
    private static Rise rise(Metric metric, List<RunResult> runs) {
        List<RunResult> with = runs.stream().filter(r -> r.metric(metric) != null && r.info.sampledHours() >= MIN_HOURS).toList();
        if (with.size() < 2 * MIN_RUNS_EACH_SIDE) return null;
        double[] v = with.stream().mapToDouble(r -> r.metric(metric)).toArray();
        // medians hardly move when the split is a run off, so among the splits that qualify the one that leaves fewest runs on the wrong side wins
        int best = -1, bestWrong = Integer.MAX_VALUE;
        double bestRise = 0;
        for (int k = MIN_RUNS_EACH_SIDE; k <= v.length - MIN_RUNS_EACH_SIDE; k++) {
            double before = median(v, 0, k), after = median(v, k, v.length);
            if (before <= 0 || after / before < MIN_RISE) continue;
            if (above(v, k, v.length, before) < SEPARATED || below(v, 0, k, after) < SEPARATED) continue;
            double mid = (before + after) / 2;
            int wrong = 0;
            for (int i = 0; i < v.length; i++) if (i < k ? v[i] > mid : v[i] < mid) wrong++;
            if (wrong < bestWrong || (wrong == bestWrong && after / before > bestRise)) { best = k; bestWrong = wrong; bestRise = after / before; }
        }
        if (best < 0) return null;
        double before = median(v, 0, best), after = median(v, best, v.length);
        if (v[v.length - 1] < (before + after) / 2) return null;   // it came down again: not the state of the latest runs
        double atSplit = median(v, best, Math.min(v.length, best + 3)) / median(v, Math.max(0, best - 3), best);
        return new Rise(metric, with.get(best), before, after, best, v.length - best, atSplit - 1 >= AT_THE_SPLIT * (bestRise - 1));
    }

    private static String format(Metric m, double v) {
        return switch (m.unit) {
            case "bytes" -> Fmt.bytes(v);
            case "ms" -> v < 10 ? Fmt.f("%.1f ms", v) : Fmt.f("%.0f ms", v);
            default -> Fmt.f("%.1f", v);
        };
    }

    private static double median(double[] v, int from, int to) {
        double[] s = Arrays.copyOfRange(v, from, to);
        Arrays.sort(s);
        return s.length == 0 ? Double.NaN : s[s.length / 2];
    }

    private static double above(double[] v, int from, int to, double x) {
        int n = 0;
        for (int i = from; i < to; i++) if (v[i] > x) n++;
        return (double) n / Math.max(1, to - from);
    }

    private static double below(double[] v, int from, int to, double x) {
        int n = 0;
        for (int i = from; i < to; i++) if (v[i] < x) n++;
        return (double) n / Math.max(1, to - from);
    }
}
