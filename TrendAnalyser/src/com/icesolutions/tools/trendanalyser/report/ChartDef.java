package com.icesolutions.tools.trendanalyser.report;

/**
 * A chart in the report. Checks add series to it by chart; the page draws every chart that has data, in
 * {@code order}, in its section, both for one run and over all runs. Shared charts are in {@link Charts}.
 *
 * @param section {@link #MEMORY} or {@link #THREADS}
 * @param unit    bytes, pct or int
 */
public record ChartDef(String id, String section, String title, String unit, int order) {
    public static final String MEMORY = "memory", THREADS = "threads";
}
