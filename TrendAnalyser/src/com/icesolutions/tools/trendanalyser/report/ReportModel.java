package com.icesolutions.tools.trendanalyser.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.summary.Summary;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.LongList;

/**
 * The data behind the page: everything for the all-runs view in one JSON object ({@link #index}), and per run
 * the data for its own view ({@link #run}, built as soon as the run is done so its bulk can be freed).
 */
public final class ReportModel {
    private static final int TIMELINE_POINTS = 3000;

    private ReportModel() { }

    /** Facts about the input, for the page header. */
    public record Input(int files, long bytes, List<String> ignored) { }

    public static Map<String, Object> index(Input input, List<RunResult> runs, AllRunsOutput allRuns, Summary summary) {
        Settings settings = Settings.get();
        List<Finding> findings = new ArrayList<>();
        runs.forEach(r -> findings.addAll(r.findings()));
        findings.sort(Comparator.comparing(f -> f.severity));
        Map<String, Object> kinds = new LinkedHashMap<>();
        for (Finding f : findings) kinds.putIfAbsent(f.kind.id(), Map.of("label", f.kind.label(), "event", f.kind.event()));

        Map<String, Object> d = new LinkedHashMap<>();
        d.put("generated", System.currentTimeMillis());
        d.put("zone", settings.zone().getId());
        d.put("appPackage", settings.appPrefix());
        d.put("files", input.files());
        d.put("bytes", input.bytes());
        d.put("ignored", input.ignored().subList(0, Math.min(50, input.ignored().size())));
        d.put("ignoredCount", input.ignored().size());
        d.put("snapshots", runs.stream().mapToInt(r -> r.info.samples()).sum());
        d.put("from", runs.get(0).info.start());
        d.put("to", runs.get(runs.size() - 1).info.end());
        d.put("findings", findings.stream().map(Finding::toJson).toList());
        Map<Finding, Integer> position = new java.util.IdentityHashMap<>();
        for (int i = 0; i < findings.size(); i++) position.put(findings.get(i), i);
        d.put("summary", summary.toJson(position::get));
        d.put("kinds", kinds);
        d.put("runs", runs.stream().map(ReportModel::runSummary).toList());
        d.put("metrics", metrics(runs));
        d.put("layout", layout(runs));
        d.put("timeline", timeline(runs));
        Map<String, Object> global = new LinkedHashMap<>(allRuns.pageData());
        List<Map<String, Object>> tables = new ArrayList<>(TableMerger.merge(runTables(runs)));
        allRuns.tables().forEach(t -> tables.add(t.toJson()));
        global.put("tables", tables);
        d.put("global", global);
        return d;
    }

