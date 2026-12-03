package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.Requests;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ServiceInfo;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Requests, read from the thread names ("Jetty.thread-143: GET /api/x  user"): requests in flight, which
 * endpoints occupy threads, and requests that run for a long time.
 * <p>
 * Newer thread names end in the request's number and start time ("…(49:1794571997538)"). Then a request is
 * known exactly: the same id in two samples is the same request, and its age (sample time minus start) is known
 * from a single sample. Older names have neither: the same request text on the same thread in consecutive samples
 * is taken as one request only when the thread never paused in between ({@link ThreadSample#uninterrupted()}),
 * because the same call made again looks the same, and the duration counts from the first sample it was seen in.
 */
public final class RequestCheck implements Check {
    static final long LONG_MS = 5 * 60_000L;   // with start times: running at least this long is reported
    static final long TABLE_MS = LONG_MS;      // with start times: requests at least this old are listed
    static final int STUCK_SAMPLES = 3;        // without start times: the same request in this many samples in a row

    /** Attachment: how many ms per completed request one sighting of a request on a thread stands for: the time the server counted, divided by the sightings. */
    static final String MS_PER_SIGHTING = "msPerSighting";

    static final Kind STUCK = Kind.problem("stuck-request", "Long-running requests");
    public static final Metric PEAK = Metric.of("peakReq", "Peak requests in flight", "int", 70).chartWith(Charts.RUN_REQUESTS, "Requests in flight").byLoad();
    public static final Metric LONGEST = Metric.of("longestReq", "Longest request", "dur", 74).column("Longest request").growsWithUptime();
    static final ChartDef AGE_CHART = new ChartDef("req-age", ChartDef.THREADS, "Oldest request in flight", "dur", 125);

    /** A request followed across samples on one thread. */
    private static final class Request {
        final String text, id;
        final long start, first;
        long last, pauses, blocked, cpuMs;   // between its samples: pauses (blocked + waited), blocked alone, the thread's CPU
        long blockedMs, waitedMs;            // ...and the time it spent BLOCKED and WAITING
        boolean timesKnown = true;
        int samples = 1;
        boolean pausesKnown = true;
        String frame;
        boolean stillRunning;

        Request(ThreadSample t, long ts, String frame) {
            this.text = t.request;
            this.id = t.requestId;
            this.start = t.requestStart;
            this.first = ts;
            this.last = ts;
            this.frame = frame;
        }

        /** Same request: by id when the names have one, otherwise by text. */
        boolean same(ThreadSample t) { return id != null && t.requestId != null ? id.equals(t.requestId) : text.equals(t.request); }

        /** From its start time when known (it was still running at the last sample), otherwise from the first sample it was seen in. */
        long duration() { return start >= 0 ? last - start : last - first; }

        /** Certainly one request: it has an id, or the thread never blocked or waited between the samples. */
        boolean oneRequest() { return id != null || (pausesKnown && pauses == 0); }

        /** Possibly the same call made again: no id, and the thread paused between the samples. */
        boolean maybeRepeated() { return id == null && pausesKnown && pauses > 0; }

        boolean isLong() { return start >= 0 ? duration() >= LONG_MS : samples >= STUCK_SAMPLES; }

        /** Whether the samples are certainly one request, and why: for the table and the findings. */
        String oneRequestText() {
            if (id != null) return "yes: same request id";
            if (!pausesKnown) return "not known: no pause counts";
            return pauses == 0 ? "yes: never paused" : "not certain: paused " + Fmt.f("%,d", pauses) + " times";
        }

        /**
         * Where the time between its samples went, largest first: "80 % neither (I/O or no free core) · 12 % CPU · 5 %
         * waiting · 3 % blocked". CPU, blocked and waiting time are measured per thread; what is left is time the
         * thread was runnable without using CPU, which is I/O (network, database, disk) or waiting for a core. Null
         * when it was seen only once.
         */
        String timeWentTo() {
            long wall = last - first;
            if (samples < 2 || wall <= 0) return null;
            double cpu = Math.min(100, 100.0 * cpuMs / wall);
            if (!timesKnown) return Fmt.f("%.0f %% CPU; the rest is not known (no blocked and waiting times in the file)", cpu);
            double b = 100.0 * blockedMs / wall, w = 100.0 * waitedMs / wall, other = Math.max(0, 100 - cpu - b - w);
            Object[][] parts = {{"CPU", cpu}, {"blocked on locks", b}, {"waiting (other threads, a pool, a sleep)", w}, {"neither: I/O or no free core", other}};
            java.util.Arrays.sort(parts, (x, y) -> Double.compare((double) y[1], (double) x[1]));
            StringBuilder sb = new StringBuilder();
            for (Object[] part : parts) {
                if ((double) part[1] < 0.5) continue;
                if (sb.length() > 0) sb.append(" · ");
                sb.append(Fmt.f("%.0f %% ", (double) part[1])).append(part[0]);
            }
            return sb.toString();
        }

        /** "1,234 blocked + 5,678 waited (90 a second)", or null when unknown. */
        String pausesText() {
            if (!pausesKnown || samples < 2) return null;
            double seconds = Math.max(1, last - first) / 1000.0;
            return Fmt.f("%,d blocked + %,d waited between the samples (%,.0f a second)", blocked, pauses - blocked, pauses / seconds);
        }
    }

    private final DoubleList inFlight = new DoubleList(), oldest = new DoubleList();
    private static final int SEEN = 0, CPU = 1, OLDEST = 2, RUNNING = 3, IO = 4, BLOCKED = 5, WAITING = 6;
    private final Tally endpoints = new Tally(7);            // sightings, CPU, oldest age seen, and the sightings by what the thread did
    private long dispatchMs = -1, dispatchWallMs, completed, timeMs, dumps, flying;
    private double serverPeak = Double.NaN, serverLongest = Double.NaN;   // the web server's own highest numbers, which do not depend on sampling
    private final Map<Long, Request> open = new HashMap<>(); // per thread id
    private final List<Request> longRunning = new ArrayList<>();
    private boolean hasStart;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        ServiceInfo stats = Requests.stats(s.snap);
        if (stats != null) {
            if (stats.maxActive > 0) serverPeak = stats.maxActive;
            if (stats.maxTimeMs > 0) serverLongest = stats.maxTimeMs;
        }
        if (s.requests != null) { completed += s.requests.completed(); timeMs += s.requests.timeMs(); }
        if (s.requests != null && s.requests.dispatchMs() >= 0) { dispatchMs = Math.max(0, dispatchMs) + s.requests.dispatchMs(); dispatchWallMs += s.dt; }
        if (!s.threadsKnown) { inFlight.add(Double.NaN); oldest.add(Double.NaN); return; }   // no thread dump: unknown; followed requests carry on
        int n = 0;
        long maxAge = -1;
        Set<Long> seen = new HashSet<>();
        for (ThreadSample t : s.threads) {
            if (t.request == null) continue;
            n++;
            long age = t.requestStart >= 0 ? Math.max(0, s.ts - t.requestStart) : -1;
            if (age >= 0) { hasStart = true; maxAge = Math.max(maxAge, age); }
            int did = t.info.isBlocked() || t.info.lockOwnerId >= 0 ? BLOCKED : !t.info.isRunnable() ? WAITING : t.info.inNative() ? IO : RUNNING;
            endpoints.add(t.endpoint, 1, t.creditCpuMs, 0, did == RUNNING ? 1 : 0, did == IO ? 1 : 0, did == BLOCKED ? 1 : 0, did == WAITING ? 1 : 0);
            long[] ep = endpoints.get(t.endpoint);
            if (ep != null && age > ep[OLDEST]) ep[OLDEST] = age;
            seen.add(t.info.id);
            String frame = t.info.appFrame != null ? t.info.appFrame : t.info.topFrame;
            Request r = open.get(t.info.id);
            if (r != null && r.same(t)) {
                r.last = s.ts;
                r.samples++;
                r.frame = frame;
                if (t.pausesKnown()) { r.pauses += t.pauses; r.blocked += t.blockedTimes; } else r.pausesKnown = false;
                if (t.blockedMs >= 0 && t.waitedMs >= 0) { r.blockedMs += t.blockedMs; r.waitedMs += t.waitedMs; } else r.timesKnown = false;
                r.cpuMs += t.cpuMs;
            } else {
                if (r != null) close(r, false);
                open.put(t.info.id, new Request(t, s.ts, frame));
            }
        }
        for (Iterator<Map.Entry<Long, Request>> it = open.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Request> e = it.next();
            if (!seen.contains(e.getKey())) { close(e.getValue(), false); it.remove(); }
        }
        inFlight.add(n);
        dumps++;
        flying += n;
        // the oldest request running now; 0 when none is running (only charted when the names have start times)
        oldest.add(maxAge >= 0 ? maxAge : n == 0 ? 0 : Double.NaN);
    }

    private void close(Request r, boolean stillRunning) {
        boolean worthListing = r.samples >= 2 || (r.start >= 0 && r.duration() >= TABLE_MS);
        if (!worthListing || longRunning.size() >= Tally.MAX_KEYS) return;
        r.stillRunning = stillRunning;
        longRunning.add(r);
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        open.values().forEach(r -> close(r, true));
        open.clear();
        double[] flight = inFlight.toArray();
        out.threadSeries(Charts.APP_STATES, "activeReq", "Requests in flight", 7, flight);
        out.metric(PEAK, Math.max(Stats.max(flight), Double.isNaN(serverPeak) ? Stats.max(flight) : serverPeak));
        if (hasStart) {
            out.threadSeries(AGE_CHART, "oldestReq", "Oldest request in flight", 1, oldest.toArray());
        }
        double seen = hasStart ? Stats.max(oldest.toArray()) : Double.NaN;
        out.metric(LONGEST, Double.isNaN(seen) ? serverLongest : Double.isNaN(serverLongest) ? seen : Math.max(seen, serverLongest));
        out.pageData("requestIds", hasStart);
        if (completed > 0 && flying > 0) out.attach(MS_PER_SIGHTING, (double) (dispatchMs >= 0 ? dispatchMs : timeMs) / completed / flying);

        longRunning.sort((a, b) -> Long.compare(b.duration(), a.duration()));
        Table t = Table.of("Long-running requests", "The same request on the same thread in two or more samples in a row"
                        + (hasStart ? ", or a request at least " + Fmt.dur(TABLE_MS) + " old by its start time" : "") + ". "
                        + "Since = the request's start when the thread name has it, otherwise the first sample that saw it; For = from then to the last sample that saw it. "
                        + "One request? = certain with a request id in the thread name, or when the thread never paused between the samples; otherwise the same text "
                        + "may be the same call made again. Blocked = times the thread blocked on a monitor (contended synchronized code), Waited = waits, parks and sleeps, "
                        + "CPU = the thread's CPU, all between the samples. Time went to = the split of the time between the samples into CPU, blocked, "
                        + "waiting and neither (runnable without using CPU: I/O, or no free core).")
                .col("Request", "code").col("Since", "time").col("For", "dur").col("One request?", "text").col("Samples", "int")
                .col("Blocked", "int").col("Waited", "int").col("CPU", "ms").col("Time went to", "text").col("Last frame", "code").col("Still running", "text")
                .mergeAsEvents("For");
        for (Request r : longRunning)
            t.row(r.text, r.start >= 0 ? r.start : r.first, r.duration(), r.oneRequestText(), r.samples,
                    r.pausesKnown && r.samples > 1 ? r.blocked : null, r.pausesKnown && r.samples > 1 ? r.pauses - r.blocked : null, r.samples > 1 ? r.cpuMs : null, r.timeWentTo() == null ? "" : r.timeWentTo(),
                    r.frame == null ? "" : r.frame, r.stillRunning ? "yes" : "")
                    .mark(!r.isLong() ? null : r.maybeRepeated() ? Severity.INFO : Severity.WARNING);
        out.table(t);
        // one finding per endpoint, so many long exports are one line: the longest request leads
        Map<String, List<Request>> byEndpoint = new LinkedHashMap<>();
        for (Request r : longRunning)
            if (r.isLong()) byEndpoint.computeIfAbsent(Names.endpoint(r.text) + (r.maybeRepeated() ? " ~" : ""), k -> new ArrayList<>()).add(r);
        long total = endpoints.total(0);
        byEndpoint.values().stream().limit(5).forEach(list -> out.add(finding(list, total)));

        Table eps = Table.of("Endpoints occupying threads", "Requests on a thread when a sample was taken. An endpoint that shows up often is either slow or called a lot. "
                        + (dispatchMs < 0 ? "" : "Time on a thread = the server's own total of the time requests spent on a thread, divided by the sightings (est.). " + representative())
                        + "Running, in I/O (native code: network, database, disk), blocked (on locks) and waiting (a pool, another thread, a sleep) are how many of the sightings. "
                        + "CPU is estimated: the CPU the pool's threads used since the previous sample, credited to the requests that were running at the sample "
                        + "(a request that ran the whole interval gets exactly its own thread's CPU)."
                        + (hasStart ? " Oldest = the longest a request of the endpoint had been running at a sample." : ""))
                .col("Endpoint", "code").col("Sightings", "int").col("Share", "pct").col("Time on a thread (est.)", "dur").col("Running", "int").col("In I/O", "int")
                .col("Blocked", "int").col("Waiting", "int").col("CPU (est.)", "ms").col("Oldest", "dur")
                .mergeByKey(1, "Sightings", Agg.SUM, "Time on a thread (est.)", Agg.SUM, "Running", Agg.SUM, "In I/O", Agg.SUM, "Blocked", Agg.SUM, "Waiting", Agg.SUM,
                        "CPU (est.)", Agg.SUM, "Oldest", Agg.MAX);
        for (Map.Entry<String, long[]> e : endpoints.sortedBy(0)) {
            long[] v = e.getValue();
            double share = total > 0 ? (double) v[SEEN] / total : 0;
            eps.row(e.getKey(), v[SEEN], 100.0 * share, dispatchMs < 0 ? null : (Object) Math.round(share * dispatchMs), v[RUNNING], v[IO], v[BLOCKED], v[WAITING], v[CPU], hasStart ? v[OLDEST] : null);
        }
        out.table(eps);
    }

    /** Whether the samples see what the server counts: requests on a thread per sample, against the server's time on a thread per second. Empty with few sightings. */
    private String representative() {
        double counted = dispatchWallMs > 0 ? (double) dispatchMs / dispatchWallMs : 0, sampled = dumps > 0 ? (double) flying / dumps : 0;
        if (flying < 30 || counted <= 0) return "";
        boolean agree = sampled <= 1.5 * counted && counted <= 1.5 * sampled;
        return Fmt.f("The samples see %.2f requests on a thread on average and the server counts %.2f", sampled, counted)
                + (agree ? ", so the samples are representative. " : ", so the estimates are rough (the server counts a request's time when it ends, and samples can miss or favour some). ");
    }

    /**
     * When the requests started (or were first seen), so a schedule stands out: "2026-08-10 09:16 (×3), 09:21, 10:16 (×2)";
     * the date only when it changes. At most 10 distinct times.
     */
    private static String whenList(List<Request> list) {
        java.util.TreeMap<Long, Integer> at = new java.util.TreeMap<>();
        for (Request r : list) at.merge(((r.start >= 0 ? r.start : r.first) / 60_000) * 60_000, 1, Integer::sum);
        StringBuilder sb = new StringBuilder();
        String day = null;
        int k = 0;
        for (Map.Entry<Long, Integer> e : at.entrySet()) {
            if (k++ == 10) { sb.append(", …"); break; }
            String full = Fmt.time(e.getKey()), d = full.substring(0, Math.min(10, full.length()));
            if (sb.length() > 0) sb.append(", ");
            sb.append(d.equals(day) ? full.substring(Math.min(11, full.length())) : full);
            day = d;
            if (e.getValue() > 1) sb.append(" (×").append(e.getValue()).append(')');
        }
        return sb.toString();
    }

    /**
     * "every hour, between :16 and :21" when the requests start (or are first seen) in the same few minutes of the
     * hour over 3 hours or more, which points at something scheduled; null otherwise.
     */
    private static String hourlyPattern(List<Request> list) {
        Set<Long> hours = new HashSet<>();
        int[] minutes = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            long t = list.get(i).start >= 0 ? list.get(i).start : list.get(i).first;
            hours.add(t / 3_600_000);
            minutes[i] = java.time.Instant.ofEpochMilli(t).atZone(com.icesolutions.tools.trendanalyser.Settings.get().zone()).getMinute();
        }
        if (hours.size() < 3) return null;
        // the 10-minute window of the hour that holds the most starts (wrapping around :59 → :00)
        int bestFrom = 0, bestCount = -1;
        for (int from = 0; from < 60; from++) {
            int c = 0;
            for (int m : minutes) if (((m - from) % 60 + 60) % 60 < 10) c++;
            if (c > bestCount) { bestCount = c; bestFrom = from; }
        }
        if (bestCount < 0.8 * minutes.length) return null;
        int lo = 60, hi = -1;
        for (int m : minutes) { int d = ((m - bestFrom) % 60 + 60) % 60; if (d < 10) { lo = Math.min(lo, d); hi = Math.max(hi, d); } }
        int a = (bestFrom + lo) % 60, b = (bestFrom + hi) % 60;
        return "every hour, " + (a == b ? Fmt.f("at :%02d", a) : Fmt.f("between :%02d and :%02d", a, b)) + " (" + hours.size() + " hours): probably something scheduled";
    }

    /** The longest request of an endpoint (first in the list), and how many more there were. */
    private static Finding finding(List<Request> list, long total) {
        Request r = list.get(0);
        int n = list.size();
        String many = n > 1 ? Names.endpoint(r.text) + ": " + n + " long-running requests, the longest " : null;
        Finding f;
        if (r.id != null)
            f = Finding.warning(STUCK, n > 1 ? many + "at least " + Fmt.dur(r.duration()) : "Request running for at least " + Fmt.dur(r.duration()))
                    .detail("The thread name gives the request's start, so this is exact: it started " + Fmt.time(r.start) + " and was still running "
                            + (r.stillRunning ? "at the end of the run." : "at " + Fmt.time(r.last) + ", the last sample that saw it."));
        else if (r.maybeRepeated())
            f = Finding.info(STUCK, (n > 1 ? Names.endpoint(r.text) + ": " + n + " requests" : "Same request") + " on one thread for "
                    + (n > 1 ? "up to " : "") + Fmt.dur(r.duration()) + ", maybe repeated calls")
                    .detail("The thread blocked or waited between the samples, so this is either the same call made again and again on that thread, or one request "
                            + "that keeps pausing. Mostly blocked means contended synchronized code; mostly waited means waiting for other threads, a pool, I/O or a "
                            + "sleep. A request id at the end of the thread name settles which.");
        else
            f = Finding.warning(STUCK, n > 1 ? many + (r.oneRequest() ? "at least " : "seen for ") + Fmt.dur(r.duration())
                    : (r.oneRequest() ? "Request running for at least " : "Same request on one thread for ") + Fmt.dur(r.duration()))
                    .detail(r.oneRequest() ? "One request: the thread never blocked or waited between the samples, so it did not finish and start again."
                            : "The log has no blocked/waiting counts, so it is not certain that this is one request rather than the same call made again.");
        if (n > 1) {
            f.fact("Requests", n + (r.start >= 0 ? " ran for " + Fmt.dur(LONG_MS) + " or longer" : " seen in " + STUCK_SAMPLES + "+ samples in a row")
                    + "; the longest below");
            f.fact(r.start >= 0 ? "Started at" : "First seen at", whenList(list));
            f.fact("Pattern", hourlyPattern(list));
        }
        return f.code("Request", r.text)
                .fact("Started", r.start >= 0 ? Fmt.time(r.start) : null)
                .fact(r.start >= 0 ? "Seen running" : "First seen", r.start >= 0 ? Fmt.time(r.first) + " – " + Fmt.time(r.last) + " (" + Fmt.count(r.samples, "sample") + ")" : Fmt.time(r.first))
                .fact("Samples in a row", r.start >= 0 ? null : r.samples)
                .fact("One request?", r.oneRequestText())
                .fact("Pauses", r.id != null || r.pauses == 0 ? null : r.pausesText())
                .fact("CPU of the thread", r.samples < 2 ? null : Fmt.ms(r.cpuMs) + Fmt.f(" between the samples (%.0f %% of a core)", 100.0 * r.cpuMs / Math.max(1, r.last - r.first)))
                .fact("Where the time went", r.timeWentTo())
                .code("Last frame", r.frame == null ? "?" : r.frame)
                .fact("Still running at the end", r.stillRunning ? "yes" : "no")
                .action(r.maybeRepeated() ? null : "See where its time went and its last frame. Work that takes this long does not belong in a web request: "
                        + "make it a background job, or find why " + Names.endpoint(r.text) + " is slow.")
                .share(total > 0 ? (double) list.stream().mapToInt(x -> x.samples).sum() / total : Double.NaN, "of the time requests spend on a thread")
                .seen(list.stream().mapToLong(x -> x.start >= 0 ? x.start : x.first).min().orElse(r.first), list.stream().mapToLong(x -> x.last).max().orElse(r.last))
                .about(Names.endpoint(r.text));
    }
}
