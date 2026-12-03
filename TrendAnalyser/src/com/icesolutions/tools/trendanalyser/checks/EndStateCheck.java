package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ServiceInfo;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * What was unusual in the last samples of a run: a full thread pool, GC taking over, a request running for minutes. Only
 * what this run hardly ever shows otherwise counts (a long poll that is open all day is not a sign of anything), and
 * even that is an observation, never the reason for a restart.
 * <p>
 * The clearest sign is a finding of its own: requests in flight but none completing for two intervals or more. At the
 * end of a run the application hung, and may still hang when it is the latest.
 */
public final class EndStateCheck implements Check {
    /** Attachment: the signs of trouble in the last samples, most telling first; empty when the run ended quietly. */
    static final String END_STATE = "endState";

    static final double POOL_FULL = 0.9, CPU_FULL = 0.9, GC_HEAVY = 25;
    static final double RARE = 0.05;           // a sign counts when at most this part of the run's other samples show it
    static final long OLD_REQUEST_MS = 5 * 60_000L;
    static final int HUNG_INTERVALS = 2;       // intervals in a row without a completed request, although new ones came in in as many or the pool was full...
    static final long HUNG_MS = 5 * 60_000L;   // ...and at least this long...
    static final int HUNG_IN_FLIGHT = 2;       // ...with at least this many in flight at their ends...
    static final double HUNG_USUAL = 10;       // ...where this many usually complete per interval...
    static final double HUNG_PILE = 0.9;       // ...and more are in flight than in this part of the run's other samples: quiet hours with a few open long polls are not a hang

    static final Kind HUNG = Kind.problem("hung", "No request completes");

    /** One sample, as far as its blocks have it (-1: unknown). */
    private record State(long ts, long dt, int poolBusy, int poolMax, String pool, int inFlight, long oldestMs, double gcPct,
                         double cpuShare, long started, long completed, int threads, long fullGcs) { }

    /** Intervals in a row in which nothing completed while requests were in flight. */
    private static final class Stall {
        long from, to;
        int intervals, inFlight, arrivals;   // arrivals: intervals in which new requests came in
        int first, last;                     // the samples at their ends, by index
        long started;
        boolean poolFull;
        final Tally where = new Tally(1), endpoints = new Tally(1);
    }

    private State last, beforeLast;
    private final java.util.Map<String, Integer> shown = new java.util.HashMap<>();   // per sign, how many samples show it
    private int seen;
    private Stall stall, longest;
    private final DoubleList inFlight = new DoubleList(), threads = new DoubleList(), completed = new DoubleList();

    @Override
    public Set<String> needs() { return Set.of("server", "threads"); }

    @Override
    public void onSample(Sample s) {
        int busy = -1, max = -1;
        String pool = null;
        for (ServiceInfo svc : s.snap.services) {
            if (svc.capacity() > 0 && (max < 0 || (double) svc.busy() / svc.capacity() > (double) busy / max)) { busy = svc.busy(); max = svc.capacity(); pool = svc.name; }
        }
        int flying = -1;
        long oldest = -1;
        if (s.threadsKnown) {
            flying = 0;
            for (ThreadSample t : s.threads) {
                if (t.request == null) continue;
                flying++;
                if (t.requestStart >= 0) oldest = Math.max(oldest, s.ts - t.requestStart);
            }
        }
        long started = s.requests == null ? -1 : s.requests.started(), done = s.requests == null ? -1 : s.requests.completed();
        if (s.requests != null && s.requests.active() >= 0) flying = (int) s.requests.active();   // the server's own count also has those not on a thread
        State now = new State(s.ts, s.dt, busy, max, pool, flying, oldest, s.gcKnown && s.dt > 0 ? 100.0 * s.gcMs / s.dt : -1,
                s.processCpuMs >= 0 && s.snap.cpuCount > 0 && s.dt > 0 ? (double) s.processCpuMs / (s.dt * s.snap.cpuCount) : -1,
                started, done, s.threadsKnown ? s.snap.threadCount : -1, s.gcKnown ? s.fullGcs : 0);
        inFlight.add(flying);
        threads.add(now.threads);
        completed.add(done);
        stall(s, now);
        for (String sign : List.of("pool", "gc", "full", "old", "cpu")) if (text(sign, now) != null) shown.merge(sign, 1, Integer::sum);
        seen++;
        beforeLast = last;
        last = now;
    }

    /** A sign in one sample, in words; null when the sample does not show it. */
    private static String text(String sign, State s) {
        return switch (sign) {
            case "pool" -> s.poolMax > 0 && s.poolBusy >= POOL_FULL * s.poolMax ? s.pool + " thread pool full (" + s.poolBusy + " of " + s.poolMax + " busy)" : null;
            case "gc" -> s.gcPct >= GC_HEAVY ? "GC took " + Math.round(s.gcPct) + " % of an interval" : null;
            case "full" -> s.fullGcs > 0 ? Fmt.count(s.fullGcs, "full GC") : null;
            case "old" -> s.oldestMs >= OLD_REQUEST_MS ? "a request had been running for " + Fmt.dur(s.oldestMs) : null;
            case "cpu" -> s.cpuShare >= CPU_FULL ? "CPU at " + Fmt.share(s.cpuShare) + " of all cores" : null;
            default -> null;
        };
    }

