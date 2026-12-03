package com.icesolutions.tools.trendanalyser.summary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToIntFunction;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.summary.Problem.Status;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * The executive summary: the verdict in words, the open problems with what to do next, how the runs ended and what the
 * verdict rests on. Built once from the runs; the page, "Copy as text" and the console show the same.
 */
public final class Summary {
    public enum State {
        ACTION("Action needed", "CRITICAL"), ATTENTION("Attention", "WARNING"), UNKNOWN("Too early to tell", "UNKNOWN"),
        BLIND("Not enough data", "UNKNOWN"), HEALTHY("Healthy", "GOOD");

        public final String label, colour;

        State(String label, String colour) { this.label = label; this.colour = colour; }
    }

    static final double WATCH_SHARE = 0.05;   // a note that costs this much is named in the summary

    public final State state;
    public final List<Problem> problems;   // all, as Problems orders them
    public final List<Problem> open;       // the rows: open and not an effect of another open problem
    public final String lead, first, basis;
    public final List<Finding> watch;
    private final List<RunResult> runs;
    private final RunResult latest;
    private final Map<String, Object> planned;

    @SuppressWarnings("unchecked")
    public Summary(List<RunResult> runs, AllRunsOutput allRuns) {
        this.runs = runs;
        this.latest = runs.get(runs.size() - 1);
        this.planned = (Map<String, Object>) allRuns.pageData().get("plannedHour");
        problems = Problems.of(runs);
        open = problems.stream().filter(p -> p.status.open && p.cause == null).toList();
        state = state();
        lead = lead();
        first = open.isEmpty() ? null : action(open.get(0));
        basis = basis();
        watch = latest.findings().stream().filter(f -> !f.kind.event() && f.severity == Severity.INFO && f.share() >= WATCH_SHARE)
                .filter(f -> problems.stream().noneMatch(p -> p.status.open && p.all.stream().anyMatch(o -> o.finding() == f))).toList();
    }

    /** The next step, for a run that still runs (as far as the files tell) or one that has ended. */
    private String action(Problem p) { return p.run() == runs.size() - 1 || p.finding().isAcrossRuns() ? p.finding().action() : p.finding().actionWhenEnded(); }

    private State state() {
        if (open.stream().anyMatch(p -> p.severity == Severity.CRITICAL)) return State.ACTION;
        if (!open.isEmpty()) return State.ATTENTION;
        if (!latest.info.longEnoughForTrends()) return State.UNKNOWN;
        if (!latest.info.has("threads") || !latest.info.has("memory")) return State.BLIND;
        return State.HEALTHY;
    }

    // ---------------------------------------------------------------- the lead

    private String lead() {
        if (open.isEmpty()) {
            String run = "the latest run (" + Fmt.dur(latest.info.end() - latest.info.firstTs()) + " of samples)";
            return switch (state) {
                case UNKNOWN -> "Nothing found in " + run + ", but it is too short for the trend checks (leaks, growing methods).";
                case BLIND -> "Nothing found in " + run + ", but its files have no " + missing(" and no ") + ", so most problems cannot show.";
                default -> "No problems in " + run + (runs.size() > 1 ? (problems.isEmpty() ? " or in any of the " + (runs.size() - 1) + " before it" : "; earlier ones have not been seen since") : "") + ".";
            };
        }
        Problem p = open.get(0);
        List<String> out = new ArrayList<>();
        if (p.status == Status.NOT_SETTLED) {
            boolean previous = p.run() == runs.size() - 2;
            out.add(sentence((previous ? "The run before this one had: " : "The run of " + runs.get(p.run()).label() + " had: ") + lower(p.finding().title)));
            if (p.notYet != null) out.add(sentence("The latest run cannot show whether it is gone: " + p.notYet));
        } else if (p.status == Status.COMES_BACK) {
            out.add(sentence("Comes and goes: " + lower(p.finding().title)));
            out.add(sentence(away(p)));
        } else out.add(sentence(p.finding().title + (p.status == Status.SMALLER ? " (now small or uncertain in the latest run)" : "")));
        String when = deadline(p);
        if (when != null) out.add(sentence(when));
        else if (p.finding().impact() != null) out.add(sentence(p.finding().impact()));
        String ended = ended(p);
        if (ended != null) out.add(sentence(ended));
        int more = open.size() - 1;
        if (more > 0) out.add(more + " other open problem" + (more > 1 ? "s" : "") + " below.");
        return String.join(" ", out);
    }

