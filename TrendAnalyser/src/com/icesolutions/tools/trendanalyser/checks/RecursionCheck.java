package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.Tally;

/** The same application method many times in one stack. */
public final class RecursionCheck implements Check {
    static final int MIN_DEPTH = 10;      // counted from this depth
    static final int REPORT_DEPTH = 30;   // and reported from this depth

    static final Kind RECURSION = Kind.problem("recursion", "Deep recursion");

    private final Tally methods = new Tally(2);   // samples, max depth

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (s.isFirst()) return;
        for (ThreadSample t : s.threads) {
            if (!t.inApp()) continue;
            List<String> frames = t.info.frames;
            if (frames.stream().filter(Names::isApp).count() < MIN_DEPTH) continue;
            Map<String, Integer> depth = new HashMap<>();
            for (String f : frames) if (Names.isApp(f)) depth.merge(Names.method(f), 1, Integer::sum);
            depth.forEach((m, d) -> {
                if (d < MIN_DEPTH) return;
                long[] v = methods.of(m);
                if (v != null) { v[0]++; v[1] = Math.max(v[1], d); }
            });
        }
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        List<Map.Entry<String, long[]>> deepest = methods.sortedBy(1);
        Table t = Table.of("Deep recursion", "Methods found " + MIN_DEPTH + "+ times in one stack.")
                .col("Method", "code").col("Max depth", "int").col("Samples", "int")
                .mergeByKey(1, "Max depth", Agg.MAX, "Samples", Agg.SUM);
        for (int i = 0; i < deepest.size(); i++) {
            Map.Entry<String, long[]> e = deepest.get(i);
            t.row(e.getKey(), e.getValue()[1], e.getValue()[0]).mark(i < 3 && e.getValue()[1] >= REPORT_DEPTH ? Severity.INFO : null);
        }
        out.table(t);
        deepest.stream().filter(e -> e.getValue()[1] >= REPORT_DEPTH).limit(3).forEach(e ->
                out.add(Finding.info(RECURSION, "Deep recursion in " + Names.shortMethod(e.getKey()) + " (" + e.getValue()[1] + " levels)")
                        .code("Method", e.getKey())
                        .fact("Max depth", e.getValue()[1])
                        .fact("Samples", e.getValue()[0])
                        .detail("Recursion depth that follows data size can turn into stack overflows and quadratic cost.")
                        .about(e.getKey())));
    }
}
