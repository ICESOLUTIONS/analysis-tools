package com.icesolutions.tools.trendanalyser.report;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The kind of a finding, e.g. "heap-leak". Findings of one kind are grouped in the report, and a problem is
 * "the same" in two runs when kind and subject match. Declare kinds as constants in the check that reports them.
 *
 * @param event true for things that happen between runs or concern the data (a restart, an outage, a damaged file):
 *              they are shown, but are not problems that recur or get fixed
 */
public record Kind(String id, String label, boolean event) {
    private static final Map<String, Kind> ALL = new ConcurrentHashMap<>();

    /** A problem of a run. {@code label} names the group in the report, e.g. "Memory leak suspected". */
    public static Kind problem(String id, String label) { return register(new Kind(id, label, false)); }

    /** A restart, an outage or a data issue (see {@link #event}). */
    public static Kind event(String id, String label) { return register(new Kind(id, label, true)); }

    private static Kind register(Kind k) {
        Kind old = ALL.putIfAbsent(k.id, k);
        if (old != null && !old.equals(k)) throw new IllegalStateException("Kind id used twice: " + k.id);
        return k;
    }
}