    /** "The heap limit is reached about 2026-09-24 11:18, projected from the last sample (10:36)"; null without a deadline. */
    private String deadline(Problem p) {
        Finding f = p.finding();
        if (f.deadline() <= 0 || p.status != Status.PRESENT) return null;
        long end = latest.info.end();
        return f.deadline() <= end ? "at the last sample (" + Fmt.time(end) + ") " + f.deadlineWhat()
                : f.deadlineWhat() + (f.deadlineLatest() > f.deadline() + 30 * 60_000L ? " between " + Fmt.time(f.deadline()) + " and " + Fmt.time(f.deadlineLatest()) : " about " + Fmt.time(f.deadline()))
                + ", projected from the last sample (" + Fmt.time(end) + ")";
    }

    /** "in 4 of 16 runs, last 2026-09-09; not seen in 3 runs since that could have shown it, and it came back after 3 before". */
    private String away(Problem p) {
        return "in " + p.runs.size() + " of " + runs.size() + " runs, last in that of " + runs.get(p.lastBad).label() + "; not seen in " + Fmt.count(p.clean, "run") + " since that could have shown it"
                + (p.longestAway > 0 ? ", but it came back after " + p.longestAway + " before" : "");
    }

    private String ended(Problem p) {
        if (p.ended.isEmpty()) return null;
        return "it ended " + Fmt.count(p.ended.size(), "earlier run") + " " + p.endedHow.how
                + (p.gapMs >= 60_000 ? ", followed by " + Fmt.dur(p.gapMs) + " without samples" : "");
    }

    /** What it costs, when it was seen, and its history: the line under a problem's title. */
    private List<String> about(Problem p) {
        Finding f = p.finding();
        RunResult run = runs.get(p.run());
        List<String> out = new ArrayList<>();
        String d = deadline(p);
        if (d != null) out.add(d);
        if (!Double.isNaN(f.share()) && f.shareOf() != null) out.add(pct(f.share()) + " " + f.shareOf());
        if (f.impact() != null) out.add(f.impact());
        if (f.isAcrossRuns()) out.add(f.sinceRun() == null ? "over the runs" : "since the run of " + runs.stream().filter(r -> r.key().equals(f.sinceRun())).map(RunResult::label).findFirst().orElse(f.sinceRun()));
        else if (p.status == Status.NOT_SETTLED) out.add(p.notYet != null ? "not settled: " + p.notYet : "not settled");
        else if (p.status == Status.COMES_BACK) out.add(away(p));
        else if (p.status == Status.SMALLER) out.add("small or uncertain in the latest run, this was the run of " + run.label());
        else if (f.firstSeen() > 0) {
            boolean still = f.lastSeen() >= run.info.end() - run.info.intervalMs() * 3 / 2;
            if (d == null) out.add(still ? "since " + Fmt.time(f.firstSeen()) + ", still at the last sample" : Fmt.time(f.firstSeen()) + " – " + (Fmt.time(f.firstSeen()).substring(0, 10).equals(Fmt.time(f.lastSeen()).substring(0, 10)) ? Fmt.time(f.lastSeen()).substring(11) : Fmt.time(f.lastSeen())));
        }
        if (!f.isAcrossRuns() && p.status != Status.COMES_BACK && runs.size() > 1) out.add(p.runs.size() == 1 ? (p.status == Status.PRESENT ? "new" : "seen once") : "in " + p.runs.size() + " of " + runs.size() + " runs");
        String ended = ended(p);
        if (ended != null) out.add(ended);
        if (p.direction >= Problems.WORSE) out.add(Fmt.f("getting worse: %.1f times as much as in earlier runs", p.direction));
        else if (p.direction <= Problems.MILDER) out.add(Fmt.f("milder than in earlier runs (%.1f times)", p.direction));
        return out;
    }

    // ---------------------------------------------------------------- what it rests on

    private String missing(String join) {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("threads", "thread dumps");
        names.put("memory", "memory and GC");
        names.put("server", "web server statistics");
        names.put("system", "process and system numbers");
        return String.join(join, names.entrySet().stream().filter(e -> !latest.info.has(e.getKey())).map(Map.Entry::getValue).toList());
    }

    private String basis() {
        String missing = missing(", no ");
        return "Based on " + Fmt.dur(latest.info.end() - latest.info.firstTs()) + " of samples in the latest run, one every " + Fmt.dur(latest.info.intervalMs())
                + "; the data ends " + Fmt.time(latest.info.end()) + "."
                + (missing.isEmpty() ? "" : " Not in the files: no " + missing + ".")
                + (latest.info.longEnoughForTrends() ? "" : " Too short for the trend checks.")
                + (latest.info.truncatedEnd() ? " The last file ends mid-snapshot: the JVM stopped while writing, or was still writing when the file was read." : "")
                + (latest.info.problems().isEmpty() || latest.info.truncatedEnd() ? "" : " Some files had problems, see the run.")
                + (runs.stream().anyMatch(r -> r.findings().stream().anyMatch(f -> f.kind == com.icesolutions.tools.trendanalyser.checks.RestartCheck.PARALLEL))
                   ? " Several JVMs write to this folder: analyse each in a folder of its own." : "");
    }

