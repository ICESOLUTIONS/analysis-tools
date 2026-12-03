package com.icesolutions.tools.trendanalyser.checks;

import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.Requests;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Completed requests from the web server's own statistics (Jetty's StatisticsHandler, &lt;statistics&gt;). Unlike
 * the thread names, these count every request, not only those in flight at a sample. Per interval: requests per
 * minute, mean time per request and server errors (5xx). Files without statistics are left alone.
 */
public final class RequestStatsCheck implements Check {
    static final double ERROR_SHARE = 0.01;   // 5xx above 1 % of the run's requests (critical from 5 %)...
    static final double BURST_SHARE = 0.05;   // ...or above 5 % of one interval's requests, so a burst is not diluted by a long run...
    static final int MIN_ERRORS = 10;         // ...and at least this many
    static final double SLOWER_FACTOR = 1.5;  // mean time in the last fifth vs the first fifth after warm-up...
    static final double SLOWER_MS = 50;       // ...and at least this much slower
    static final int MIN_REQUESTS = 10;       // requests in an interval for its mean time to count

    static final Kind ERRORS = Kind.problem("server-errors", "Server errors (5xx)");
    static final Kind SLOWER = Kind.problem("requests-slower", "Requests getting slower");
    static final ChartDef RATE_CHART = new ChartDef("req-rate", ChartDef.THREADS, "Completed requests per minute", "int", 140);
    static final ChartDef TIME_CHART = new ChartDef("req-time", ChartDef.THREADS, "Mean time per request", "ms", 145);
    public static final Metric RATE = Metric.of("reqRate", "Requests per hour", "int", 71).column("Requests/h").byLoad();
    public static final Metric MEAN = Metric.of("reqMean", "Mean time per request", "ms", 72).notable(20).column("Mean request");
    public static final Metric ERROR_SHARE_METRIC = Metric.of("err5xx", "Server errors (share of requests with 5xx)", "pct", 73).notable(0.5).column("5xx");

    private final DoubleList perMinute = new DoubleList(), errorsPerMinute = new DoubleList(), mean = new DoubleList();
    private long requests, timeMs, errors, clientErrors, thrown, wallMs, worstErrorsTs, firstErrorsTs, lastErrorsTs;
    private long worstErrors, worstRequests;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("server"); }

    @Override
    public void onSample(Sample s) {
        Requests r = s.requests;
        if (r == null) {   // first sample, no statistics, or they were reset
            perMinute.add(Double.NaN); errorsPerMinute.add(Double.NaN); mean.add(Double.NaN);
            return;
        }
        long n = r.completed(), t = r.timeMs(), e = r.errors5xx(), c = r.errors4xx();
        perMinute.add(60_000.0 * n / s.dt);
        errorsPerMinute.add(60_000.0 * e / s.dt);
        mean.add(n >= MIN_REQUESTS ? (double) t / n : Double.NaN);
        requests += n;
        timeMs += t;
        errors += e;
        clientErrors += c;
        thrown += r.thrown();
        wallMs += s.dt;
        if (e > 0) { if (firstErrorsTs == 0) firstErrorsTs = s.ts; lastErrorsTs = s.ts; }
        if (e > worstErrors) { worstErrors = e; worstErrorsTs = s.ts; worstRequests = n; }
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (wallMs == 0) return;
        out.series(RATE_CHART, "reqPerMin", "Requests", 1, perMinute.toArray());
        out.series(RATE_CHART, "errPerMin", "Server errors (5xx)", 2, errorsPerMinute.toArray());
        out.series(TIME_CHART, "reqMean", "Mean time per request", 1, mean.toArray());
        double perHour = 3_600_000.0 * requests / wallMs;
        Double meanMs = requests > 0 ? (double) timeMs / requests : null;
        double errorShare = requests > 0 ? 100.0 * errors / requests : 0;
        out.tile("Requests", requests, "int", Fmt.f("%,.0f per hour", perHour));
        out.tile("Mean request time", meanMs, "ms", null);
        out.tile("Server errors (5xx)", errors, "int", requests > 0 ? Fmt.pct1(errorShare) + " of requests; 4xx: " + clientErrors : null);
        out.metric(RATE, perHour);
        out.metric(MEAN, meanMs);
        out.metric(ERROR_SHARE_METRIC, requests > 0 ? errorShare : null);

        boolean overall = errors >= MIN_ERRORS && errors > ERROR_SHARE * requests;
        boolean burst = worstErrors >= MIN_ERRORS && worstErrors >= BURST_SHARE * Math.max(1, worstRequests);
        if (overall || burst)
            out.add(Finding.of(errors > 5 * ERROR_SHARE * requests ? Severity.CRITICAL : Severity.WARNING, ERRORS,
                            overall ? "Server errors: " + Fmt.count(errors, "response") + " with status 5xx (" + Fmt.pct1(errorShare) + ")"
                                    : Fmt.f("Burst of server errors: %d with status 5xx in one interval (%.1f %%)", worstErrors, 100.0 * worstErrors / Math.max(1, worstRequests)))
                    .fact("5xx", Fmt.f("%,d of %,d requests in the run (%.1f %%)", errors, requests, errorShare))
                    .fact("Worst interval", Fmt.f("%,d of %,d requests (%.1f %%), ending %s", worstErrors, worstRequests,
                            100.0 * worstErrors / Math.max(1, worstRequests), Fmt.time(worstErrorsTs)))
                    .fact("Exceptions thrown", thrown > 0 ? String.valueOf(thrown) : null)
                    .detail("Requests failed on the server side. The application log for those times says why; look for exceptions, timeouts and a full pool.")
                    .action("Read the application log around " + Fmt.time(worstErrorsTs) + " for the exceptions behind the 5xx responses.")
                    .share(errorShare / 100, "of the requests failed")
                    .rate(errorShare, "pct")
                    .seen(firstErrorsTs, lastErrorsTs)
                    .evidence(Evidence.series("Server errors per minute", "int", "errPerMin").sparkPeak()));

        if (!run.longEnoughForTrends()) return;
        List<double[]> pts = Stats.after(run.times(), mean.toArray(), run.trendsFrom());
        if (pts.size() < 10) return;
        int k = Math.max(1, pts.size() / 5);
        double early = 0, late = 0;
        for (int i = 0; i < k; i++) { early += pts.get(i)[1]; late += pts.get(pts.size() - 1 - i)[1]; }
        early /= k;
        late /= k;
        Stats.Fit fit = Stats.fit(pts, run.firstTs());
        if (fit.slope() > 0 && fit.r2() >= 0.4 && Stats.rises(pts) && late >= SLOWER_FACTOR * early && late - early >= SLOWER_MS)
            out.add(Finding.warning(SLOWER, Fmt.f("Requests getting slower: %.0f ms → %.0f ms on average", early, late))
                    .fact("Mean time per request", Fmt.f("%.0f ms in the first fifth → %.0f ms in the last (R² %.2f)", early, late, fit.r2()))
                    .detail("All requests together take longer as the run goes on: data that grows, a cache that fills, or a resource that runs short. "
                            + "The application code section shows which methods take a growing share.")
                    .action("Compare early and late in the run in the method table (the trend column) to see what takes longer.")
                    .impact(Fmt.f("requests take %.1f times as long at the end of the run as at its start", late / Math.max(1, early)))
                    .share(late > 0 ? 1 - early / late : Double.NaN, "of the request time by the end of the run")
                    .rate(late, "ms")
                    .evidence(Evidence.series("Mean time per request", "ms", "reqMean")));
    }
}
