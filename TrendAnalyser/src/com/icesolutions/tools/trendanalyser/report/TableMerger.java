package com.icesolutions.tools.trendanalyser.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Combines the tables of all runs for the all-runs view, following each table's merge rule. */
public final class TableMerger {
    private static final int ROWS = 30;

    /** One run's version of a table. */
    public record RunTable(String runKey, String runLabel, Table table) { }

    private TableMerger() { }

    /** @param tables every run's tables; tables with the same title are combined */
    public static List<Map<String, Object>> merge(List<RunTable> tables) {
        Map<String, List<RunTable>> byTitle = new LinkedHashMap<>();
        for (RunTable t : tables) if (t.table().mergesOverRuns()) byTitle.computeIfAbsent(t.table().title, k -> new ArrayList<>()).add(t);
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<RunTable> group : byTitle.values()) {
            Table first = group.get(0).table();
            out.add(first.eventsSortColumn != null ? events(first, group) : byKey(first, group));
        }
        return out;
    }

    /** A row with the value it is sorted by. */
    private record Sortable(List<Object> row, double sortValue, String mark) { }

    /** The first {@link #ROWS}, plus rows behind a warning or critical finding further down, up to twice that many. */
    private static <T> List<T> shown(List<T> sorted, java.util.function.Function<T, String> mark) {
        List<T> out = new ArrayList<>();
        for (int i = 0; i < sorted.size() && out.size() < 2 * ROWS; i++) {
            String mk = mark.apply(sorted.get(i));
            if (i < ROWS || (mk != null && !mk.equals(Severity.INFO.name()))) out.add(sorted.get(i));
        }
        return out;
    }

    /** Every row of every run, with the run as the second column, highest sort column first. Clicking a row opens the run. */
    private static Map<String, Object> events(Table first, List<RunTable> group) {
        int sortCol = first.columnIndex(first.eventsSortColumn);
        List<Sortable> rows = new ArrayList<>();
        for (RunTable rt : group) {
            for (int k = 0; k < rt.table().rows.size(); k++) {
                List<Object> r = rt.table().rows.get(k);
                List<Object> row = new ArrayList<>(r);
                row.add(1, rt.runLabel());
                row.add(rt.runKey());   // not shown: the run to open
                rows.add(new Sortable(row, number(r.get(sortCol), Double.NEGATIVE_INFINITY), rt.table().marks.get(k)));
            }
        }
        rows.sort(Comparator.comparingDouble(Sortable::sortValue).reversed());
        List<Table.Column> cols = new ArrayList<>(first.cols);
        cols.add(1, new Table.Column("Run", "text"));
        List<Sortable> show = shown(rows, Sortable::mark);
        Map<String, Object> json = Table.json(first.title, first.note + " All runs; click a row to open its run.", cols,
                show.stream().map(Sortable::row).toList(), show.stream().map(Sortable::mark).toList(), true);
        json.put("total", rows.size());
        Map<String, Integer> counts = Table.markCounts(rows.stream().map(Sortable::mark).toList());
        if (!counts.isEmpty()) json.put("markCounts", counts);
        return json;
    }

    /** The rows of one key over all runs. */
    private static final class Merged {
        final List<Object> key;
        final double[] values;
        int runs;
        String mark;   // the most urgent mark of its rows in any run

        Merged(List<Object> key, int n) { this.key = key; this.values = new double[n]; java.util.Arrays.fill(values, Double.NaN); }
    }

    /** One row per key: the aggregated columns, plus in how many runs the key appeared. */
    private static Map<String, Object> byKey(Table first, List<RunTable> group) {
        List<String> aggregated = new ArrayList<>(first.aggregates.keySet());
        int[] col = aggregated.stream().mapToInt(first::columnIndex).toArray();
        Map<List<Object>, Merged> merged = new LinkedHashMap<>();
        for (RunTable rt : group) {
            for (int k = 0; k < rt.table().rows.size(); k++) {
                List<Object> r = rt.table().rows.get(k);
                List<Object> key = List.copyOf(r.subList(0, first.keyColumns).stream().map(String::valueOf).toList());
                Merged m = merged.computeIfAbsent(key, x -> new Merged(x, col.length));
                for (int i = 0; i < col.length; i++) {
                    double v = number(r.get(col[i]), Double.NaN);   // unknown in every run stays unknown, not 0
                    if (Double.isNaN(v)) continue;
                    if (Double.isNaN(m.values[i])) m.values[i] = v;
                    else m.values[i] = first.aggregates.get(aggregated.get(i)) == Table.Agg.SUM ? m.values[i] + v : Math.max(m.values[i], v);
                }
                m.runs++;
                m.mark = Table.worse(m.mark, rt.table().marks.get(k));
            }
        }
        List<Table.Column> cols = new ArrayList<>(first.cols.subList(0, first.keyColumns));
        for (int i : col) cols.add(first.cols.get(i));
        cols.add(new Table.Column("Runs", "int"));
        List<Merged> show = shown(merged.values().stream()
                .sorted(Comparator.comparingDouble((Merged m) -> m.values.length == 0 || Double.isNaN(m.values[0]) ? -1 : m.values[0]).reversed()).toList(), m -> m.mark);
        List<List<Object>> rows = show.stream().map(m -> {
            List<Object> row = new ArrayList<>(m.key);
            for (double v : m.values) row.add(v);
            row.add(m.runs);
            return row;
        }).toList();
        Map<String, Object> json = Table.json(first.title, "Over all runs.", cols, rows, show.stream().map(m -> m.mark).toList(), false);
        json.put("total", merged.size());
        Map<String, Integer> counts = Table.markCounts(merged.values().stream().map(m -> m.mark).toList());
        if (!counts.isEmpty()) json.put("markCounts", counts);
        return json;
    }

    private static double number(Object o, double otherwise) { return o instanceof Number n ? n.doubleValue() : otherwise; }
}
