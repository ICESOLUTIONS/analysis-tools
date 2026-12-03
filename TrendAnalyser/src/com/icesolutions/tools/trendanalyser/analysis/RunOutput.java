package com.icesolutions.tools.trendanalyser.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.util.Stats;

/** What the checks report for one run. The page is laid out from this; checks need no HTML. */
public final class RunOutput {
    /** A line in a chart: which chart, its key (the same key in every run), legend name, colour slot 1-8. */
    public record SeriesDef(ChartDef chart, String key, String name, int slot, boolean dashed) { }

    final RunInfo run;
    final List<Finding> findings = new ArrayList<>();
    final List<Map<String, Object>> tiles = new ArrayList<>();
    final List<SeriesDef> seriesDefs = new ArrayList<>();
    final Map<String, double[]> values = new LinkedHashMap<>();       // one value per sample
    final Map<String, List<double[]>> points = new LinkedHashMap<>(); // {time, value} pairs at their own times
    final Map<Metric, Double> metrics = new LinkedHashMap<>();
    final List<Table> tables = new ArrayList<>();
    final Map<String, Object> pageData = new LinkedHashMap<>();
    final Map<String, Object> attachments = new LinkedHashMap<>();

    RunOutput(RunInfo run) { this.run = run; }

    private java.util.Set<String> needs = java.util.Set.of();

    /** The check that reports next needs these blocks (see {@link Check#needs}). */
    void reporting(java.util.Set<String> blocks) { needs = blocks; }

    public void add(Finding f) {
        f.defaultNeeds(needs);
        findings.add(f.inRun(run.key(), run.label()));
    }

    /**
     * A number at the top of the run view; left out when the value is unknown (null or NaN), e.g. a block the files don't have.
     * @param fmt as for table columns; {@code sub} is a small line below
     */
    public void tile(String label, Object value, String fmt, String sub) {
        if (value == null || value instanceof Double d && d.isNaN()) return;
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("label", label);
        t.put("value", value instanceof Double d ? Stats.orNull(d) : value);
        t.put("fmt", fmt);
        t.put("sub", sub);
        tiles.add(t);
    }

    /** A line with one value per sample (NaN = missing). Left out when it has no data. */
    public void series(ChartDef chart, String key, String name, int slot, double[] perSample) { series(chart, key, name, slot, false, perSample); }

    public void series(ChartDef chart, String key, String name, int slot, boolean dashed, double[] perSample) {
        if (!Stats.hasData(perSample)) return;
        seriesDefs.add(new SeriesDef(chart, key, name, slot, dashed));
        values.put(key, perSample);
    }

    /**
     * A line with one value per sample that comes from the thread dump (thread counts, CPU and allocation per thread,
     * requests in flight). When thread dumps are only in some snapshots, the samples in between are joined on a line
     * (see {@link Stats#bridged}); otherwise the same as {@link #series}.
     */
    public void threadSeries(ChartDef chart, String key, String name, int slot, double[] perSample) { threadSeries(chart, key, name, slot, false, perSample); }

    public void threadSeries(ChartDef chart, String key, String name, int slot, boolean dashed, double[] perSample) {
        series(chart, key, name, slot, dashed, Stats.bridged(perSample, run.threadDumps()));
    }

    /** A line through {time, value} points that are not on the sample times (e.g. the heap after GC). */
    public void points(ChartDef chart, String key, String name, int slot, boolean dashed, List<double[]> pts) {
        if (pts.size() < 2) return;
        seriesDefs.add(new SeriesDef(chart, key, name, slot, dashed));
        points.put(key, pts);
    }

    /** A number for "Run by run" and the runs table. */
    public void metric(Metric m, double value) { metrics.put(m, Stats.orNull(value)); }

    public void metric(Metric m, Double value) { metrics.put(m, value); }

    /** A table in the run view's details; combined over all runs when the table has a merge rule. */
    public void table(Table t) { tables.add(t); }

    /** Extra data for a special part of the page (call tree, method table). */
    public void pageData(String name, Object json) { pageData.put(name, json); }

    /** Data for a {@link CrossRunCheck}; not written to the page. */
    public void attach(String name, Object value) { attachments.put(name, value); }
}
