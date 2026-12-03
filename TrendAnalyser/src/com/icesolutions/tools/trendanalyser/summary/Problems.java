package com.icesolutions.tools.trendanalyser.summary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.analysis.Thresholds;
import com.icesolutions.tools.trendanalyser.checks.RequestStatsCheck;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.summary.Problem.Occurrence;
import com.icesolutions.tools.trendanalyser.summary.Problem.Status;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Turns the findings of all runs into problems with a status, most urgent first. The one place that decides what is
 * open, what is gone and what comes first; the page, the copied text and the console only show it.
 * <p>
 * <b>Not found is not gone.</b> A run says that a problem is gone only when it could have shown it: it ran past the
 * lowest uptime at which the problem showed, was sampled long enough, served at least half the requests per hour, and
 * its files have the blocks the check reads. Until the first such run the problem stays open. It is settled when it has
 * been away for longer, in such runs, than it ever was before it came back, and for at least three; a problem that has
 * come back before is open until then. A problem last seen more than ten runs ago is forgotten, unless it ended a run.
 * <p>
 * <b>Order:</b> severity now; then what is happening at the last sample or within a day (soonest first); then how many
 * runs it ended; then the part of the run it costs; then whether it gets worse.
 * <p>
 * <b>Effects</b> are shown under their cause only when the check that found the effect measured the link
 * ({@link Finding#partOf}).
 */
public final class Problems {
    static final int SETTLED_AFTER = 3;        // runs that could have shown it and did not
    static final int FORGET_AFTER = 10;        // runs since it was last a warning: too long ago to keep it open
    static final double SAME_LOAD = 0.5;       // of the lowest request rate at which it showed
    static final long SOON_MS = 24 * 3_600_000L;
    static final double UNKNOWN_SHARE = 0.01;  // where a problem without a known share ranks among those with one
    static final double WORSE = 1.25, MILDER = 0.8;

    private final List<RunResult> runs;
    private final int last;

    private Problems(List<RunResult> runs) { this.runs = runs; this.last = runs.size() - 1; }

    /** All problems of the runs (in start order): open ones first, each part by urgency. Effects are in the list and under their cause. */
    public static List<Problem> of(List<RunResult> runs) { return new Problems(runs).build(); }

    private List<Problem> build() {
        Map<String, Problem> byKey = new LinkedHashMap<>();
        for (int i = 0; i < runs.size(); i++)
            for (Finding f : runs.get(i).findings())
                if (!f.kind.event()) byKey.computeIfAbsent(f.kind.id() + "|" + f.subject(), k -> new Problem()).all.add(new Occurrence(f, i));
        List<Problem> list = new ArrayList<>();
        for (Problem p : byKey.values()) {
            if (p.all.stream().allMatch(o -> o.finding().severity == Severity.INFO)) continue;   // a note, never a problem
            judge(p);
            list.add(p);
        }
        for (Problem p : list) attachToCause(p, list);
        // an urgent effect makes its cause urgent
        for (Problem p : list) if (p.cause != null && p.status.open && p.severity.compareTo(root(p).severity) < 0) root(p).severity = p.severity;
        list.sort(order());
        for (Problem p : list) p.effects.sort(order());
        return list;
    }

    // ---------------------------------------------------------------- status

    private void judge(Problem p) {
        for (Occurrence o : p.all) if (p.runs.isEmpty() || p.runs.get(p.runs.size() - 1) != o.run()) p.runs.add(o.run());
        int lastRun = p.runs.get(p.runs.size() - 1);
        p.latest = p.all.stream().filter(o -> o.run() == lastRun).min(Comparator.comparing(o -> o.finding().severity)).orElseThrow();
        p.lastBad = p.all.stream().filter(o -> o.finding().severity != Severity.INFO).mapToInt(Occurrence::run).max().orElseThrow();
        int away = 0, seenBad = -1;
        for (int i = 0; i <= last; i++) {
            int run = i;
            if (p.all.stream().anyMatch(o -> o.run() == run && o.finding().severity != Severity.INFO)) {
                if (seenBad >= 0) p.longestAway = Math.max(p.longestAway, away);
                seenBad = i;
                away = 0;
            } else if (seenBad >= 0 && !p.runs.contains(i) && whyNot(p, i) == null) away++;
        }
        p.clean = away;
        ends(p);
        p.notYet = p.runs.contains(last) ? null : whyNot(p, last);

        boolean forgotten = last - p.lastBad > FORGET_AFTER && p.ended.isEmpty(), settled = p.clean >= SETTLED_AFTER && p.clean > p.longestAway;
        Severity now = p.latest.finding().severity;
        if (p.latest.finding().isAcrossRuns() || (lastRun == last && now != Severity.INFO)) { p.status = Status.PRESENT; p.severity = now; }
        else if (lastRun == last && !forgotten) { p.status = Status.SMALLER; p.severity = Severity.WARNING; }
        else if (settled || forgotten) { p.status = Status.GONE; p.severity = now; }
        else if (p.clean > 0 && p.longestAway > 0) { p.status = Status.COMES_BACK; p.severity = worst(p, p.lastBad); }
        else if (p.clean > 0) { p.status = Status.WATCH; p.severity = now; }
        else {
            p.status = Status.NOT_SETTLED;
            // seen once and not since: worth attention, but not yet known to come back
            p.severity = p.runs.size() > 1 ? worst(p, p.lastBad) : Severity.WARNING;
        }
        // the rows describe the last time it was a real problem
        if (p.status != Status.PRESENT)
            p.latest = p.all.stream().filter(o -> o.run() == p.lastBad).min(Comparator.comparing(o -> o.finding().severity)).orElseThrow();
        direction(p);
    }

    private static Severity worst(Problem p, int run) {
        return p.all.stream().filter(o -> o.run() == run).map(o -> o.finding().severity).min(Comparator.naturalOrder()).orElse(Severity.WARNING);
    }

    /** Why a run could not have shown a problem; null when it could have. */
    private String whyNot(Problem p, int i) {
        RunResult run = runs.get(i);
        for (Occurrence o : p.all)
            for (String block : o.finding().needs())
                if (!run.info.has(block)) return "its files have no <" + block + ">";
        long onset = Long.MAX_VALUE;
        double rate = Double.NaN;
        for (Occurrence o : p.all) {
            if (o.finding().severity == Severity.INFO) continue;
            RunResult r = runs.get(o.run());
            boolean known = o.finding().firstSeen() > 0;
            long at = known ? Math.max(0, o.finding().firstSeen() - r.info.start()) : r.info.uptime();
            if (at < onset) { onset = at; p.onsetKnown = known; }
            Double x = r.metric(RequestStatsCheck.RATE);
            if (x != null) rate = Double.isNaN(rate) ? x : Math.min(rate, x);
        }
        if (run.info.uptime() < onset) return (p.onsetKnown ? "it came after " + Fmt.dur(onset) + " of uptime" : "the run that had it lasted " + Fmt.dur(onset)) + " and this run has reached " + Fmt.dur(run.info.uptime());
        if (run.info.sampledHours() < Thresholds.MIN_HOURS_FOR_TREND) return "this run is sampled for only " + Fmt.dur(run.info.end() - run.info.firstTs());
        Double here = run.metric(RequestStatsCheck.RATE);
        if (here != null && !Double.isNaN(rate) && here < SAME_LOAD * rate)
            return Fmt.f("this run served %,.0f requests per hour and it came at %,.0f", here, rate);
        return null;
    }

    // ---------------------------------------------------------------- what it did to the runs, and whether it gets worse

    private void ends(Problem p) {
        for (int i = 0; i < last; i++) {
            RunEnd end = runs.get(i).end();
            int run = i;
            if (p.all.stream().noneMatch(o -> o.run() == run && end.explainedBy().contains(o.finding()))) continue;
            p.ended.add(i);
            p.endedHow = end.cause();
            p.gapMs += end.gapMs();
        }
    }

    private void direction(Problem p) {
        Finding now = p.latest.finding();
        if (now.rate() == null) return;
        double[] before = p.all.stream().filter(o -> o.run() < p.latest.run() && o.finding().rate() != null && java.util.Objects.equals(o.finding().rateUnit(), now.rateUnit()))
                .mapToDouble(o -> o.finding().rate()).sorted().toArray();
        if (before.length < 2 || before[before.length / 2] <= 0) return;
        p.direction = now.rate() / before[before.length / 2];
    }

    // ---------------------------------------------------------------- causes

    private static void attachToCause(Problem p, List<Problem> list) {
        if (!p.status.open) return;
        for (Kind kind : p.finding().partOf())
            for (Problem c : list) {
                boolean subject = c.finding().subject().isEmpty() || p.finding().subject().isEmpty() || c.finding().subject().equals(p.finding().subject());
                if (c == p || c.finding().kind != kind || !c.status.open || c.run() != p.run() || !subject) continue;
                p.cause = c;
                root(p).effects.add(p);
                return;
            }
    }

    static Problem root(Problem p) {
        Problem r = p;
        for (int k = 0; k < 10 && r.cause != null; k++) r = r.cause;
        return r;
    }

    // ---------------------------------------------------------------- order

    private Comparator<Problem> order() {
        return Comparator.<Problem, Boolean>comparing(p -> !p.status.open)
                .thenComparing(p -> p.severity)
                .thenComparingLong(this::soon)
                .thenComparingInt(p -> -p.ended.size())
                .thenComparingDouble(p -> -share(p))
                .thenComparingDouble(p -> Double.isNaN(p.direction) ? -1 : -p.direction)
                .thenComparingInt(p -> -p.runs.size())
                .thenComparing(p -> p.finding().title);
    }

    /** When it happens, for what happens at the last sample or within a day of it; everything else last. */
    private long soon(Problem p) {
        long at = p.finding().deadline(), end = runs.get(last).info.end();
        long soon = p.status == Status.PRESENT && at > 0 && at <= end + SOON_MS ? Math.max(at, end) : Long.MAX_VALUE;
        for (Problem e : p.effects) soon = Math.min(soon, soon(e));
        return soon;
    }

    private static double share(Problem p) {
        double s = p.finding().share();
        for (Problem e : p.effects) if (!Double.isNaN(e.finding().share())) s = Double.isNaN(s) ? e.finding().share() : Math.max(s, e.finding().share());
        return Double.isNaN(s) ? UNKNOWN_SHARE : s;
    }
}
