package com.icesolutions.tools.trendanalyser.report;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The chart that shows a finding, in the executive summary: a sparkline in the finding's row, and the full chart
 * when the row is opened. Attach it with {@link Finding#evidence}; the page draws it, so a check never needs page
 * code for it.
 */
public final class Evidence {
    private final Map<String, Object> json = new LinkedHashMap<>();

    private Evidence(String type, String title, String unit) {
        json.put("type", type);
        json.put("title", title);
        json.put("unit", unit);
    }

    /** Series of the finding's own run, by key (the keys checks use with {@code out.series} / {@code out.points}). */
    public static Evidence series(String title, String unit, String... keys) {
        Evidence e = new Evidence("series", title, unit);
        e.json.put("keys", List.of(keys));
        return e;
    }

    /** A metric, one point per run. */
    public static Evidence metric(Metric m) {
        Evidence e = new Evidence("metric", m.title, m.unit);
        e.json.put("id", m.id);
        return e;
    }

    /** One value per run (runs without a value are left out). @param unit pct, bytes, int, dur */
    public static Evidence perRun(String title, String unit, List<String> runKeys, double[] values) {
        Evidence e = new Evidence("perRun", title, unit);
        e.json.put("runs", runKeys);
        e.json.put("values", values);
        return e;
    }

    /** A line over time within the run. @param unit pct, bytes or int */
    public static Evidence overTime(String title, String unit, long[] times, double[] values) {
        Evidence e = new Evidence("time", title, unit);
        e.json.put("t", times);
        e.json.put("values", values);
        return e;
    }

    /**
     * A count per sample that is 0 most of the time (threads waiting for a lock). Only the samples with a count are
     * kept, with the zeros around them, so the chart has the resolution of the samples however long the run is. Very
     * many of them become the highest per quarter of an hour, hour or six hours.
     * @param at    indexes of the samples with a count, ascending
     * @param count the counts
     */
    public static Evidence counts(String title, long[] times, com.icesolutions.tools.trendanalyser.util.LongList at, com.icesolutions.tools.trendanalyser.util.LongList count) {
        int n = times.length;
        java.util.TreeMap<Long, Double> points = new java.util.TreeMap<>();
        long slice = 0;
        if (at.size() > MAX_COUNTS)
            for (long s : new long[]{15 * 60_000L, 3_600_000L, 6 * 3_600_000L}) { slice = s; if ((times[n - 1] - times[0]) / s <= MAX_COUNTS) break; }
        points.put(times[0], 0.0);
        points.put(times[n - 1], 0.0);
        if (slice > 0) for (long t = times[0]; t < times[n - 1]; t += slice) points.put(t, 0.0);
        for (int k = 0; k < at.size(); k++) {
            int i = (int) at.get(k);
            if (i >= n) break;
            if (slice > 0) { points.merge(times[0] + (times[i] - times[0]) / slice * slice, (double) count.get(k), Math::max); continue; }
            if (i > 0) points.putIfAbsent(times[i - 1], 0.0);
            points.put(times[i], (double) count.get(k));
            if (i + 1 < n) points.putIfAbsent(times[i + 1], 0.0);
        }
        return overTime(title + (slice > 0 ? ", most per " + com.icesolutions.tools.trendanalyser.util.Fmt.dur(slice) : ""), "int",
                points.keySet().stream().mapToLong(Long::longValue).toArray(), points.values().stream().mapToDouble(Double::doubleValue).toArray()).sparkPeak();
    }

    private static final int MAX_COUNTS = 1500;

    /** Two values per label side by side, e.g. "around full GCs" vs "normally". @param unit pct or int */
    public static Evidence compare(String title, String unit, String aName, String bName, List<String> labels, double[] a, double[] b) {
        Evidence e = new Evidence("compare", title, unit);
        e.json.put("aName", aName);
        e.json.put("bName", bName);
        e.json.put("labels", labels);
        e.json.put("a", a);
        e.json.put("b", b);
        return e;
    }

    /** For {@link #series}: the key the sparkline shows (default: the first). */
    public Evidence sparkline(String key) {
        json.put("spark", key);
        return this;
    }

    /** The number next to the sparkline is the highest value instead of the last: for spikes and bursts, where the last value is usually 0. */
    public Evidence sparkPeak() {
        json.put("sparkValue", "max");
        return this;
    }

    Map<String, Object> toJson() { return json; }
}
