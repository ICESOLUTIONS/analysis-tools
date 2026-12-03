package com.icesolutions.tools.trendanalyser.report;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A table for the run view, optionally with a rule for combining it over all runs:
 * <pre>
 * Table t = Table.of("Endpoints occupying threads", "Requests in flight when a sample was taken.")
 *         .col("Endpoint", "code").col("Sightings", "int").col("CPU", "ms")
 *         .mergeByKey(1, "Sightings", Agg.SUM, "CPU", Agg.SUM);
 * t.row("GET /api/x", 120, 4500);
 * </pre>
 * Column formats: text, code, int, num, pct, share, ms, dur, time, bytes, mbh, pp, spark.
 * Add rows sorted the way they should be shown; the run view shows the first {@link #show} rows. A row behind a
 * finding is marked with the finding's severity ({@link #mark}) right after it is added: the page highlights it,
 * always shows it, and the table's folded header counts it.
 */
public final class Table {
    public enum Agg { SUM, MAX }

    public record Column(String name, String fmt) { }

    public final String title, note;
    final List<Column> cols = new ArrayList<>();
    final List<List<Object>> rows = new ArrayList<>();
    final List<String> marks = new ArrayList<>();   // per row: the severity of the finding behind it, null for none
    private int show = 15;
    // how the table is combined over all runs; none = the table only appears in the run view
    String eventsSortColumn;
    int keyColumns;
    final Map<String, Agg> aggregates = new LinkedHashMap<>();

    private Table(String title, String note) { this.title = title; this.note = note; }

    public static Table of(String title, String note) { return new Table(title, note); }

    public Table col(String name, String fmt) { cols.add(new Column(name, fmt)); return this; }

    public Table row(Object... values) { rows.add(Arrays.asList(values)); marks.add(null); return this; }

    /** Marks the row added last as the one behind a finding of this severity (null: no finding). */
    public Table mark(Severity severity) {
        if (!rows.isEmpty() && severity != null) marks.set(rows.size() - 1, severity.name());
        return this;
    }

    /** Rows shown in the run view (all rows are used when combining runs). */
    public Table show(int rows) { this.show = rows; return this; }

    /**
     * All runs: every row of every run, with the run added as a column, highest {@code sortColumn} first.
     * For things that happen at a moment: a loop, a long request, a full GC.
     */
    public Table mergeAsEvents(String sortColumn) { this.eventsSortColumn = sortColumn; return this; }

    /**
     * All runs: one row per key (the first {@code keyColumns} columns), the named columns summed or maxed,
     * plus the number of runs. Other columns are left out. For totals: endpoints, locks, thread groups.
     */
    public Table mergeByKey(int keyColumns, Object... columnAggPairs) {
        this.keyColumns = keyColumns;
        for (int i = 0; i < columnAggPairs.length; i += 2) aggregates.put((String) columnAggPairs[i], (Agg) columnAggPairs[i + 1]);
        return this;
    }

    public boolean mergesOverRuns() { return eventsSortColumn != null || keyColumns > 0; }

    public boolean isEmpty() { return rows.isEmpty(); }

    public List<List<Object>> rows() { return rows; }

    int columnIndex(String name) {
        for (int i = 0; i < cols.size(); i++) if (cols.get(i).name().equals(name)) return i;
        throw new IllegalArgumentException("No column " + name + " in table " + title);
    }

    /** Rows behind a warning or critical finding that are shown beyond {@link #show}. */
    static final int MAX_EXTRA_MARKED = 50;

    /** The table as the run view shows it: the first {@link #show} rows, plus rows behind a warning or critical finding further down. */
    public Map<String, Object> toJson() {
        List<List<Object>> shown = new ArrayList<>();
        List<String> shownMarks = new ArrayList<>();
        int extra = 0;
        for (int i = 0; i < rows.size(); i++) {
            String mk = marks.get(i);
            boolean urgent = mk != null && !mk.equals(Severity.INFO.name());
            if (i < show || (urgent && extra++ < MAX_EXTRA_MARKED)) { shown.add(rows.get(i)); shownMarks.add(mk); }
        }
        Map<String, Object> m = json(title, note, cols, shown, shownMarks, false);
        m.put("total", rows.size());
        Map<String, Integer> counts = markCounts(marks);
        if (!counts.isEmpty()) m.put("markCounts", counts);
        return m;
    }

    /** How many rows are behind a finding, per severity, over all rows (not only those shown). */
    static Map<String, Integer> markCounts(List<String> marks) {
        Map<String, Integer> c = new LinkedHashMap<>();
        for (String mk : marks) if (mk != null) c.merge(mk, 1, Integer::sum);
        return c;
    }

    /**
     * @param marks  per row the severity of the finding behind it, or null; left out when no row is marked
     * @param runCol the last value of each row is a run key (not shown): clicking the row opens that run
     */
    static Map<String, Object> json(String title, String note, List<Column> cols, List<List<Object>> rows, List<String> marks, boolean runCol) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("note", note);
        m.put("cols", cols.stream().map(c -> Map.of("name", c.name(), "fmt", c.fmt())).toList());
        m.put("rows", rows);
        if (marks != null && marks.stream().anyMatch(java.util.Objects::nonNull)) m.put("marks", marks);
        if (runCol) m.put("runCol", true);
        return m;
    }

    /** The more urgent of two marks (CRITICAL before WARNING before INFO); null counts as none. */
    public static String worse(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return Severity.valueOf(a).ordinal() <= Severity.valueOf(b).ordinal() ? a : b;
    }
}
