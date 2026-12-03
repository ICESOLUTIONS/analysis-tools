package com.icesolutions.tools.trendanalyser.util;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Counters per key, a few longs per key. Capped at {@link #MAX_KEYS} keys so that unexpected data
 * (e.g. unique names) cannot exhaust memory; keys beyond the cap are not counted.
 */
public final class Tally {
    public static final int MAX_KEYS = 5000;

    private final Map<String, long[]> counts = new HashMap<>();
    private final int width;

    /** @param width number of counters per key */
    public Tally(int width) { this.width = width; }

    /** The counters of a key, created on first use; null when the cap is reached. */
    public long[] of(String key) {
        long[] v = counts.get(key);
        if (v == null && counts.size() < MAX_KEYS) counts.put(key, v = new long[width]);
        return v;
    }

    /** Adds the given values to the first counters of the key. */
    public void add(String key, long... values) {
        long[] v = of(key);
        if (v != null) for (int i = 0; i < values.length; i++) v[i] += values[i];
    }

    public long[] get(String key) { return counts.get(key); }

    public Map<String, long[]> map() { return counts; }

    public boolean isEmpty() { return counts.isEmpty(); }

    /** Sum of one counter over all keys. */
    public long total(int col) { return counts.values().stream().mapToLong(v -> v[col]).sum(); }

    /** Entries sorted by a score, highest first. */
    public List<Map.Entry<String, long[]>> sortedBy(ToLongFunction<long[]> score) {
        return counts.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> score.applyAsLong(e.getValue())).reversed())
                .toList();
    }

    /** Entries sorted by one counter, highest first. */
    public List<Map.Entry<String, long[]>> sortedBy(int col) { return sortedBy(v -> v[col]); }
}