    private void stall(Sample s, State now) {
        if (now.completed != 0 || (now.inFlight >= 0 && now.inFlight < HUNG_IN_FLIGHT)) { stall = null; return; }
        if (stall == null) { stall = new Stall(); stall.from = s.ts - s.dt; stall.first = s.index; }
        stall.to = s.ts;
        stall.last = s.index;
        stall.intervals++;
        stall.started += Math.max(0, now.started);
        if (now.started > 0) stall.arrivals++;
        stall.poolFull |= now.poolMax > 0 && now.poolBusy >= POOL_FULL * now.poolMax;
        stall.inFlight = Math.max(stall.inFlight, now.inFlight);
        for (ThreadSample t : s.threads) {
            if (t.request == null) continue;
            stall.endpoints.add(t.endpoint, 1);
            stall.where.add(t.inApp() ? Names.shortMethod(t.deepestMethod().replaceAll("\\(.*", "")) : "outside application code", 1);
        }
        if (longest == null || stall.intervals >= longest.intervals) longest = stall;
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        List<String> signs = new ArrayList<>();
        out.attach(END_STATE, signs);
        if (last == null || beforeLast == null) return;
        State a = beforeLast, b = last;
        double usualDone = Stats.median(stall == null ? completed.toArray() : outside(completed.toArray(), stall)), usualFlying = Stats.median(inFlight.toArray()), usualThreads = Stats.median(threads.toArray());

        // a stall at the end of the run counts before a longer one that passed
        Stall s = stall != null && stall.intervals >= HUNG_INTERVALS && stall.to - stall.from >= HUNG_MS ? stall : longest;
        if (s != null && s.intervals >= HUNG_INTERVALS && s.inFlight >= HUNG_IN_FLIGHT && usualDone >= HUNG_USUAL && s.to - s.from >= HUNG_MS && (s.arrivals >= HUNG_INTERVALS || s.poolFull)
                && s.inFlight > Stats.quantile(outside(inFlight.toArray(), s), HUNG_PILE)) {
            boolean atEnd = s == stall;
            if (atEnd) signs.add("no request completed in the last " + Fmt.dur(s.to - s.from) + " while " + s.inFlight + " were in flight");
            out.add(hung(run, s, atEnd, usualDone));
        }
        for (String sign : List.of("pool", "gc", "full", "old", "cpu")) {
            String atEnd = text(sign, b) != null ? text(sign, b) : text(sign, a);
            int elsewhere = shown.getOrDefault(sign, 0) - (text(sign, a) != null ? 1 : 0) - (text(sign, b) != null ? 1 : 0);
            if (atEnd != null && elsewhere <= RARE * Math.max(0, seen - 2)) signs.add(atEnd);
        }
        if (b.inFlight >= 10 && b.inFlight >= 3 * Math.max(1, usualFlying)) signs.add(b.inFlight + " requests in flight (usually " + Math.round(usualFlying) + ")");
        if (b.threads >= 1.5 * usualThreads && b.threads >= usualThreads + 50) signs.add(b.threads + " threads (usually " + Math.round(usualThreads) + ")");
    }

    /** The samples that are not part of a stall; what is usual must not be measured in it. */
    private static double[] outside(double[] v, Stall s) {
        return java.util.stream.IntStream.range(0, v.length).filter(i -> i < s.first || i > s.last).mapToDouble(i -> v[i]).toArray();
    }

    private static Finding hung(RunInfo run, Stall s, boolean atEnd, double usual) {
        List<Map.Entry<String, long[]>> where = s.where.sortedBy(0);
        long seen = s.where.total(0);
        Finding f = Finding.of(atEnd ? Severity.CRITICAL : Severity.WARNING, HUNG,
                        "No request completed for " + Fmt.dur(s.to - s.from) + " while " + s.inFlight + " were in flight" + (atEnd ? ", up to the last sample" : ""))
                .fact("When", Fmt.time(s.from) + " – " + Fmt.time(s.to) + (atEnd ? " (the last sample)" : ", then requests completed again"))
                .fact("Meanwhile", s.started > 0 ? Fmt.count(s.started, "new request") + " came in" : "the thread pool was full")
                .fact("Usually", Fmt.f("%.0f requests complete per interval", usual))
                .codeLines("The requests were in", where.stream().limit(3).map(e -> e.getKey() + Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / Math.max(1, seen))).toList())
                .codeLines("Endpoints", s.endpoints.sortedBy(0).stream().limit(3).map(e -> e.getKey() + Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / Math.max(1, seen))).toList())
                .detail("The web server's own counter of completed requests stood still while threads were serving requests, so for its users the application did not respond.")
                .action(where.isEmpty() ? "The files have no thread dumps for that time; take one when it happens again (jcmd <pid> Thread.print)."
                        : Fmt.f("%.0f %% of the requests were in %s: find what that code waits for.", 100.0 * where.get(0).getValue()[0] / Math.max(1, seen), where.get(0).getKey()))
                .share((double) (s.to - s.from) / Math.max(1, run.end() - run.firstTs()), "of the run without a completed request")
                .seen(s.from, s.to)
                .evidence(Evidence.series("Completed requests per minute", "int", "reqPerMin"));
        return atEnd ? f.deadline(s.to, "no request completes") : f;
    }
}