    private int restarts() { return (int) runs.stream().filter(r -> r.end().cause().ended()).count(); }

    /** How the runs ended, most telling cause first. */
    public Map<RunEnd.Cause, Integer> ends() {
        Map<RunEnd.Cause, Integer> m = new TreeMap<>();
        for (RunResult r : runs) if (r.end().cause().ended()) m.merge(r.end().cause(), 1, Integer::sum);
        return m;
    }

    private String endsText() {
        List<String> out = new ArrayList<>();
        int planned = (int) runs.stream().filter(r -> r.end().planned()).count();
        ends().forEach((c, n) -> {
            int k = c == RunEnd.Cause.UNKNOWN ? n - planned : n;
            if (k > 0) out.add(k + " " + (c == RunEnd.Cause.NOTED ? "planned, as noted" : c.label));
        });
        if (planned > 0) out.add(planned + " probably planned");
        return String.join(", ", out);
    }

    // ---------------------------------------------------------------- output

    /** The summary as plain text: for the console, and for a ticket or a mail. It names no users. */
    public String text() {
        StringBuilder sb = new StringBuilder(state.label).append(". ").append(lead).append('\n');
        int k = 0;
        for (Problem p : open) {
            sb.append('\n').append(++k).append(". [").append(label(p.severity)).append("] ").append(p.finding().title).append('\n');
            List<String> about = about(p);
            if (!about.isEmpty()) sb.append("   ").append(sentence(String.join("; ", about))).append('\n');
            if (!p.effects.isEmpty()) sb.append("   Leads to: ").append(String.join("; ", p.effects.stream().map(e -> e.finding().title).toList())).append('\n');
            if (action(p) != null) sb.append("   Next: ").append(action(p)).append('\n');
        }
        if (!watch.isEmpty()) sb.append("\nWatch: ").append(String.join("; ", watch.stream().map(f -> f.title).toList())).append('\n');
        if (restarts() > 0) sb.append("\nHow the ").append(Fmt.count(restarts(), "run")).append(" before ended: ").append(endsText()).append(".\n");
        return sb.append(basis).append('\n').toString();
    }

    /** @param indexOf position of a finding in the page's list of findings */
    public Map<String, Object> toJson(ToIntFunction<Finding> indexOf) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", state.label);
        m.put("colour", state.colour);
        m.put("lead", lead);
        m.put("first", first);
        m.put("basis", basis);
        m.put("text", text());
        m.put("deadline", open.isEmpty() || deadline(open.get(0)) == null || open.get(0).finding().deadline() <= latest.info.end() ? null : open.get(0).finding().deadline());
        m.put("open", open.stream().map(p -> json(p, indexOf)).toList());
        m.put("earlier", problems.stream().filter(p -> p.status == Status.WATCH).map(p -> json(p, indexOf)).toList());
        m.put("gone", problems.stream().filter(p -> p.status == Status.GONE).count());
        m.put("watch", watch.stream().map(indexOf::applyAsInt).toList());
        m.put("ends", endsText());
        m.put("restarts", restarts());
        long sampled = runs.stream().mapToLong(r -> r.info.end() - r.info.firstTs()).sum();
        m.put("sampledMs", sampled);
        m.put("spanMs", latest.info.end() - runs.get(0).info.start());
        m.put("planned", planned);
        return m;
    }

    private Map<String, Object> json(Problem p, ToIntFunction<Finding> indexOf) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("finding", indexOf.applyAsInt(p.finding()));
        m.put("status", p.status.name());
        m.put("sev", p.severity.name());
        m.put("next", action(p));
        m.put("about", p.status == Status.WATCH ? List.of(away(p)) : about(p));
        m.put("worse", p.direction >= Problems.WORSE);
        m.put("effects", p.effects.stream().map(e -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("finding", indexOf.applyAsInt(e.finding()));
            x.put("sev", e.severity.name());
            x.put("evidence", e.finding().partOfEvidence());
            return (Object) x;
        }).toList());
        return m;
    }

    private static String label(Severity s) { return s.name().charAt(0) + s.name().substring(1).toLowerCase(java.util.Locale.ROOT); }

    private static String pct(double share) { return share > 0 && share < 0.0005 ? "under 0.1 %" : share * 100 < 10 ? Fmt.f("%.1f %%", share * 100) : Fmt.f("%.0f %%", share * 100); }

    private static String sentence(String t) {
        t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
        return t.matches("(?s).*[.!?]$") ? t : t + ".";
    }

    /** "Memory leak…" -> "memory leak…", but not "CPU…" or "G1…". */
    private static String lower(String t) {
        return t.length() > 1 && Character.isUpperCase(t.charAt(0)) && Character.isLowerCase(t.charAt(1)) ? Character.toLowerCase(t.charAt(0)) + t.substring(1) : t;
    }
}
