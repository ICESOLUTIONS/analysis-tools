package com.icesolutions.tools.trendanalyser.analysis;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * An amount per sample (CPU, bytes) of the application's threads: those of the thread groups that run application code.
 * Which groups those are is only known at the end of the run (a pool may first be caught in application code after
 * hours), so the amounts are kept per group until then.
 */
public final class AppTotals {
    private static final int MAX_GROUPS = 200;

    private final ToLongFunction<ThreadSample> amount;
    private final Map<String, double[]> perGroup = new HashMap<>();
    private final Set<String> app = new HashSet<>();
    private int n;

    public AppTotals(ToLongFunction<ThreadSample> amount) { this.amount = amount; }

    /** @param known false when the amounts of this sample are unknown */
    public void add(Sample s, boolean known) {
        if (known) for (ThreadSample t : s.threads) {
            if (t.inApp()) app.add(t.group);
            long a = amount.applyAsLong(t);
            if (a <= 0) continue;
            double[] v = perGroup.get(t.group);
            if (v == null && perGroup.size() >= MAX_GROUPS) continue;
            if (v == null || v.length <= n) perGroup.put(t.group, v = v == null ? new double[Math.max(256, n + 1)] : Arrays.copyOf(v, Math.max(n + 1, v.length * 2)));
            v[n] += a;
        }
        n++;
    }

    /** Per sample, the amount of the application's threads (0 for samples where it is unknown). */
    public double[] values() {
        double[] out = new double[n];
        for (String g : app) {
            double[] v = perGroup.get(g);
            if (v != null) for (int i = 0; i < Math.min(n, v.length); i++) out[i] += v[i];
        }
        return out;
    }
}
