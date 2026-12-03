package com.icesolutions.tools.trendanalyser.report;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A problem found in a run, shown as a title, labelled key facts and a one-line explanation:
 * <pre>
 * out.add(Finding.warning(LOCK_PILEUP, "Lock contention on OrderIndex: up to 5 threads waiting")
 *         .code("Lock", lock).code("Held by", owner).fact("Seen", "2 samples")
 *         .detail("Threads queue up behind one lock; the owner's work under the lock is the bottleneck.")
 *         .about(lock));
 * </pre>
 * {@link #about} names the subject (method, lock, endpoint, pool) so the same problem is recognised in other runs.
 */
public final class Finding {
    /** A labelled value; {@code code} values are shown in a monospace font. */
    public record Fact(String label, String value, boolean code) { }

    public final Severity severity;
    public final Kind kind;
    public final String title;
    private final List<Fact> facts = new ArrayList<>();
    private String detail = "";
    private String subject = "";
    private Evidence evidence;
    private String runKey, runLabel;
    private String action, actionWhenEnded, impact, rateUnit, shareOf, deadlineWhat, partOfEvidence, sinceRun;
    private Double rate;
    private double share = Double.NaN;
    private long firstSeen = -1, lastSeen = -1, deadline = -1, deadlineLatest = -1;
    private List<Kind> partOf = List.of();
    private boolean acrossRuns;
    private Set<String> needs;

    private Finding(Severity severity, Kind kind, String title) {
        this.severity = severity;
        this.kind = kind;
        this.title = title;
    }

    public static Finding critical(Kind kind, String title) { return new Finding(Severity.CRITICAL, kind, title); }

    public static Finding warning(Kind kind, String title) { return new Finding(Severity.WARNING, kind, title); }

    public static Finding info(Kind kind, String title) { return new Finding(Severity.INFO, kind, title); }

    public static Finding of(Severity severity, Kind kind, String title) { return new Finding(severity, kind, title); }

    /** One sentence on what it means or what to look at. */
    public Finding detail(String text) { this.detail = text; return this; }

    public Finding fact(String label, Object value) { if (value != null) facts.add(new Fact(label, String.valueOf(value), false)); return this; }

    /** A fact that is code: a method, frame, lock or request. Like {@link #fact}, a null value adds nothing. */
    public Finding code(String label, Object value) { if (value != null) facts.add(new Fact(label, String.valueOf(value), true)); return this; }

    /** Several code values, one row each; only the first row carries the label. Nothing when empty. */
    public Finding codeLines(String label, List<String> values) {
        for (int i = 0; i < values.size(); i++) facts.add(new Fact(i == 0 ? label : "", values.get(i), true));
        return this;
    }

    /** What the problem is about, to recognise it in other runs. Leave empty when the kind alone says it. */
    public Finding about(String subject) { this.subject = subject == null ? "" : subject; return this; }

    /**
     * What to do next: one sentence that names the place to look. The executive summary shows it in the problem's row,
     * so write it for someone who has not opened the finding.
     */
    public Finding action(String text) { this.action = text; return this; }

    /** What it means for the users of the application, when the title and the numbers below do not say it. */
    public Finding impact(String text) { this.impact = text; return this; }

    /** When something will happen if nothing changes (or already has, at the last sample): "the heap limit is reached". */
    public Finding deadline(long at, String what) { return deadline(at, -1, what); }

    /** The same, as a range; {@code latest} -1 when the later end is not known. */
    public Finding deadline(long at, long latest, String what) { this.deadline = at; this.deadlineLatest = latest; this.deadlineWhat = what; return this; }

    /** The next step when the run has ended, where {@link #action} only makes sense while it runs. */
    public Finding actionWhenEnded(String text) { this.actionWhenEnded = text; return this; }

    /** The part of the run lost to it, 0–1, and what it is a part of, to follow the percentage ("of request time"). Findings are ranked by it. */
    public Finding share(double share, String of) { this.share = share; this.shareOf = of; return this; }

    /**
     * The problem's main number, to compare the same problem between runs ("getting worse"). It must not depend on how
     * long the run was: a rate, a mean or a share, never a total or a maximum.
     */
    public Finding rate(double value, String unit) {
        if (!Double.isNaN(value) && !Double.isInfinite(value)) { this.rate = value; this.rateUnit = unit; }
        return this;
    }

    /** When in the run it was first and last seen. Leave out for something that concerns the whole run, like a trend. */
    public Finding seen(long first, long last) { this.firstSeen = first; this.lastSeen = Math.max(first, last); return this; }

    /**
     * It is an effect of another problem of the same run, by something this check measured (say what). The summary then
     * shows it under that problem. Without a measurement, leave it out: two problems at the same time are two problems.
     * @param causes the kind of that problem; the first one found in the run counts
     */
    public Finding partOf(String evidence, Kind... causes) { this.partOf = List.of(causes); this.partOfEvidence = evidence; return this; }

    /** Found by comparing runs, so it holds until a later comparison no longer finds it. {@code since}: key of the first run it applies to, or null. */
    public Finding acrossRuns(String since) { this.acrossRuns = true; this.sinceRun = since; return this; }

    /** The blocks of a snapshot it is read from, when they differ from {@link com.icesolutions.tools.trendanalyser.analysis.Check#needs}. */
    public Finding needs(String... blocks) { this.needs = Set.of(blocks); return this; }

    /** Set when the finding is added: the needs of its check, unless it has its own. */
    public void defaultNeeds(Set<String> blocks) { if (needs == null) needs = blocks; }

    /** The chart that shows the problem in the executive summary. */
    public Finding evidence(Evidence e) { this.evidence = e; return this; }

    /** Set by the analysis when the finding is added to a run. */
    public Finding inRun(String key, String label) { this.runKey = key; this.runLabel = label; return this; }

    public String detail() { return detail; }

    public List<Fact> facts() { return facts; }

    public String subject() { return subject; }

    public String action() { return action; }

    public String impact() { return impact; }

    public double share() { return share; }

    public String shareOf() { return shareOf; }

    public Double rate() { return rate; }

    public String rateUnit() { return rateUnit; }

    /** Epoch ms, -1 when it has no deadline. */
    public long deadline() { return deadline; }

    public long deadlineLatest() { return deadlineLatest; }

    public String actionWhenEnded() { return actionWhenEnded != null ? actionWhenEnded : action; }

    public String deadlineWhat() { return deadlineWhat; }

    /** Epoch ms, -1 when it concerns the whole run. */
    public long firstSeen() { return firstSeen; }

    public long lastSeen() { return lastSeen; }

    public List<Kind> partOf() { return partOf; }

    public String partOfEvidence() { return partOfEvidence; }

    public boolean isAcrossRuns() { return acrossRuns; }

    public String sinceRun() { return sinceRun; }

    public Set<String> needs() { return needs == null ? Set.of() : needs; }

    public String runKey() { return runKey; }

    public String runLabel() { return runLabel; }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sev", severity.name());
        m.put("kind", kind.id());
        m.put("runKey", runKey);
        m.put("run", runLabel);
        m.put("title", title);
        m.put("detail", detail);
        m.put("facts", facts.stream().map(f -> List.of(f.label(), f.value(), f.code() ? "code" : "")).toList());
        m.put("subject", subject);
        if (evidence != null) m.put("evidence", evidence.toJson());
        if (action != null) m.put("action", action);
        if (sinceRun != null) m.put("since", sinceRun);
        if (acrossRuns) m.put("acrossRuns", true);
        return m;
    }
}
