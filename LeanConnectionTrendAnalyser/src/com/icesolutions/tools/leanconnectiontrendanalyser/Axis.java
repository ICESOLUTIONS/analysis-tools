package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The time points the page draws. Up to {@value #MAX_RAW} snapshots each get their own point; beyond that the
 * snapshots are put in buckets of whole days (about {@value #TARGET} buckets), and each series shows its last
 * value in a bucket. The analysis itself always uses every snapshot.
 */
final class Axis {
    static final int MAX_RAW = 300;
    static final int TARGET = 240;

    final long[] t;
    final boolean[] full;
    final long bucketDays;
    private final long[] keys;

    private Axis(long[] t, boolean[] full, long bucketDays, long[] keys) {
        this.t = t;
        this.full = full;
        this.bucketDays = bucketDays;
        this.keys = keys;
    }

    /** Snapshots in time order. */
    static Axis of(List<Snapshot> snaps) {
        int n = snaps.size();
        long first = snaps.get(0).t(), last = snaps.get(n - 1).t();
        long bucketDays = n <= MAX_RAW ? 0 : Math.max(1, (long) Math.ceil((last - first) / 1440.0 / TARGET));
        List<Long> keys = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        List<Boolean> full = new ArrayList<>();
        for (Snapshot s : snaps) {
            long k = key(s.t(), bucketDays);
            int lastIdx = keys.size() - 1;
            if (lastIdx >= 0 && keys.get(lastIdx) == k) {
                times.set(lastIdx, s.t());
                full.set(lastIdx, full.get(lastIdx) || s.partial == null);
            } else {
                keys.add(k);
                times.add(s.t());
                full.add(s.partial == null);
            }
        }
        boolean[] f = new boolean[full.size()];
        for (int i = 0; i < f.length; i++) f[i] = full.get(i);
        return new Axis(times.stream().mapToLong(Long::longValue).toArray(), f, bucketDays,
                keys.stream().mapToLong(Long::longValue).toArray());
    }

    private static long key(long t, long bucketDays) {
        return bucketDays == 0 ? t : Math.floorDiv(Math.floorDiv(t, 1440), bucketDays);
    }

    int index(long time) {
        int i = Arrays.binarySearch(keys, key(time, bucketDays));
        return i < 0 ? -1 : i;
    }

    int length() {
        return t.length;
    }
}
