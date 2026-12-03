package com.icesolutions.tools.trendanalyser.util;

import java.util.Arrays;

/** Growable list of doubles; negative values (the trend files' "unknown") are stored as NaN. */
public final class DoubleList {
    private double[] a = new double[256];
    private int n;

    public void add(double v) {
        if (n == a.length) a = Arrays.copyOf(a, n * 2);
        a[n++] = v < 0 ? Double.NaN : v;
    }

    /** Pads with missing values up to {@code size} entries (for series that start later than the run). */
    public void fill(int size) { while (n < size) add(Double.NaN); }

    public int size() { return n; }

    public double[] toArray() { return Arrays.copyOf(a, n); }
}
