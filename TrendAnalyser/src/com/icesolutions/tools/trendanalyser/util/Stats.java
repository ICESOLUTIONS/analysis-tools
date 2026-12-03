package com.icesolutions.tools.trendanalyser.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Small numeric helpers: linear fits, the "floor" of a sawtooth series, medians. NaN marks a missing value. */
public final class Stats {
    private Stats() { }

    /** Result of a least-squares fit; slope is per hour. */
    public record Fit(double slope, double intercept, double r2, int n) { }

    /** Least squares over {time, value} points; x is hours since t0, so the slope is per hour. */
    public static Fit fit(List<double[]> pts, long t0) {
        int n = pts.size();
        double sx = 0, sy = 0, sxx = 0, sxy = 0, syy = 0;
        for (double[] p : pts) {
            double x = (p[0] - t0) / 3.6e6, y = p[1];
            sx += x; sy += y; sxx += x * x; sxy += x * y; syy += y * y;
        }
        double den = n * sxx - sx * sx;
        if (n < 2 || den == 0) return new Fit(0, sy / Math.max(1, n), 0, n);
        double slope = (n * sxy - sx * sy) / den, icpt = (sy - slope * sx) / n;
        double vy = n * syy - sy * sy;
        double r2 = vy == 0 ? 0 : Math.pow(n * sxy - sx * sy, 2) / (den * vy);
        return new Fit(slope, icpt, r2, n);
    }

    /** The values of the last hour of a run, without the unknown ones; empty when the run is not at least two hours long. */
    public static double[] lastHour(long[] times, double[] v) {
        int n = times.length;
        if (n == 0 || times[n - 1] - times[0] < 2 * 3_600_000L) return new double[0];
        return java.util.stream.IntStream.range(0, n).filter(i -> times[i] > times[n - 1] - 3_600_000L && !Double.isNaN(v[i])).mapToDouble(i -> v[i]).toArray();
    }

    /**
     * True when values rise steadily and still do at the end: the median of each third is above the one before, and the
     * last step is at least a third of the first. A line fits a single late jump (a nightly batch) or a curve that has
     * levelled off just as well.
     */
    public static boolean rises(List<double[]> pts) {
        int n = pts.size();
        if (n < 6) return false;
        double[] m = new double[3];
        for (int k = 0; k < 3; k++) m[k] = median(pts.subList(k * n / 3, (k + 1) * n / 3).stream().mapToDouble(p -> p[1]).toArray());
        double first = m[1] - m[0], last = m[2] - m[1];
        return first > 0 && last > 0 && last >= first / 3 && first >= last / 3;
    }

    /** Lowest value per time window from {@code from} on: for heap, approximately what survives GC. */
    public static List<double[]> floor(long[] t, double[] v, long from, long window) {
        List<double[]> out = new ArrayList<>();
        int i = 0;
        while (i < t.length && t[i] < from) i++;
        while (i < t.length) {
            long wEnd = t[i] + window;
            double min = Double.NaN;
            long at = t[i];
            for (; i < t.length && t[i] < wEnd; i++)
                if (!Double.isNaN(v[i]) && (Double.isNaN(min) || v[i] < min)) { min = v[i]; at = t[i]; }
            if (!Double.isNaN(min)) out.add(new double[]{at, min});
        }
        return out;
    }

