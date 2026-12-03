package com.icesolutions.tools.trendanalyser.checks;

import java.util.LinkedHashMap;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.model.ObjectPoolInfo;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * The application's object and connection pools (commons-pool, DBCP): threads that wait to borrow, and whether the pool
 * is too small or its objects are held too long. How long an object is held on average follows from how many are in
 * use and how many are borrowed per second (Little's law); "in use" is read at the samples, so that is an estimate.
 */
public final class ObjectPoolCheck implements Check {
    static final long HELD_LONG_MS = 1000;   // held this long on average: the pool is not too small, its objects are kept too long
    static final int WAITED_SAMPLES = 2;     // samples with waiting threads for a warning

    static final Kind RAN_OUT = Kind.problem("object-pool", "Pools that ran out");

    /** One pool, followed through the run. */
    private static final class Pool {
        final DoubleList active = new DoubleList(), max = new DoubleList(), waiters = new DoubleList();
        long maxValue, mostWaiting, mostWaitingTs, firstWaitTs, lastWaitTs, longestWaitMs = -1, borrowedFrom = -1, borrowedTo, fromTs, toTs;
        int samples, waited, full;
        double activeSum;
    }

    private final Map<String, Pool> pools = new LinkedHashMap<>();
    private int samples;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        for (ObjectPoolInfo o : s.snap.objectPools) {
            Pool p = pools.computeIfAbsent(o.name(), k -> { Pool n = new Pool(); n.active.fill(samples); n.max.fill(samples); n.waiters.fill(samples); return n; });
            p.active.add(o.active() >= 0 ? o.active() : Double.NaN);
            p.max.add(o.max() > 0 ? o.max() : Double.NaN);
            p.waiters.add(o.waiters() >= 0 ? o.waiters() : Double.NaN);
            p.samples++;
            if (o.active() >= 0) p.activeSum += o.active();
            if (o.max() > 0) p.maxValue = o.max();
            if (o.full()) p.full++;
            if (o.waiters() > 0) {
                if (p.waited++ == 0) p.firstWaitTs = s.ts;
                p.lastWaitTs = s.ts;
                if (o.waiters() > p.mostWaiting) { p.mostWaiting = o.waiters(); p.mostWaitingTs = s.ts; }
            }
            if (o.longestWaitMs() >= 0) p.longestWaitMs = o.longestWaitMs();
            if (o.borrowed() >= 0) {
                if (p.borrowedFrom < 0 || o.borrowed() < p.borrowedTo) { p.borrowedFrom = o.borrowed(); p.fromTs = s.ts; }   // a new pool starts again
                p.borrowedTo = o.borrowed();
                p.toTs = s.ts;
            }
        }
        samples++;
        for (Pool p : pools.values()) { p.active.fill(samples); p.max.fill(samples); p.waiters.fill(samples); }
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        pools.forEach((name, p) -> {
            ChartDef chart = new ChartDef("objpool:" + name, ChartDef.THREADS, name + " (object pool)", "int", 210);
            out.series(chart, "objpool:" + name + ":active", "In use", 1, p.active.toArray());
            out.series(chart, "objpool:" + name + ":waiters", "Threads waiting", 2, p.waiters.toArray());
            out.series(chart, "objpool:" + name + ":max", "Max", 7, true, p.max.toArray());
            if (p.waited == 0 && p.full == 0) return;
            double perSecond = p.toTs > p.fromTs ? 1000.0 * (p.borrowedTo - p.borrowedFrom) / (p.toTs - p.fromTs) : Double.NaN;
            double heldMs = perSecond > 0 ? 1000.0 * (p.activeSum / Math.max(1, p.samples)) / perSecond : Double.NaN;
            boolean heldLong = heldMs >= HELD_LONG_MS;
            Severity sev = p.waited >= WAITED_SAMPLES ? Severity.WARNING : Severity.INFO;
            out.add(Finding.of(sev, RAN_OUT, p.waited > 0 ? "Threads waited for the pool “" + name + "” in " + Fmt.count(p.waited, "sample")
                                                          : "Pool “" + name + "”: all " + p.maxValue + " in use in " + Fmt.count(p.full, "sample"))
                    .fact("Pool", name + (p.maxValue > 0 ? ", at most " + p.maxValue + " at once" : ""))
                    .fact("Waiting", p.waited == 0 ? null : "up to " + p.mostWaiting + " threads, at " + Fmt.time(p.mostWaitingTs))
                    .fact("All in use", p.full == 0 ? null : "in " + p.full + " of " + p.samples + " samples")
                    .fact("Borrowed", Double.isNaN(perSecond) ? null : Fmt.f("%,.1f per second", perSecond))
                    .fact("Held", Double.isNaN(heldMs) ? null : Fmt.ms(Math.round(heldMs)) + " on average (est.: in use at the samples, divided by borrowed per second)")
                    .fact("Longest wait", p.longestWaitMs <= 0 ? null : Fmt.ms(p.longestWaitMs) + " since the pool was made")
                    .detail("Threads that cannot get an object from the pool wait for one; for a connection pool those are requests waiting for the database. "
                            + "Either the pool is too small for how often it is used, or its objects are kept too long.")
                    .action(Double.isNaN(heldMs) ? "Check whether the pool's maximum fits the load, and what keeps its objects longest."
                            : heldLong ? "Its objects are held " + Fmt.ms(Math.round(heldMs)) + " on average: find the code that keeps them during slow work (a connection held while waiting for something else) before making the pool larger."
                            : "Its objects are given back quickly (" + Fmt.ms(Math.round(heldMs)) + " on average), so the pool is too small for how often it is used: raise its maximum (" + p.maxValue + "), or borrow less often.")
                    .impact(p.waited > 0 ? "threads waited to borrow from it" : null)
                    .share(samples > 0 ? (double) Math.max(p.waited, p.full) / samples : Double.NaN, "of the samples")
                    .rate(samples > 0 ? 100.0 * p.waited / samples : Double.NaN, "pct")
                    .seen(p.waited > 0 ? p.firstWaitTs : run.firstTs(), p.waited > 0 ? p.lastWaitTs : run.end())
                    .evidence(Evidence.series(name + " (object pool)", "int", "objpool:" + name + ":active", "objpool:" + name + ":waiters", "objpool:" + name + ":max"))
                    .about(name));
        });
    }
}
