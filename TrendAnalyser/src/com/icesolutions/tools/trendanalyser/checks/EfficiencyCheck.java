package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashSet;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * What a request costs: CPU and allocation of the web server's threads (the thread groups that serve requests) and GC
 * time, per completed request. Background work is not in it, so the numbers do not move with the traffic and compare
 * runs fairly: a change from one run to the next is a change in the application (see {@link StepChangeCheck}).
 * <p>
 * Requests that are finished by other threads would be missing. The server's own times tell: when requests spend nearly
 * all their time on a thread ({@link #COVERED}), the web threads' CPU is their cost; otherwise there is no number.
 */
public final class EfficiencyCheck implements Check {
    static final long MIN_REQUESTS = 1000;
    static final double COVERED = 0.9;   // dispatch time / request time

    public static final Metric CPU_PER_REQUEST = Metric.of("cpuPerReq", "CPU per request (web threads)", "ms", 76).notable(2)
            .column("CPU/request");
    public static final Metric ALLOC_PER_REQUEST = Metric.of("allocPerReq", "Allocation per request (web threads)", "bytes", 77).notable(50 * Fmt.MB / 100)
            .column("Alloc/request");
    public static final Metric GC_PER_REQUEST = Metric.of("gcPerKReq", "GC time per 1000 requests", "ms", 78);

    private long requests, requestMs, timeMs, dispatchMs = -1, threadMs, gcMs, gcWallMs;
    private final Tally perGroup = new Tally(2);   // CPU ms and bytes per thread group
    private final Set<String> web = new HashSet<>();
    private boolean hasAlloc;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("server", "threads"); }

    @Override
    public void onSample(Sample s) {
        if (s.requests != null) {
            requests += s.requests.completed();
            requestMs += s.dt;
            timeMs += s.requests.timeMs();
            if (s.requests.dispatchMs() >= 0) dispatchMs = Math.max(0, dispatchMs) + s.requests.dispatchMs();
        }
        if (s.threadDeltasKnown) {
            threadMs += s.threadDt;
            for (ThreadSample t : s.threads) {
                if (t.request != null) web.add(t.group);
                if (t.allocBytes >= 0) hasAlloc = true;
                if (t.cpuMs > 0 || t.allocBytes > 0) perGroup.add(t.group, t.cpuMs, Math.max(0, t.allocBytes));
            }
        }
        if (s.gcKnown) { gcMs += s.gcMs; gcWallMs += s.dt; }
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (requests < MIN_REQUESTS || requestMs == 0) return;
        double perMs = (double) requests / requestMs;   // requests per ms
        boolean covered = dispatchMs < 0 || timeMs == 0 || dispatchMs >= COVERED * timeMs;
        long cpuMs = 0, bytes = 0;
        for (String g : web) { long[] v = perGroup.get(g); if (v != null) { cpuMs += v[0]; bytes += v[1]; } }
        boolean known = covered && !web.isEmpty() && threadMs > 0;
        Double cpu = known ? (Double) ((double) cpuMs / threadMs / perMs) : null, alloc = known && hasAlloc ? (Double) ((double) bytes / threadMs / perMs) : null;
        Double gc = gcWallMs > 0 ? (Double) (1000.0 * gcMs / gcWallMs / perMs) : null;
        out.tile("CPU per request", cpu, "ms", "web threads, " + Fmt.f("%,d", requests) + " requests");
        out.tile("Allocation per request", alloc, "bytes", "web threads");
        if (!covered) out.tile("Time on a web thread", 100.0 * dispatchMs / timeMs, "pct", "of the request time: other threads do the rest, so there is no CPU per request");
        out.metric(CPU_PER_REQUEST, cpu);
        out.metric(ALLOC_PER_REQUEST, alloc);
        out.metric(GC_PER_REQUEST, gc);
    }
}