    /** {time, value} points from {@code from} on, missing values left out. */
    public static List<double[]> after(long[] t, double[] v, long from) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < t.length; i++) if (t[i] >= from && !Double.isNaN(v[i])) out.add(new double[]{t[i], v[i]});
        return out;
    }

    public static long medianDelta(long[] t) {
        if (t.length < 2) return 0;
        long[] d = new long[t.length - 1];
        for (int i = 1; i < t.length; i++) d[i - 1] = t[i] - t[i - 1];
        Arrays.sort(d);
        return d[d.length / 2];
    }

    public static boolean hasData(double[] v) {
        for (double x : v) if (!Double.isNaN(x)) return true;
        return false;
    }

    /**
     * For a series from a block that is only in some snapshots (thread dumps in every third one, say): fills the
     * values of the samples without the block, between two known values, on a straight line, so the chart draws a line
     * instead of separate points. Only when leaving the block out is the rule (the usual distance between snapshots
     * that have it is more than one sample), and only across up to twice that distance: a block that is normally
     * there and left out for a while stays a gap, and so does a value that is missing for another reason.
     *
     * @param present per sample, whether the snapshot had the block
     */
    public static double[] bridged(double[] v, boolean[] present) {
        int n = Math.min(v.length, present.length);
        int[] at = java.util.stream.IntStream.range(0, n).filter(i -> present[i]).toArray();
        if (at.length < 3 || at.length == n) return v;
        int[] steps = new int[at.length - 1];
        for (int i = 1; i < at.length; i++) steps[i - 1] = at[i] - at[i - 1];
        Arrays.sort(steps);
        int usual = steps[steps.length / 2];
        if (usual < 2) return v;
        double[] out = v.clone();
        int a = -1;
        for (int b = 0; b < n; b++) {
            if (Double.isNaN(v[b])) continue;
            boolean bridge = a >= 0 && b - a >= 2 && b - a <= 2 * usual;
            for (int k = a + 1; bridge && k < b; k++) if (present[k]) bridge = false;
            for (int k = a + 1; bridge && k < b; k++) out[k] = v[a] + (v[b] - v[a]) * (k - a) / (b - a);
            a = b;
        }
        return out;
    }

    /**
     * The rhythm of events: the usual time between them when they come at regular intervals, -1 otherwise. Regular =
     * at least 5 events, and 8 of 10 gaps within {@code tolerance} (or a tenth of the usual gap, if that is more) of it.
     * @param times  event times, ascending
     * @param atLeast a shorter usual gap is no rhythm: events in most sampling intervals always look regular
     */
    public static long regularGap(long[] times, long tolerance, long atLeast) {
        if (times.length < 5) return -1;
        long[] gaps = new long[times.length - 1];
        for (int i = 1; i < times.length; i++) gaps[i - 1] = times[i] - times[i - 1];
        long[] sorted = gaps.clone();
        Arrays.sort(sorted);
        long usual = sorted[sorted.length / 2];
        if (usual <= 0 || usual < atLeast) return -1;
        long tol = Math.max(tolerance, usual / 10);
        int near = 0;
        for (long g : gaps) if (Math.abs(g - usual) <= tol) near++;
        return near >= 0.8 * gaps.length ? usual : -1;
    }

    /** Largest value, NaN when there is none. */
    public static double max(double[] v) { return Arrays.stream(v).filter(x -> !Double.isNaN(x)).max().orElse(Double.NaN); }

    /** Last value that is not missing, NaN when there is none. */
    public static double last(double[] v) {
        for (int i = v.length - 1; i >= 0; i--) if (!Double.isNaN(v[i])) return v[i];
        return Double.NaN;
    }

    /** Mean of the values that are not missing, NaN when there is none. */
    public static double mean(double[] v) { return Arrays.stream(v).filter(x -> !Double.isNaN(x)).average().orElse(Double.NaN); }

    public static double median(double[] v) {
        double[] s = Arrays.stream(v).filter(x -> !Double.isNaN(x)).sorted().toArray();
        return s.length == 0 ? Double.NaN : s[s.length / 2];
    }

    /** The value that this part (0–1) of the known values do not exceed; NaN when there is none. */
    public static double quantile(double[] v, double part) {
        double[] s = Arrays.stream(v).filter(x -> !Double.isNaN(x)).sorted().toArray();
        return s.length == 0 ? Double.NaN : s[Math.min(s.length - 1, (int) (part * s.length))];
    }

    /** Values rounded to 4 decimals, missing values as null (for sparklines in the page). */
    public static List<Object> rounded(double[] v) {
        List<Object> out = new ArrayList<>(v.length);
        for (double x : v) out.add(Double.isNaN(x) ? null : Math.round(x * 10000) / 10000.0);
        return out;
    }

    /** NaN as null, for values written to the page. */
    public static Double orNull(double v) { return Double.isNaN(v) ? null : v; }
}
