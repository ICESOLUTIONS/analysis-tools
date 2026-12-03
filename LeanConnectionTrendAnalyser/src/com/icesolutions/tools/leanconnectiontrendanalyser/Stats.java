package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.Arrays;

/** Small robust statistics. */
final class Stats {
    private Stats() {}

    static double median(double[] a, int n) {
        if (n == 0) return Double.NaN;
        double[] c = Arrays.copyOf(a, n);
        Arrays.sort(c);
        return n % 2 == 1 ? c[n / 2] : (c[n / 2 - 1] + c[n / 2]) / 2;
    }

    /**
     * Theil–Sen slope: the median of the slopes between all pairs of points. One odd value (a slow start, a
     * busy day) hardly moves it, unlike a least-squares fit. Above 150 points an even selection is used.
     */
    static double theilSen(double[] x, double[] y, int n) {
        if (n < 2) return Double.NaN;
        int m = Math.min(n, 150);
        int[] idx = new int[m];
        for (int k = 0; k < m; k++) idx[k] = m == n ? k : (int) Math.round(k * (n - 1) / (double) (m - 1));
        double[] slopes = new double[m * (m - 1) / 2];
        int c = 0;
        for (int i = 0; i < m; i++) {
            for (int j = i + 1; j < m; j++) {
                double dx = x[idx[j]] - x[idx[i]];
                if (dx > 0) slopes[c++] = (y[idx[j]] - y[idx[i]]) / dx;
            }
        }
        return median(slopes, c);
    }
}
