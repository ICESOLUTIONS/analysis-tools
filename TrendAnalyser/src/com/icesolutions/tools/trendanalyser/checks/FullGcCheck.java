package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.PoolInfo;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Full (stop-the-world) GCs: how long they paused the application, what they did to the old generation, and what was
 * certainly running: the same request or code at the dumps before and after, on a thread that never paused in between.
 * What merely ran at about the same time is not listed: with random full GCs something always stands out by chance.
 * <p>
 * Newer files have the old generation before and after the last full GC (L4 of the logging TODO): then it is exact for that one. Older files
 * do not have the old generation just before a GC, only what was left after the last GC (&lt;usage&gt;),
 * its size at each sample (&lt;current&gt;) and its highest value since the JVM started (&lt;peak&gt;). So the
 * size before a full GC is known when the peak rose in that interval (the old generation reached it there), and
 * otherwise only known to be at most the peak (or the old generation's limit, when the file has no peak). A full GC is called "freed a lot" or "freed little" only when that range settles it.
 * <p>
 * The full GC that a live class histogram of the trend writer runs is not counted here (see
 * {@link Sample#histogramGcs}).
 */
public final class FullGcCheck implements Check {
    static final int RHYTHM_INTERVALS = 5;    // a rhythm shorter than this many sampling intervals is only the sampling
    static final double FREED_LITTLE = 0.15;  // freeing less than this share of the old generation = live data
    static final double NOT_FULL = 0.5;       // old generation never above this share of its limit: a full heap did not force the GC
    static final int MAX_EVENTS = 1000;       // intervals with a full GC kept for the table (the longest pauses); the count has no limit

    static final Kind FULL_GC = Kind.problem("full-gc", "Full GCs");
    public static final Metric COUNT = Metric.of("fullGcs", "Full GCs", "int", 55);

    /** What a full GC did to the old generation, as far as the file settles it. */
    private enum Freed {
        A_LOT("a lot"), LITTLE("little"), HEAP_NOT_FULL("old gen was not full"), UNKNOWN("not known");

        final String label;

        Freed(String label) { this.label = label; }
    }

    /** An interval between two samples with one or more full GCs. The old generation before them is between beforeMin and beforeMax (NaN: unknown). */
    private static final class Event {
        final long ts, collections, pauseMs;
        final double beforeMin, beforeMax, after;
        String topEndpoint = "", topCpu = "";

        Event(long ts, long collections, long pauseMs, double beforeMin, double beforeMax, double after) {
            this.ts = ts;
            this.collections = collections;
            this.pauseMs = pauseMs;
            this.beforeMin = beforeMin;
            this.beforeMax = beforeMax;
            this.after = after;
        }

        /** The old generation before the GC when the file pins it down, NaN otherwise. */
        double before() { return beforeMin == beforeMax ? beforeMax : Double.NaN; }

        /** The most the old generation can have held before the GC: its peak, and never more than its limit. NaN when neither is known. */
        double max(long limit) {
            if (limit <= 0) return beforeMax;
            return Double.isNaN(beforeMax) ? limit : Math.min(beforeMax, limit);
        }

        Freed freed(long limit) {
            if (Double.isNaN(after)) return Freed.UNKNOWN;
            if (!Double.isNaN(beforeMax) && limit > 0 && beforeMax < NOT_FULL * limit) return Freed.HEAP_NOT_FULL;
            double max = max(limit);
            double most = Double.isNaN(max) || max <= 0 ? Double.NaN : (max - after) / max;
            double least = Double.isNaN(beforeMin) || beforeMin <= 0 ? Double.NaN : (beforeMin - after) / beforeMin;
            if (!Double.isNaN(most) && most < FREED_LITTLE) return Freed.LITTLE;
            if (!Double.isNaN(least) && least >= FREED_LITTLE) return Freed.A_LOT;
            return Freed.UNKNOWN;
        }
    }

    private String oldName;
    private final Tally inProgress = new Tally(3);   // work running through an interval with a full GC: intervals, CPU, bytes allocated
    private final Tally allocAround = new Tally(1);  // bytes allocated in the intervals with a full GC, per endpoint or thread group
    private boolean countersSeen;
    private int gcIntervals;
    private boolean gcSeen;   // any interval with GC numbers (false when <memory> is left out)
    private long[] firstTotals, lastTotals;   // cumulative GC counters at the first and last snapshot that has them
    // the last sample that had a thread dump, and what ran then; full GCs since then wait in "open" for the next dump
    private Sample lastDump;
    private Map<String, Integer> lastDumpEndpoints = Map.of();
    private final List<Event> open = new ArrayList<>();
    private final Tally cpuAround = new Tally(1);
    private long aroundCpuMs, pauseMs, maxPauseMs, collections;
    private long firstFullTs = -1, lastFullTs = -1;   // the intervals with the first and the last full GC
    private final List<Event> events = new ArrayList<>();
    // class histograms of the trend writer, and the full GCs the live ones ran
    private long histograms, liveHistograms, histogramGcs, histogramGcMs;

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("memory"); }

    @Override
    public void onSample(Sample s) {
        if (oldName == null) oldName = s.snap.oldGenName();
        if (s.gcKnown) gcSeen = true;
        long[] totals = s.snap.gcTotals();
        if (totals != null) { if (firstTotals == null) firstTotals = totals; lastTotals = totals; }
        if (s.snap.histogram) { histograms++; if (s.snap.histogramLive) liveHistograms++; }
        histogramGcs += s.histogramGcs;
        histogramGcMs += s.histogramGcMs;

        if (s.fullGcs > 0 && s.prev != null) {
            collections += s.fullGcs;
            if (firstFullTs < 0) firstFullTs = s.ts;
            lastFullTs = s.ts;
            pauseMs += s.fullGcMs;
            maxPauseMs = Math.max(maxPauseMs, s.fullGcMs);
            open.add(event(s));
        }
        if (!s.threadsKnown) return;   // what ran around a full GC is worked out at the next thread dump

        Map<String, Integer> endpoints = endpoints(s);
        if (!open.isEmpty()) {
            gcIntervals++;
            if (lastDump != null) addInProgress(lastDump, s);
            Map<String, Long> cpu = cpuByCode(s);
            cpu.forEach((k, v) -> cpuAround.add(k, v));
            aroundCpuMs += s.cpuMs;
            AllocationCheck.byWork(s).forEach((k, v) -> allocAround.add(k, v));
            String endpoint = busiestEndpoint(lastDumpEndpoints, endpoints), busiest = busiest(cpu);
            for (Event e : open) { e.topEndpoint = endpoint; e.topCpu = busiest; addEvent(e); }
            open.clear();
        }
        lastDump = s;
        lastDumpEndpoints = endpoints;
    }

    /** The full GCs of the interval ending at this sample, with what the file says about the old generation before and after. */
    private Event event(Sample s) {
        PoolInfo now = oldName == null ? null : s.snap.pools.get(oldName), was = oldName == null ? null : s.prev.pools.get(oldName);
        double after = now == null ? Double.NaN : bytesOrNaN(now.afterGc);
        double max = now == null ? Double.NaN : bytesOrNaN(now.peak);
        double min = Double.NaN;   // a mixed or earlier full GC in the interval may have shrunk it, so the sample before says nothing
        // the peak is the highest value since the JVM started: when it rose in this interval, the old generation was that full here
        if (!Double.isNaN(max) && was != null && was.peak >= 0 && now.peak > was.peak) min = max;
        if (!Double.isNaN(min) && !Double.isNaN(max) && min > max) max = min;
        // the writer's sizes around the last full GC are exact (not for a GC of a class histogram, which may be the last one)
        long[] last = s.histogramGcs > 0 ? null : lastFullGc(s);
        if (last != null) return new Event(s.ts, s.fullGcs, s.fullGcMs, last[0], last[0], last[1]);
        return new Event(s.ts, s.fullGcs, s.fullGcMs, min, max, after);
    }

    /** {old generation before, after} the last full GC of the interval, from the file; null when it does not have them. */
    private static long[] lastFullGc(Sample s) {
        for (java.util.Map.Entry<String, long[]> e : s.snap.gcs.entrySet()) {
            long[] was = s.prev.gcs.get(e.getKey()), sizes = s.snap.lastGcOld.get(e.getKey());
            if (com.icesolutions.tools.trendanalyser.model.Snapshot.isFullGc(e.getKey()) && was != null && e.getValue()[0] > was[0] && sizes != null && sizes[0] >= 0 && sizes[1] >= 0) return sizes;
        }
        return null;
    }

    /**
     * Work that ran through the whole interval, running at its end. Certain when the request started before the
     * interval (its start time is in the thread name), or when the same request (or thread group) and application
     * code are at both ends and the thread never blocked or waited in between.
     */
    private void addInProgress(Sample before, Sample after) {
        Set<String> counted = new HashSet<>();
        for (ThreadSample t : after.threads) {
            if (t.pausesKnown() || t.requestStart >= 0) countersSeen = true;
            if (!t.inApp() || !t.info.isRunnable()) continue;
            ThreadSample b = before.byId.get(t.info.id);
            boolean sameAtBoth = b != null && b.inApp() && t.group.equals(b.group) && Objects.equals(t.request, b.request)
                    && Objects.equals(t.requestId, b.requestId);
            boolean startedBefore = t.requestStart >= 0 && t.requestStart <= before.ts;
            if (!startedBefore && !(sameAtBoth && t.uninterrupted())) continue;
            int c = 0;
            if (sameAtBoth) while (c < t.path.size() && c < b.path.size() && t.path.get(c).equals(b.path.get(c))) c++;
            String method = c > 0 ? t.path.get(c - 1) : startedBefore ? t.deepestMethod() : null;
            if (method == null) continue;
            String key = t.endpointOrGroup() + " in " + Names.shortMethod(Names.method(method));
            long[] v = inProgress.of(key);
            if (v == null) continue;
            if (counted.add(key)) v[0]++;
            v[1] += t.cpuMs;
            v[2] += Math.max(0, t.allocBytes);
        }
    }

    /** Requests in flight per endpoint. */
    private static Map<String, Integer> endpoints(Sample s) {
        Map<String, Integer> endpoints = new HashMap<>();
        for (ThreadSample t : s.threads) if (t.endpoint != null) endpoints.merge(t.endpoint, 1, Integer::sum);
        return endpoints;
    }

    /** CPU in the interval per deepest application method, or per thread group for threads outside the application's groups. */
    private static Map<String, Long> cpuByCode(Sample s) {
        Map<String, Long> cpu = new HashMap<>();
        String outside = " (thread, outside " + Settings.get().appPrefix() + "*)";
        for (ThreadSample t : s.threads)
            if (t.creditCpuMs > 0) cpu.merge(t.inApp() ? t.deepestMethod() : t.group + outside, t.creditCpuMs, Long::sum);
        return cpu;
    }

    private static String busiestEndpoint(Map<String, Integer> before, Map<String, Integer> after) {
        Map<String, Integer> eps = new HashMap<>(after);
        before.forEach((k, v) -> eps.merge(k, v, Integer::sum));
        return eps.entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> e.getKey() + " (" + e.getValue() + ")").orElse("");
    }

    private static String busiest(Map<String, Long> cpu) {
        return cpu.entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> e.getKey() + " (" + Fmt.ms(e.getValue()) + ")").orElse("");
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        open.forEach(this::addEvent);   // full GCs after the last thread dump of the run
        open.clear();
        // the counters are cumulative: last minus first is every full GC in the run, also in stretches without <memory>
        if (lastTotals != null) {
            collections = Math.max(0, lastTotals[1] - firstTotals[1] - histogramGcs);
            pauseMs = Math.max(0, lastTotals[2] - firstTotals[2] - histogramGcMs);
        }
        out.metric(COUNT, gcSeen ? (double) collections : null);
        String histogramNote = histogramGcs == 0 ? null
                : Fmt.count(histogramGcs, "full GC") + " run by live class histograms of the trend writer (paused " + Fmt.ms(histogramGcMs) + " in total)";
        if (histograms > 0)
            out.tile("Class histograms", histograms, "int", liveHistograms == 0 ? "without a GC"
                    : liveHistograms + " live" + (histogramNote == null ? "" : ": paused " + Fmt.ms(histogramGcMs) + " in total"));
        if (collections == 0) return;
        long limit = HeapCheck.limit(run.last(), oldName);
        String old = oldName != null ? oldName : "Old generation";
        Finding f = Finding.warning(FULL_GC, Fmt.count(collections, "full GC") + " (application paused " + Fmt.ms(pauseMs) + ")")
                .fact("Count", collections + (firstFullTs < 0 ? "" : ", " + Fmt.time(firstFullTs) + (lastFullTs > firstFullTs ? " – " + Fmt.time(lastFullTs) : "")))
                .fact("Paused", Fmt.ms(pauseMs) + " in total, up to " + Fmt.ms(maxPauseMs) + " in one interval")
                .fact("Not counted", histogramNote);

        Map<Freed, Integer> freed = new EnumMap<>(Freed.class);
        for (Event e : events) freed.merge(e.freed(limit), 1, Integer::sum);
        Freed mostly = mostly(freed);
        // a filling heap does not keep time: full GCs at regular intervals are asked for on a schedule
        long every = com.icesolutions.tools.trendanalyser.util.Stats.regularGap(events.stream().mapToLong(e -> e.ts).sorted().toArray(), run.intervalMs(), RHYTHM_INTERVALS * run.intervalMs());
        boolean scheduled = every > 0 && mostly != Freed.LITTLE;
        f.fact("Rhythm", every > 0 ? "regular, about every " + Fmt.dur(every) : null);
        if (!events.isEmpty()) {
            f.fact(old, freedText(freed, events.size()) + (limit > 0 ? "; limit " + Fmt.bytes(limit) : ""));
            Event longest = events.stream().max((a, b) -> Long.compare(a.pauseMs, b.pauseMs)).orElseThrow();
            f.fact("At the longest pause", beforeAfter(longest, limit));
        }
        List<Map.Entry<String, long[]>> through = inProgress.sortedBy(v -> v[0] * 1_000_000_000L + v[1]).stream().limit(3).toList();
        if (!through.isEmpty())
            f.codeLines("In progress during them", through.stream().map(e -> e.getKey() + ": " + e.getValue()[0] + " of " + Fmt.count(gcIntervals, "time")
                    + ", " + Fmt.ms(e.getValue()[1]) + " CPU" + (e.getValue()[2] > 0 ? ", " + Fmt.bytes(e.getValue()[2]) + " allocated" : "")).toList());
        else if (countersSeen)
            f.fact("In progress during them", "nothing ran through a whole interval with a full GC; only shorter work, which samples minutes apart do not show");
        f.evidence(Evidence.series("Time in GC", "pct", "gcPct").sparkPeak());
        if (!allocAround.isEmpty()) f.codeLines("Most allocation in those intervals (est.)", AllocationCheck.top(allocAround, 3));
        f.codeLines("Most CPU in those intervals (est.)", cpuAround.sortedBy(0).stream().limit(3)
                .map(e -> Names.shortIfApp(e.getKey()) + " " + Fmt.ms(e.getValue()[0])
                        + (aroundCpuMs > 0 ? Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / aroundCpuMs) : ""))
                .toList());
        f.action(scheduled || mostly == Freed.HEAP_NOT_FULL
                        ? "Find who asks for full GCs: search the code for System.gc(), check whether remote JMX is on (RMI then calls it every hour; "
                        + "-XX:+ExplicitGCInvokesConcurrent makes that harmless), and whether a monitoring tool takes heap histograms or dumps."
                        : mostly == Freed.LITTLE ? "Treat it as a memory problem: follow the heap trend and take a heap dump or class histogram to see what fills the old generation."
                        : mostly == Freed.A_LOT ? "Find the burst: start with the work that allocated most in those intervals (an estimate). Large exports and reports are typical."
                        : "Turn on GC logging (-Xlog:gc*): it gives the cause of each full GC, which these files do not have.")
                .share(run.end() > run.firstTs() ? (double) pauseMs / (run.end() - run.firstTs()) : Double.NaN, "of the run the application stood still for them")
                .rate(run.sampledHours() > 0 ? pauseMs / run.sampledHours() : Double.NaN, "ms/h");
        if (firstFullTs > 0) f.seen(firstFullTs, lastFullTs);
        if (mostly == Freed.LITTLE) f.partOf("they freed little: the old generation was full of live data", HeapCheck.LEAK, HeapCheck.HIGH);
        out.add(f.detail((scheduled ? "They come at regular intervals (about every " + Fmt.dur(every) + "), which a filling heap does not do: something asks for a "
                        + "full GC on a schedule. " : "") + verdict(mostly)
                + "“In progress during them” ran through the whole interval with the full GC (same work at both ends, and the thread never paused), "
                + "so it was running when the GC hit. Samples are minutes apart, so short requests in between are not seen. "
                + (allocAround.isEmpty() ? "These files have no per-thread allocation, so this is what ran, not proof of who allocated."
                                         : "Allocation is credited to what a thread was doing at the sample, so who allocated is an estimate.")));

        Table t = Table.of("Full GCs", "Intervals between two samples that contained a full GC, longest pause first. Old gen before and after are those of the last full GC in it "
                        + "when the file has them; in older files before is the highest value in the interval, known only when it was a new high since the JVM started. "
                        + "Freed is said only when those numbers settle it. Requests and CPU are what ran around it.")
                .col("Interval ending", "time").col("Full GCs", "int").col("Paused", "ms").col("Old gen before", "bytes")
                .col("Old gen after", "bytes").col("Freed", "text").col("Busiest endpoint", "code").col("Most CPU in", "code")
                .show(30).mergeAsEvents("Paused");
        events.stream().sorted((a, b) -> Long.compare(b.pauseMs, a.pauseMs))
                .forEach(e -> t.row(e.ts, e.collections, e.pauseMs, e.before(), e.after, e.freed(limit).label, e.topEndpoint, e.topCpu));
        out.table(t);
    }

    /** The verdict of most full GCs for which the file settles one; UNKNOWN when it settles none. */
    private static Freed mostly(Map<Freed, Integer> freed) {
        Freed best = Freed.UNKNOWN;
        for (Freed k : List.of(Freed.LITTLE, Freed.A_LOT, Freed.HEAP_NOT_FULL))
            if (freed.getOrDefault(k, 0) > (best == Freed.UNKNOWN ? 0 : freed.get(best))) best = k;
        return best;
    }

    /** "2 freed a lot, 1 freed little, 3 not known" over the intervals with a full GC. */
    private static String freedText(Map<Freed, Integer> freed, int total) {
        List<String> parts = new ArrayList<>();
        int a = freed.getOrDefault(Freed.A_LOT, 0), l = freed.getOrDefault(Freed.LITTLE, 0), n = freed.getOrDefault(Freed.HEAP_NOT_FULL, 0),
                u = freed.getOrDefault(Freed.UNKNOWN, 0);
        if (a > 0) parts.add(a + " freed a lot");
        if (l > 0) parts.add(l + " freed little");
        if (n > 0) parts.add(n + " ran while it was far from full");
        if (u > 0) parts.add(u + " not known (the file does not have its size before the GC)");
        return String.join(", ", parts) + (total > 1 ? " (of " + total + " intervals with a full GC)" : "");
    }

    /** "5.60 GB → 1.05 GB", or the range the size before the GC lies in. */
    private static String beforeAfter(Event e, long limit) {
        if (Double.isNaN(e.after)) return null;
        double max = e.max(limit);
        String before = !Double.isNaN(e.before()) ? Fmt.bytes(e.before())
                : !Double.isNaN(e.beforeMin) && !Double.isNaN(max) ? "between " + Fmt.bytes(e.beforeMin) + " and " + Fmt.bytes(max)
                : !Double.isNaN(max) ? "at most " + Fmt.bytes(max) : !Double.isNaN(e.beforeMin) ? "at least " + Fmt.bytes(e.beforeMin) : "?";
        return before + " → " + Fmt.bytes(e.after) + " (" + Fmt.ms(e.pauseMs) + ")";
    }

    private static String verdict(Freed mostly) {
        return switch (mostly) {
            case LITTLE -> "They freed little: the old generation is full of data that is still in use, so look at the heap trend. ";
            case A_LOT -> "They freed a lot: a burst of allocation filled the old generation faster than concurrent GC could clean it. ";
            case HEAP_NOT_FULL -> "The old generation was far from full, so a full heap did not force them. They were probably asked for: System.gc() "
                    + "(RMI calls it every hour when remote JMX is on), a heap dump or a live class histogram taken from outside, or Metaspace running out. ";
            case UNKNOWN -> "How much they freed is not known: the files have the old generation after a GC and its highest value since the JVM started, "
                    + "not its size just before each GC. ";
        };
    }

    /** Keeps at most {@link #MAX_EVENTS} intervals: when full, a new one replaces the one with the shortest pause, so the worst stay. */
    private void addEvent(Event e) {
        if (events.size() < MAX_EVENTS) { events.add(e); return; }
        int min = 0;
        for (int k = 1; k < events.size(); k++) if (events.get(k).pauseMs < events.get(min).pauseMs) min = k;
        if (e.pauseMs > events.get(min).pauseMs) events.set(min, e);
    }

    private static double bytesOrNaN(long bytes) { return bytes < 0 ? Double.NaN : bytes; }
}
