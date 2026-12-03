package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Where application threads spend their time, from whole call stacks: a call tree (flame graph) and per-method
 * counts with their share over the run. "Working" = RUNNABLE (but not an idle thread in a native wait), BLOCKED or
 * waiting for a lock another thread holds; parked idle threads are left out of the shares.
 * <p>
 * A share that grows within a run is shown but is no finding: within one run growth cannot be told from the time of day
 * (a nightly batch, traffic that fades, a deadlock that counts as work). Growth from run to run is
 * {@link CodeAcrossRunsCheck}'s.
 */
public final class CodeProfileCheck implements Check {
    static final double SHOW_CHANGE = 0.025;   // methods whose share changes by this much are always in the table
    static final int MAX_TREE_NODES = 400_000, FLAME_NODES = 12_000;
    static final int MAX_METHODS = 20_000, METHODS_WITH_TIMELINE = 2_000;
    static final long FIRST_BUCKET_MS = 15 * 60_000L;   // method shares per time bucket; buckets double as runs grow
    static final int BUCKETS = 512;

    /** Attachments for {@link CodeAcrossRunsCheck}. */
    static final String TREE = "callTree", METHOD_STATS = "methodStats", WORKING_SAMPLES = "workingSamples", CPU_MS = "appCpuMs", TOP_LEVEL = "topLevel",
            SAMPLES = "profiledSamples";

    /** Counters of one method; inclusive = the method is anywhere on the stack. */
    private static final class Method {
        long samples, working, cpu, self, selfCpu, waits, request;   // request: in any state, on a thread that serves a request
        int[] workingPerBucket, cpuPerBucket;   // null for methods beyond METHODS_WITH_TIMELINE
    }

