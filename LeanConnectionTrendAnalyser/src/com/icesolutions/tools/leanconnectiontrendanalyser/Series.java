package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.Arrays;

/**
 * The values of one table of one site over time; with an empty table name the sum of a site's tables, and with
 * an empty site as well the sum of all sites (full snapshots only).
 */
final class Series {
    final String site, table;
    long[] t = new long[8], obj = new long[8], size = new long[8];
    /** Load time in ms; NaN where the table had no {@code <time>}. */
    double[] load = new double[8];
    int n;
    boolean hasLoad;
    SeriesStats st;

    Series(String site, String table) {
        this.site = site;
        this.table = table;
    }

    boolean isTotal() {
        return site.isEmpty();
    }

    boolean isSite() {
        return !site.isEmpty() && table.isEmpty();
    }

    boolean isTable() {
        return !table.isEmpty();
    }

    void add(long time, long objects, long bytes, double loadMs) {
        if (n > 0 && time <= t[n - 1]) {
            if (time < t[n - 1]) throw new IllegalArgumentException("points must be added in time order");
            n--; // same moment twice: the later one wins
        }
        if (n == t.length) {
            int c = n * 2;
            t = Arrays.copyOf(t, c);
            obj = Arrays.copyOf(obj, c);
            size = Arrays.copyOf(size, c);
            load = Arrays.copyOf(load, c);
        }
        t[n] = time;
        obj[n] = objects;
        size[n] = bytes;
        load[n] = loadMs;
        n++;
        if (!Double.isNaN(loadMs)) hasLoad = true;
    }

    String label() {
        if (isTotal()) return "All sites";
        return isSite() ? site : site + " · " + table;
    }
}