    /** The data for one run's own view. */
    public static Map<String, Object> run(RunResult r) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("key", r.key());
        d.put("label", r.label());
        d.put("start", r.info.start());
        d.put("end", r.info.end());
        d.put("samples", r.info.samples());
        d.put("intervalMs", r.info.intervalMs());
        d.put("problems", r.info.problems());
        d.put("fileTable", Table.json("Files", "In the order they were read: by the time of their first snapshot. Skipped snapshots overlap with data already read.",
                List.of(new Table.Column("File", "code"), new Table.Column("Size", "bytes"), new Table.Column("First sample", "time"),
                        new Table.Column("Last sample", "time"), new Table.Column("Snapshots used", "int"), new Table.Column("Skipped", "int"),
                        new Table.Column("Problem", "text")), r.info.files(), null, false));
        d.put("t", r.info.times());
        d.put("tiles", r.tiles());
        d.put("series", r.values());
        Map<String, Object> pts = new LinkedHashMap<>();
        r.points().forEach((k, p) -> pts.put(k, points(p)));
        d.put("points", pts);
        d.put("tables", r.tables().stream().map(Table::toJson).toList());
        d.putAll(r.pageData());
        return d;
    }

    private static Map<String, Object> runSummary(RunResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", r.key());
        m.put("label", r.label());
        m.put("start", r.info.start());
        m.put("firstTs", r.info.firstTs());
        m.put("end", r.info.end());
        m.put("samples", r.info.samples());
        m.put("files", r.info.files().size());
        m.put("truncated", r.info.truncatedEnd());
        m.put("ended", Map.of("cause", r.end().cause().name(), "label", r.end().label(), "bad", r.end().cause().bad));
        Map<String, Object> values = new LinkedHashMap<>();
        r.metrics().forEach((metric, v) -> values.put(metric.id, v));
        m.put("m", values);
        return m;
    }

    /** All metrics any run reported, in their order. */
    private static List<Map<String, Object>> metrics(List<RunResult> runs) {
        Map<String, Metric> all = new LinkedHashMap<>();
        runs.forEach(r -> r.metrics().keySet().forEach(m -> all.putIfAbsent(m.id, m)));
        return all.values().stream().sorted(Comparator.comparingInt(m -> m.order)).map(Metric::toJson).toList();
    }

    /** Which series go in which chart, over all runs: {memory: [charts], threads: [charts]}. */
    private static Map<String, Object> layout(List<RunResult> runs) {
        Map<String, ChartDef> charts = new LinkedHashMap<>();
        Map<String, Map<String, RunOutput.SeriesDef>> series = new LinkedHashMap<>();
        for (RunResult r : runs)
            for (RunOutput.SeriesDef s : r.seriesDefs()) {
                charts.putIfAbsent(s.chart().id(), s.chart());
                series.computeIfAbsent(s.chart().id(), k -> new LinkedHashMap<>()).putIfAbsent(s.key(), s);
            }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ChartDef.MEMORY, new ArrayList<>());
        out.put(ChartDef.THREADS, new ArrayList<>());
        charts.values().stream().sorted(Comparator.comparingInt(ChartDef::order)).forEach(c -> {
            Map<String, Object> chart = new LinkedHashMap<>();
            chart.put("title", c.title());
            chart.put("unit", c.unit());
            chart.put("series", series.get(c.id()).values().stream()
                    .map(s -> Map.of("name", s.name(), "key", s.key(), "slot", s.slot(), "dash", s.dashed())).toList());
            @SuppressWarnings("unchecked") List<Object> section = (List<Object>) out.computeIfAbsent(c.section(), k -> new ArrayList<>());
            section.add(chart);
        });
        return out;
    }

    /**
     * Every series over all runs on one time axis, at most {@link #TIMELINE_POINTS} points: min, average and
     * max per bucket of samples, with a gap between runs.
     */
    private static Map<String, Object> timeline(List<RunResult> runs) {
        int total = runs.stream().mapToInt(r -> r.info.samples()).sum();
        int step = Math.max(1, (int) Math.ceil(total / (double) TIMELINE_POINTS));
        Set<String> keys = new LinkedHashSet<>();
        runs.forEach(r -> keys.addAll(r.values().keySet()));
        LongList t = new LongList();
        Map<String, DoubleList[]> band = new LinkedHashMap<>();
        for (String k : keys) band.put(k, new DoubleList[]{new DoubleList(), new DoubleList(), new DoubleList()});
        Map<String, List<double[]>> pts = new LinkedHashMap<>();
        for (RunResult r : runs) {
            long[] times = r.info.times();
            for (int i = 0; i < times.length; i += step) {
                int e = Math.min(times.length, i + step);
                double sum = 0;
                for (int j = i; j < e; j++) sum += times[j];
                t.add((long) (sum / (e - i)));
                for (String k : keys) addBucket(band.get(k), r.values().get(k), i, e);
            }
            t.add(r.info.end() + 1);   // a gap between runs
            for (DoubleList[] d : band.values()) for (DoubleList x : d) x.add(Double.NaN);
            r.points().forEach((k, p) -> {
                List<double[]> all = pts.computeIfAbsent(k, x -> new ArrayList<>());
                all.addAll(p);
                all.add(new double[]{r.info.end() + 1, Double.NaN});
            });
        }
        Map<String, Object> series = new LinkedHashMap<>();
        band.forEach((k, d) -> series.put(k, Map.of("lo", d[0].toArray(), "v", d[1].toArray(), "hi", d[2].toArray())));
        Map<String, Object> points = new LinkedHashMap<>();
        pts.forEach((k, p) -> points.put(k, points(p)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("t", t.toArray());
        out.put("segments", runs.stream().map(r -> new long[]{r.info.firstTs(), r.info.end()}).toList());
        out.put("series", series);
        out.put("points", points);
        return out;
    }

    /** Min, average and max of {@code values[from..to)}, NaN when all are missing (or the run has no such series). */
    private static void addBucket(DoubleList[] d, double[] values, int from, int to) {
        double lo = Double.NaN, hi = Double.NaN, sum = 0;
        int n = 0;
        if (values != null) for (int j = from; j < to; j++) {
            double v = values[j];
            if (Double.isNaN(v)) continue;
            lo = Double.isNaN(lo) ? v : Math.min(lo, v);
            hi = Double.isNaN(hi) ? v : Math.max(hi, v);
            sum += v;
            n++;
        }
        d[0].add(lo);
        d[1].add(n == 0 ? Double.NaN : sum / n);
        d[2].add(hi);
    }

    private static Map<String, Object> points(List<double[]> p) {
        long[] t = new long[p.size()];
        double[] v = new double[p.size()];
        for (int i = 0; i < t.length; i++) { t[i] = (long) p.get(i)[0]; v[i] = p.get(i)[1]; }
        return Map.of("t", t, "v", v);
    }

    private static List<TableMerger.RunTable> runTables(List<RunResult> runs) {
        List<TableMerger.RunTable> out = new ArrayList<>();
        for (RunResult r : runs) for (Table t : r.tables()) out.add(new TableMerger.RunTable(r.key(), r.label(), t));
        return out;
    }
}
