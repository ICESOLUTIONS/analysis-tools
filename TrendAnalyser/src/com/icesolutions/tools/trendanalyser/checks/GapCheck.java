package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Samples that came late. The trend writer samples on a timer, so a gap much longer than the usual interval means
 * the JVM stood still (a long GC or safepoint, swapping, no CPU) or the timer could not run the task because its worker
 * threads were busy. A very long gap is more likely missing files or a writer that was switched off, and a gap that the
 * JVM's own uptime does not show is a clock that was set forward or a machine that was suspended; both are only listed.
 */
public final class GapCheck implements Check {
    static final double LATE = 2.0;              // a gap is this many usual intervals or more...
    static final long MIN_EXTRA_MS = 60_000;     // ...and at least this much longer than usual
    static final long MISSING_MS = 60 * 60_000L; // from here on: missing files rather than a stall
    static final int MANY = 3;                   // this many stalls in a run, or one of LONG intervals, is a warning
    static final double LONG = 5.0;

    static final Kind GAP = Kind.problem("sample-gap", "Samples that came late");

    private final DoubleList gcMs = new DoubleList(), tookMs = new DoubleList();
    private final com.icesolutions.tools.trendanalyser.util.LongList ranMs = new com.icesolutions.tools.trendanalyser.util.LongList();   // how long the JVM ran since the sample before, by its own uptime

    @Override
    public void onSample(Sample s) {
        ranMs.add(s.dt);
        gcMs.add(s.gcKnown ? s.gcMs : Double.NaN);
        tookMs.add(s.snap.snapshotNanos >= 0 ? s.snap.snapshotNanos / 1e6 : Double.NaN);
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        long usual = run.intervalMs();
        long[] t = run.times();
        if (usual <= 0 || t.length < 4) return;
        double[] gc = gcMs.toArray(), took = tookMs.toArray();
        long[] ran = ranMs.toArray();
        List<int[]> stalls = new ArrayList<>(), missing = new ArrayList<>(), clock = new ArrayList<>();
        for (int i = 1; i < t.length; i++) {
            long dt = t[i] - t[i - 1];
            if (dt < LATE * usual || dt - usual < MIN_EXTRA_MS) continue;
            // the JVM's own uptime did not see the gap: it did not run, or the clock was set
            (dt - ran[i] >= MIN_EXTRA_MS && ran[i] < LATE * usual ? clock : dt >= MISSING_MS ? missing : stalls).add(new int[]{i});
        }
        if (stalls.isEmpty() && missing.isEmpty() && clock.isEmpty()) return;

        Table table = Table.of("Gaps between samples", "Samples normally come every " + Fmt.dur(usual) + ". Late = how much later than that. GC = time in GC during the gap. "
                        + "A gap of " + Fmt.dur(MISSING_MS) + " or more is taken as missing files or a writer that was off, not as a stall; one that the JVM's uptime does not show as a clock that was set "
                        + "forward or a machine that was suspended.")
                .col("From", "time").col("To", "time").col("Gap", "dur").col("Late", "dur").col("GC in it", "ms").col("Snapshot took", "ms").col("Kind", "text")
                .show(30).mergeAsEvents("Late");
        long longest = 0, longestAt = 0, late = 0, gcInStalls = 0;
        boolean gcKnown = false;
        for (int[] g : stalls) {
            int i = g[0];
            long dt = t[i] - t[i - 1];
            late += dt - usual;
            if (!Double.isNaN(gc[i])) { gcInStalls += (long) gc[i]; gcKnown = true; }
            if (dt > longest) { longest = dt; longestAt = t[i - 1]; }
            table.row(t[i - 1], t[i], dt, dt - usual, Double.isNaN(gc[i]) ? null : gc[i], Double.isNaN(took[i]) ? null : took[i], "late")
                    .mark(dt >= LONG * usual ? Severity.WARNING : Severity.INFO);
        }
        for (int[] g : missing) {
            int i = g[0];
            table.row(t[i - 1], t[i], t[i] - t[i - 1], t[i] - t[i - 1] - usual, null, null, "no data");
        }
        for (int[] g : clock) {
            int i = g[0];
            table.row(t[i - 1], t[i], t[i] - t[i - 1], t[i] - t[i - 1] - ran[i], null, null, "clock set forward, or suspended");
        }
        out.table(table);
        if (stalls.isEmpty()) return;

        boolean warn = stalls.size() >= MANY || longest >= LONG * usual;
        double gcShare = late > 0 ? (double) gcInStalls / late : 0;
        Finding f = Finding.of(warn ? Severity.WARNING : Severity.INFO, GAP,
                        Fmt.count(stalls.size(), "sample") + " came late, by up to " + Fmt.dur(longest - usual))
                .fact("Normally", "a sample every " + Fmt.dur(usual))
                .fact("Longest gap", Fmt.dur(longest) + ", from " + Fmt.time(longestAt))
                .fact("Late in total", Fmt.dur(late) + " over " + Fmt.count(stalls.size(), "gap"))
                .fact("GC in those gaps", !gcKnown ? null : Fmt.ms(gcInStalls) + (gcShare >= 0.5 ? ": GC pauses explain most of the delay"
                        : gcShare >= 0.1 ? Fmt.f(" (%.0f %% of the delay)", 100 * gcShare) : ": GC does not explain the delay"))
                .detail("The trend writer samples on a timer. A sample that comes late means the JVM stood still for a while (a long GC or safepoint, swapping, "
                        + "no CPU) or the timer could not start the task because its worker threads were busy. Requests were "
                        + "probably slow or stuck in the same minutes; what happened inside a gap is not in the files.")
                .action(gcShare >= 0.5 ? "Look at the GC findings of this run: the pauses are long enough to hold up everything."
                        : "Check the system for the times in the “Gaps between samples” table (CPU, swap, a paused VM), and whether a scheduled task kept the timer's threads busy.")
                .impact("the JVM, or only the timer that takes the samples, stood still")
                .share((double) late / Math.max(1, run.end() - run.firstTs()), "of the run at most")
                .rate(100.0 * late / Math.max(1, run.end() - run.firstTs()), "pct")
                .seen(t[stalls.get(0)[0] - 1], t[stalls.get(stalls.size() - 1)[0]])
                .about("");
        if (gcShare >= 0.5) f.partOf("GC pauses take " + Fmt.share(gcShare) + " of the delay", FullGcCheck.FULL_GC, GcCheck.SPIKE);
        out.add(f);
    }
}
