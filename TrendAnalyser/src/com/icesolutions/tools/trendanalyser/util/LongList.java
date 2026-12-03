package com.icesolutions.tools.trendanalyser.util;

import java.util.Arrays;

/** Growable list of longs. */
public final class LongList {
    private long[] a = new long[256];
    private int n;

    public void add(long v) {
        if (n == a.length) a = Arrays.copyOf(a, n * 2);
        a[n++] = v;
    }

    public long get(int i) { return a[i]; }

    public int size() { return n; }

    public long[] toArray() { return Arrays.copyOf(a, n); }
}
