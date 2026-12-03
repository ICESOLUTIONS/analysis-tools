package com.icesolutions.tools.trendanalyser.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Table;

/** What the cross-run checks report. Findings and metrics still belong to a run. */
public final class AllRunsOutput {
    final Map<String, Object> pageData = new LinkedHashMap<>();
    final List<Table> tables = new ArrayList<>();

    private java.util.Set<String> needs = java.util.Set.of();

    /** The check that reports next needs these blocks (see {@link CrossRunCheck#needs}). */
    public void reporting(java.util.Set<String> blocks) { needs = blocks; }

    /** A finding that belongs to a run (e.g. "restart after the heap filled up" belongs to the run after it). */
    public void add(RunResult run, Finding f) { f.defaultNeeds(needs); run.output.add(f); }

    public void metric(RunResult run, Metric m, Double value) { run.output.metric(m, value); }

    /** A table for the all-runs view only. */
    public void table(Table t) { tables.add(t); }

    /** Extra data for a special part of the all-runs view (call tree, method table). */
    public void pageData(String name, Object json) { pageData.put(name, json); }

    public Map<String, Object> pageData() { return pageData; }

    public List<Table> tables() { return tables; }
}
