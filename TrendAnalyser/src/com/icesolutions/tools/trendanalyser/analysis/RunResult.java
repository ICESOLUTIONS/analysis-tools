package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Table;

/** A finished run: its facts and everything the checks reported. */
public final class RunResult {
    public final RunInfo info;
    final RunOutput output;
    private String pageJson;
    /** How the run ended, or where it stood at its last sample when it is the latest. Set once by the restart check. */
    private RunEnd end = RunEnd.UNDECIDED;

    RunResult(RunInfo info, RunOutput output) {
        this.info = info;
        this.output = output;
    }

    /** The data for this run's own view in the page (see {@link com.icesolutions.tools.trendanalyser.report.ReportModel#run}). */
    public String pageJson() { return pageJson; }

    /** Keeps the run's page data as JSON and frees what only that page needed. */
    void freezePage(String json) {
        pageJson = json;
        output.pageData.clear();
        output.tiles.clear();
    }

    public RunEnd end() { return end; }

    public void end(RunEnd e) { end = e; }

    public String key() { return info.key(); }

    public String label() { return info.label(); }

    public List<Finding> findings() { return output.findings; }

    public Map<Metric, Double> metrics() { return output.metrics; }

    public Double metric(Metric m) { return output.metrics.get(m); }

    public List<RunOutput.SeriesDef> seriesDefs() { return output.seriesDefs; }

    public Map<String, double[]> values() { return output.values; }

    public Map<String, List<double[]>> points() { return output.points; }

    public List<Table> tables() { return output.tables; }

    public List<Map<String, Object>> tiles() { return output.tiles; }

    public Map<String, Object> pageData() { return output.pageData; }

    /** Data a check attached for the cross-run checks, null when absent. */
    @SuppressWarnings("unchecked")
    public <T> T attachment(String name) { return (T) output.attachments.get(name); }

    /** Frees an attachment once a cross-run check has used it. */
    public void detach(String name) { output.attachments.remove(name); }
}