    private final CallTree tree = new CallTree(MAX_TREE_NODES);
    private final Map<String, Method> methods = new HashMap<>();
    private int methodsWithTimeline;
    private long start = -1, bucketMs = FIRST_BUCKET_MS;
    private int lastBucket = -1;
    private int[] workingPerBucket = new int[BUCKETS], cpuPerBucket = new int[BUCKETS];
    private long workingSamples, cpuMs, samples;
    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (start < 0) start = s.snap.uptime >= 0 ? s.ts - s.snap.uptime : s.ts;
        int bucket = bucket(s.ts);
        if (!s.threadDeltasKnown) return;   // no thread dump here, or none before it to count from: CPU per thread unknown
        samples++;
        for (ThreadSample t : s.threads) if (t.inApp()) add(t, bucket);
    }

    private void add(ThreadSample t, int bucket) {
        List<String> frames = t.info.frames;
        String leaf = Names.isApp(frames.get(0)) ? null : Names.method(frames.get(0));
        long cpu = t.creditCpuMs;   // its own CPU plus its share of what the group's threads used between samples
        boolean waiting = t.info.isWaiting(), working = t.info.isWorking();
        tree.add(t.endpointOrGroup(), t.path, leaf, cpu, waiting, Math.max(0, t.allocBytes));

        for (String name : new HashSet<>(t.path)) {
            Method m = methods.get(name);
            if (m == null) {
                if (methods.size() >= MAX_METHODS) continue;
                m = new Method();
                if (methodsWithTimeline++ < METHODS_WITH_TIMELINE) { m.workingPerBucket = new int[BUCKETS]; m.cpuPerBucket = new int[BUCKETS]; }
                methods.put(name, m);
            }
            m.samples++;
            m.cpu += cpu;
            if (waiting) m.waits++;
            if (working) m.working++;
            if (t.request != null) m.request++;
            if (m.workingPerBucket != null) { if (working) m.workingPerBucket[bucket]++; m.cpuPerBucket[bucket] += (int) cpu; }
        }
        if (!t.path.isEmpty()) {
            Method self = methods.get(t.path.get(t.path.size() - 1));
            if (self != null) { if (working) self.self++; self.selfCpu += cpu; }
        }
        if (working) { workingPerBucket[bucket]++; workingSamples++; }
        cpuPerBucket[bucket] += (int) cpu;
        cpuMs += cpu;
    }

    /** The time bucket of a sample; when the run outgrows the buckets, all buckets are merged pairwise. */
    private int bucket(long ts) {
        int b = (int) ((ts - start) / bucketMs);
        while (b >= BUCKETS) {
            bucketMs *= 2;
            halve(workingPerBucket);
            halve(cpuPerBucket);
            for (Method m : methods.values()) if (m.workingPerBucket != null) { halve(m.workingPerBucket); halve(m.cpuPerBucket); }
            lastBucket = lastBucket / 2;
            b = (int) ((ts - start) / bucketMs);
        }
        if (b > lastBucket) lastBucket = b;
        return Math.max(0, b);
    }

    private static void halve(int[] a) {
        for (int i = 0; i < a.length / 2; i++) a[i] = a[2 * i] + a[2 * i + 1];
        Arrays.fill(a, a.length / 2, a.length, 0);
    }

    // ---------------------------------------------------------------- end of run

    @Override
    public void finish(RunInfo run, RunOutput out) {
        Map<String, double[]> workTrends = new HashMap<>(), cpuTrends = new HashMap<>();
        methods.forEach((name, m) -> {
            if (m.workingPerBucket == null || m.working < 30) return;
            double[] w = trend(shares(m.workingPerBucket, workingPerBucket));
            if (w != null) workTrends.put(name, w);
            if (m.cpu > 0) {
                double[] c = trend(shares(m.cpuPerBucket, cpuPerBucket));
                if (c != null) cpuTrends.put(name, c);
            }
        });
        out.pageData("flame", tree.toJson(FLAME_NODES));
        out.pageData("methods", methodTable(workTrends, cpuTrends));

        Map<String, long[]> stats = new HashMap<>();
        for (String name : topMethods(300, 50, 20)) {
            Method m = methods.get(name);
            stats.put(name, new long[]{m.working, m.self, m.cpu, m.waits, m.request});
        }
        out.attach(TREE, tree);
        out.attach(TOP_LEVEL, tree.topLevel());
        out.attach(METHOD_STATS, stats);
        out.attach(WORKING_SAMPLES, workingSamples);
        out.attach(CPU_MS, cpuMs);
        out.attach(SAMPLES, samples);
        methods.clear();
    }

    /** Most working, most CPU and most waiting methods. */
    private Set<String> topMethods(int byWorking, int byCpu, int byWaits) {
        Set<String> pick = new LinkedHashSet<>();
        methods.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().working, a.getValue().working)).limit(byWorking).forEach(e -> pick.add(e.getKey()));
        methods.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().waits, a.getValue().waits)).limit(byWaits).forEach(e -> pick.add(e.getKey()));
        methods.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().cpu, a.getValue().cpu)).limit(byCpu).forEach(e -> pick.add(e.getKey()));
        return pick;
    }

    /** Rows for the page's method table: counters, share per time bucket, change in share. */
    private Map<String, Object> methodTable(Map<String, double[]> workTrends, Map<String, double[]> cpuTrends) {
        Set<String> pick = topMethods(60, 20, 10);
        workTrends.forEach((name, v) -> { if (v[1] - v[0] >= SHOW_CHANGE) pick.add(name); });
        List<Object> rows = new ArrayList<>();
        for (String name : pick) {
            Method m = methods.get(name);
            double[] w = workTrends.get(name), c = cpuTrends.get(name);
            rows.add(List.of(name, m.working, m.self, m.cpu, m.selfCpu, m.waits,
                    m.workingPerBucket == null ? List.of() : Stats.rounded(shares(m.workingPerBucket, workingPerBucket)),
                    w == null ? Double.NaN : w[1] - w[0], c == null ? Double.NaN : c[1] - c[0]));
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("bucketT", bucketStarts());
        json.put("rows", rows);
        json.put("total", workingSamples);
        json.put("totalCpu", cpuMs);
        return json;
    }

    private long[] bucketStarts() {
        long[] t = new long[lastBucket + 1];
        for (int b = 0; b <= lastBucket; b++) t[b] = start + b * bucketMs;
        return t;
    }

    /** Share of a method per bucket; NaN for buckets with too few samples. */
    private double[] shares(int[] method, int[] total) {
        double[] out = new double[lastBucket + 1];
        for (int b = 0; b <= lastBucket; b++) out[b] = total[b] >= 5 ? (double) method[b] / total[b] : Double.NaN;
        return out;
    }

    /** {early share, late share} over the buckets after warm-up, for the table; null with too few buckets. */
    private double[] trend(double[] shares) {
        int from = (int) Math.min(shares.length, Settings.get().warmupMs() / bucketMs + 1);
        List<double[]> pts = new ArrayList<>();
        for (int b = from; b < shares.length; b++)
            if (!Double.isNaN(shares[b])) pts.add(new double[]{b * 3.6e6, shares[b]});
        if (pts.size() < 6) return null;
        int k = Math.max(1, pts.size() / 5);
        double early = 0, late = 0;
        for (int i = 0; i < k; i++) { early += pts.get(i)[1]; late += pts.get(pts.size() - 1 - i)[1]; }
        return new double[]{early / k, late / k};
    }
}
