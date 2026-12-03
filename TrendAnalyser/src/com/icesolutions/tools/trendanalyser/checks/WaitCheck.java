package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.LongList;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Where requests wait for something that nobody owns: a connection or object from a pool, another thread's result,
 * the answer of a remote call made through a future, a semaphore, a read-write lock, a sleep. The thread is parked
 * (WAITING or TIMED_WAITING) and its wait has no owner, so the lock check does not see it and the code profile
 * counts it as not working. For a request that is still waited-for time.
 * <p>
 * Only threads that serve a request count: a pool thread parked in application code between two jobs looks the
 * same, but is idle. Waits are grouped by the call that entered the library whose code parks (the pool's
 * {@code getConnection}, the client's {@code execute}, {@code CompletableFuture.get}), so one exhausted pool is one
 * entry however many places in the application use it; those are listed as callers. Whether the threads waited for
 * the same object tells a pool or queue from many separate calls. The cost is the share of all request
 * thread-samples spent there, a sampling estimate that needs a few samples to mean anything.
 */
public final class WaitCheck implements Check {
    static final double COSTLY = 0.25;     // share of request thread-samples waiting at one site: warning
    static final double NOTABLE = 0.05;    // ...worth a line (info)
    static final int PILEUP = 5;           // requests waiting at one site at once...
    static final long PILEUP_MS = 5 * 60_000L;   // ...which has waiters in every sample for this long: warning
    static final int MIN_SAMPLES = 3;      // samples a site must be seen in before it is judged
    static final int MAX_SITES = 500, MAX_FINDINGS = 4, MAX_OBJECTS = 50, MAX_SHARED = 3;

    static final Kind WAIT = Kind.problem("request-wait", "Requests waiting for a resource or another thread");

    private static final class Site {
        final String call;          // the call that entered the library that parks, e.g. PoolingDataSource.getConnection
        final boolean sleep;
        final List<String> stack;
        long sightings, firstTs, lastTs, maxTs, streakFrom, longestMs;
        int samples, maxAtOnce, streak, longestStreak, lastDump = -2;
        final Tally endpoints = new Tally(1), callers = new Tally(1), classes = new Tally(1);
        final java.util.Set<String> objects = new java.util.HashSet<>();   // what was waited for, by identity; at most MAX_OBJECTS
        final LongList sampleIdx = new LongList(), counts = new LongList();

        Site(String call, boolean sleep, List<String> stack) { this.call = call; this.sleep = sleep; this.stack = stack; }

        /** Many waits on few objects: a pool, a queue or a semaphore that all share. */
        boolean shared() { return !objects.isEmpty() && objects.size() <= MAX_SHARED && sightings >= 4L * objects.size(); }

        String subject() { return call; }
    }

    private final Map<String, Site> sites = new LinkedHashMap<>();
    private long requestSamples, dispatchMs = -1;
    private int samples;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (s.requests != null && s.requests.dispatchMs() >= 0) dispatchMs = Math.max(0, dispatchMs) + s.requests.dispatchMs();
        if (!s.threadsKnown) return;
        samples++;
        Map<Site, Integer> now = new HashMap<>();
        for (ThreadSample t : s.threads) {
            if (t.request == null) continue;
            requestSamples++;
            ThreadInfo i = t.info;
            boolean parked = "WAITING".equals(i.state) || "TIMED_WAITING".equals(i.state);
            if (!parked || !t.inApp() || i.lockOwnerId >= 0) continue;   // a wait with an owner is the lock check's
            Site site = site(i);
            if (site == null) continue;
            now.merge(site, 1, Integer::sum);
            site.sightings++;
            site.endpoints.add(t.endpoint, 1);
            site.callers.add(Names.method(i.appFrame), 1);
            site.classes.add(i.lockClass == null ? "?" : i.lockClass, 1);
            if (i.lockId != null && site.objects.size() < MAX_OBJECTS) site.objects.add(i.lockId);
        }
        now.forEach((site, n) -> {
            if (site.samples++ == 0) site.firstTs = s.ts;
            site.lastTs = s.ts;
            site.streak = site.lastDump == samples - 1 ? site.streak + 1 : 1;
            if (site.streak == 1) site.streakFrom = s.ts;
            site.lastDump = samples;
            site.longestStreak = Math.max(site.longestStreak, site.streak);
            site.longestMs = Math.max(site.longestMs, s.ts - site.streakFrom);
            if (n > site.maxAtOnce) { site.maxAtOnce = n; site.maxTs = s.ts; }
            site.sampleIdx.add(s.index);
            site.counts.add(n);
        });
    }

    private static boolean jdk(String frame) { return frame.startsWith("java.") || frame.startsWith("jdk.") || frame.startsWith("sun."); }

    /** The library a frame belongs to: the first three parts of its package ("org.apache.commons"). */
    private static String library(String frame) {
        int dot = -1;
        for (int n = 0; n < 3; n++) {
            int next = frame.indexOf('.', dot + 1);
            if (next < 0) return frame;
            dot = next;
        }
        return frame.substring(0, dot);
    }

    /** The wait site of a parked request thread: the call that entered the library that parks it. */
    private Site site(ThreadInfo i) {
        List<String> frames = i.frames;
        int k = 0;
        while (k < frames.size() && jdk(frames.get(k))) k++;
        if (k == frames.size()) return null;
        int entry = k;
        if (Names.isApp(frames.get(k))) {
            if (k == 0) return null;
            entry = k - 1;   // the application parks through the JDK itself: the outermost JDK call
        } else {
            String lib = library(frames.get(k));
            while (entry + 1 < frames.size() && !Names.isApp(frames.get(entry + 1)) && library(frames.get(entry + 1)).equals(lib)) entry++;
        }
        String call = Names.method(frames.get(entry));
        Site site = sites.get(call);
        if (site == null) {
            if (sites.size() >= MAX_SITES) return null;
            boolean sleep = frames.stream().limit(k).anyMatch(f -> f.startsWith("java.lang.Thread.sleep"));
            List<String> stack = new ArrayList<>();
            for (int f = Math.max(0, Math.min(k, entry) - 1); f < frames.size() && stack.size() < 7; f++) {
                stack.add(frames.get(f));
                if (Names.isApp(frames.get(f))) break;
            }
            site = new Site(call, sleep, stack);
            sites.put(call, site);
        }
        return site;
    }

    private double share(Site site) { return requestSamples > 0 ? (double) site.sightings / requestSamples : 0; }

    private Severity severity(Site site) {
        if (site.samples < MIN_SAMPLES) return null;
        double share = share(site);
        if (share >= COSTLY || (site.maxAtOnce >= PILEUP && site.longestStreak >= MIN_SAMPLES && site.longestMs >= PILEUP_MS)) return Severity.WARNING;
        return share >= NOTABLE ? Severity.INFO : null;
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (sites.isEmpty()) return;
        List<Site> byCost = sites.values().stream().sorted((a, b) -> Long.compare(b.sightings, a.sightings)).toList();
        Table t = Table.of("Where requests wait",
                        "Request threads parked without an owner to wait for: a pool, another thread's result, a remote call, a sleep. Waiting in = the call that entered "
                        + "the library (or the JDK) that parks them. Objects = how many different objects they waited for: few means a shared pool or queue. "
                        + "Share = of the time requests spend on a thread (est. from the sightings); time = that share of the server's own total, when the file has it.")
                .col("Waiting in", "code").col("Called from (mostly)", "code").col("Objects", "text").col("Sightings", "int").col("Share", "pct")
                .col("Most at once", "int").col("Samples", "int").col("Time (est.)", "dur").col("Mostly for", "code")
                .mergeByKey(1, "Sightings", Agg.SUM, "Most at once", Agg.MAX, "Samples", Agg.SUM, "Time (est.)", Agg.SUM);
        for (Site site : byCost)
            t.row(site.call, top(site.callers), site.sleep ? "a sleep" : objects(site), site.sightings, 100 * share(site), site.maxAtOnce, site.samples,
                    dispatchMs < 0 ? null : (Object) Math.round(share(site) * dispatchMs), top(site.endpoints)).mark(severity(site));
        out.table(t);

        int reported = 0;
        for (Site site : byCost) {
            Severity sev = severity(site);
            if (sev == null || reported++ >= MAX_FINDINGS) continue;
            double share = share(site);
            String where = shortName(site.call), caller = Names.shortMethod(site.callers.sortedBy(0).get(0).getKey());
            out.add(Finding.of(sev, WAIT, "Requests wait in " + where + ": " + Fmt.pct1(100 * share) + " of the time requests spend on a thread")
                    .code("Waiting in", site.call)
                    .codeLines("Called from", lines(site.callers, site.sightings))
                    .code("Waits on", site.sleep ? "a sleep" : top(site.classes))
                    .fact("Objects", site.sleep ? null : objects(site))
                    .fact("Cost", Fmt.pct1(100 * share) + " of the time requests spend on a thread (est. from samples)" + (dispatchMs < 0 ? "" : ", about " + Fmt.dur(Math.round(share * dispatchMs)) + " in the run"))
                    .fact("How often", Fmt.f("in %d of %d samples; longest %d in a row", site.samples, samples, site.longestStreak))
                    .fact("Most at once", site.maxAtOnce + " request" + (site.maxAtOnce == 1 ? "" : "s") + ", at " + Fmt.time(site.maxTs))
                    .codeLines("Requests", lines(site.endpoints, site.sightings))
                    .codeLines("Stack", site.stack)
                    .detail("These requests are parked, waiting for something no thread owns. The lock check does not show it, and the code profile counts these threads as not working.")
                    .action(site.sleep ? "Find why " + caller + " sleeps while it serves a request; waiting for an event or a notification does not hold the thread."
                            : site.shared() ? "They all wait for the same " + (site.objects.size() == 1 ? "object" : site.objects.size() + " objects") + ", so " + where
                              + " is a pool, queue or semaphore that runs out: check its size, and what holds what it hands out longest (called mostly from " + caller + ")."
                            : "Each waits for its own object, so " + where + " waits for other work or a remote call to finish: make that faster or give it a timeout (called mostly from " + caller + ").")
                    .impact(site.maxAtOnce >= PILEUP ? "up to " + site.maxAtOnce + " requests were held up there at once" : null)
                    .share(share, "of the time requests spend on a thread")
                    .rate(100 * share, "pct")
                    .seen(site.firstTs, site.lastTs)
                    .evidence(Evidence.counts("Requests waiting in " + shortName(site.call), run.times(), site.sampleIdx, site.counts))
                    .about(site.subject()));
        }
    }

    private static String objects(Site site) {
        if (site.objects.isEmpty()) return "not in the file";
        return site.shared() ? (site.objects.size() == 1 ? "one, shared by all" : site.objects.size() + ", shared")
                : (site.objects.size() >= MAX_OBJECTS ? MAX_OBJECTS + " or more" : String.valueOf(site.objects.size())) + " different ones";
    }

    private static List<String> lines(Tally t, long total) {
        return t.sortedBy(0).stream().limit(3).map(e -> e.getKey() + Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / Math.max(1, total))).toList();
    }

    /** "org.apache.commons.pool2.impl.GenericObjectPool.borrowObject" -> "GenericObjectPool.borrowObject". */
    private static String shortName(String method) { return Names.shortMethod(method); }

    private static String top(Tally t) {
        List<Map.Entry<String, long[]>> s = t.sortedBy(0);
        return s.isEmpty() ? "" : s.get(0).getKey() + (s.size() > 1 ? " (+" + (s.size() - 1) + " more)" : "");
    }

}
