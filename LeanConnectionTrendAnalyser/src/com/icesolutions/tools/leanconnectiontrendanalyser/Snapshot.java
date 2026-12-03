package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

/** One {@code <sites date="...">} block of a trend file: every site with its tables at that moment. */
final class Snapshot {
    final LocalDateTime time;
    /** The {@code sites} attribute: how many sites the writer meant to write (-1 when missing). */
    final int declaredSites;
    final String file;
    /** site id → table name → entry, in file order. */
    final Map<String, Map<String, Entry>> sites = new LinkedHashMap<>();
    /** False when the file ended, or a new block started, before {@code </sites>}. */
    boolean complete;
    /** Why this snapshot does not cover all sites; null for a full snapshot. Set by {@link Dataset}. */
    String partial;

    Snapshot(LocalDateTime time, int declaredSites, String file) {
        this.time = time;
        this.declaredSites = declaredSites;
        this.file = file;
    }

    /** Minutes since 1970, reading the logged local time as if it were UTC (the file has no zone). */
    long t() {
        return time.toEpochSecond(ZoneOffset.UTC) / 60;
    }

    /** {@code <time>}: how long loading the table took, in microseconds. */
    record Time(long count, double total, double average, double min, double max,
                double shortAvg, double longAvg, double stdev) {}

    /** {@code <list objects size name>}: a table of a site. */
    record Entry(long objects, long size, Time time) {
        double loadMs() {
            return time == null ? Double.NaN : time.average() / 1000.0;
        }
    }
}
