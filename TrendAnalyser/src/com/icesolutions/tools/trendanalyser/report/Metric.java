package com.icesolutions.tools.trendanalyser.report;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One number per run (uptime, live heap at the end, GC overhead, ...). The all-runs view shows it as a
 * point per run in "Run by run", optionally as a column of the runs table.
 * Declare metrics as constants in the check that reports them:
 * <pre>
 * static final Metric GC = Metric.of("gcAvg", "GC overhead", "pct", 50).column("GC");
 * </pre>
 */
public final class Metric {
    public final String id, title, unit;
    public final int order;
    private String column;
    private Metric lastHour;
    private boolean chart = true;
    private String group, seriesName, range;
    private boolean tooltipOnly;
    private double notable;
    private boolean growsWithUptime, byLoad;

    private Metric(String id, String title, String unit, int order) {
        this.id = id;
        this.title = title;
        this.unit = unit;
        this.order = order;
    }

    /**
     * @param unit  dur, bytes, mbh, pct or int
     * @param order position among the metrics (charts and table columns)
     */
    public static Metric of(String id, String title, String unit, int order) { return new Metric(id, title, unit, order); }

    /** The smallest difference (in the metric's unit) that is worth pointing out, however large it is as a percentage. */
    public Metric notable(double difference) { this.notable = difference; return this; }

    /** Grows the longer a run lasts, so it is only compared with runs of similar length. */
    public Metric growsWithUptime() { this.growsWithUptime = true; return this; }

    /** Follows the traffic, and so the hours of the day a run covers: only compared between runs that cover a whole day. */
    public Metric byLoad() { this.byLoad = true; return this; }

    /** Also a column in the runs table, with this header. */
    public Metric column(String header) { this.column = header; return this; }

    /** The same number over the last hour of the run only: what it is now, next to the average of the run. */
    public Metric lastHour(Metric m) { this.lastHour = m; return this; }

    /** Not drawn in "Run by run". */
    public Metric noChart() { this.chart = false; return this; }

    /**
     * Drawn as a line in a chart shared with the other metrics of the same {@code group} (the chart's title), so
     * related numbers are compared on one axis. Only for metrics with the same unit and a comparable scale.
     */
    public Metric chartWith(String group, String name) { this.group = group; this.seriesName = name; return this; }

    /** One end of a bar per run, from the {@code end == false} metric to the {@code end == true} one, in the chart {@code group}. */
    public Metric rangeIn(String group, String name, boolean end) { chartWith(group, name); this.range = end ? "to" : "from"; return this; }

    /** Not drawn, but shown in the tooltip of the chart {@code group} (e.g. a number in another unit that explains it). */
    public Metric tooltipIn(String group, String name) { chartWith(group, name); this.tooltipOnly = true; return this; }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("title", title);
        m.put("unit", unit);
        m.put("order", order);
        m.put("chart", chart);
        if (notable > 0) m.put("notable", notable);
        if (growsWithUptime) m.put("growsWithUptime", true);
        if (byLoad) m.put("byLoad", true);
        if (group != null) {
            m.put("group", group);
            m.put("series", seriesName);
            if (range != null) m.put("range", range);
            if (tooltipOnly) m.put("tooltipOnly", true);
        }
        if (column != null) m.put("column", column);
        if (lastHour != null) m.put("lastHour", lastHour.id);
        return m;
    }
}
