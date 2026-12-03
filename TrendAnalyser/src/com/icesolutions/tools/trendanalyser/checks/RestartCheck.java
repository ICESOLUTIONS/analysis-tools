package com.icesolutions.tools.trendanalyser.checks;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd.Cause;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunNotes;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * How each run ended ({@link RunEnd}), and the gaps between runs. The findings belong to the run after the restart.
 * <p>
 * A cause is only given when something says so, in this order: the owner's note about the restart ({@link RunNotes}); a
 * heap full of live data, a deadlock, or no request completing in the last samples (each measured by the check that
 * reports it); a marker the application wrote when it stopped; another application version, or code that moved to
 * other lines ({@link CodeVersionCheck}), in the next run; a last file that ends mid-snapshot, or a missing marker in a
 * folder whose runs write one. Everything else is "not known". What was unusual in the last samples is listed next to
 * it, but never taken for the cause: most restarts are for an update or a patch. The latest run has not ended as far
 * as the files tell. Run ends of unknown cause that fall in the same hour of the day are probably planned.
 * <p>
 * The run after a run is the first later one that starts after it ended (or while it was shutting down, up to
 * {@link #HANDOVER_MS}) and does not already follow another: several JVMs may write to one folder. A run that started
 * long before another one ended is not its restart.
 * <p>
 * A gap between two runs is not downtime: the files of a run in between may be missing. Only after a run that ended
 * badly is the gap taken as time the application was down.
 */
public final class RestartCheck implements CrossRunCheck {
    static final long OUTAGE_MS = 30 * 60_000L;          // gaps reported from here
    static final long HANDOVER_MS = 10 * 60_000L;        // a run may start this long before the one it replaces has ended
    static final int PLANNED_MIN = 4;                     // restarts in the same hour of the day, and...
    static final double PLANNED_SHARE = 0.6;              // ...this share of all restarts, to call that hour planned
    static final int LOOK_BACK = 10, ABRUPT_WARN = 2, ABRUPT_CRITICAL = 3;   // abrupt ends among the last runs that ended

    static final Kind RESTART = Kind.event("restart", "Restarts");
    static final Kind RESTART_HEAP_FULL = Kind.event("restart-oom", "Restarts after the heap filled up");
    static final Kind RESTART_ABRUPT = Kind.event("restart-abrupt", "Restarts after an abrupt stop");
    static final Kind RESTART_DEADLOCK = Kind.event("restart-deadlock", "Restarts after a deadlock");
    static final Kind RESTART_HUNG = Kind.event("restart-hung", "Restarts after the application hung");
    static final Kind RESTART_PLANNED = Kind.event("restart-planned", "Restarts for an update, or as noted");
    static final Kind NOTES = Kind.event("notes-problem", "Notes that are not understood");
    static final Kind OUTAGE = Kind.event("outage", "Down after a run that ended badly");
    static final Kind GAP = Kind.event("gap", "Time without samples between runs");
    public static final Kind PARALLEL = Kind.event("parallel", "Several JVMs at the same time");
    static final Kind ABRUPT_ENDS = Kind.problem("abrupt-ends", "Runs that stop abruptly");

    public static final Metric GAP_BEFORE = Metric.of("gapBefore", "Gap before the run", "dur", 15)
            .column("Gap before").chartWith(Charts.RUN_UPTIME, "Gap before it");

    @Override
    public void finish(List<RunResult> runs, AllRunsOutput out) {
        RunNotes notes = RunNotes.read(Settings.get().inputs(), Settings.get().zone());
        if (!notes.problems().isEmpty()) out.add(runs.get(runs.size() - 1), Finding.info(NOTES, "Notes about restarts that are not understood").detail(String.join(" ", notes.problems())));
        int[] next = next(runs);
        int[] endMinute = new int[runs.size()];
        for (int i = 0; i < runs.size(); i++) {
            ZonedDateTime end = Instant.ofEpochMilli(runs.get(i).info.clockEnd()).atZone(Settings.get().zone());
            endMinute[i] = end.getHour() * 60 + end.getMinute();
            if (next[i] >= 0) out.metric(runs.get(next[i]), GAP_BEFORE, (double) gap(runs, i, next[i]));
        }
        int[] window = plannedWindow(java.util.stream.IntStream.range(0, runs.size()).filter(i -> next[i] >= 0).map(i -> endMinute[i]).toArray());   // {from minute, count} or null
        for (int i = 0; i < runs.size(); i++) runs.get(i).end(end(runs, i, next[i], notes, window != null && next[i] >= 0 && inWindow(endMinute[i], window[0])));

        for (int i = 0; i < runs.size(); i++) {
            parallel(runs, i, out);
            if (next[i] < 0) continue;
            RunResult after = runs.get(next[i]);
            RunInfo prev = runs.get(i).info, cur = after.info;
            RunEnd end = runs.get(i).end();
            if (end.gapMs() >= OUTAGE_MS) {
                boolean bad = end.cause().bad;
                out.add(after, Finding.of(bad ? Severity.WARNING : Severity.INFO, bad ? OUTAGE : GAP,
                                bad ? "Down for up to " + Fmt.dur(end.gapMs()) + " after the run before ended " + end.cause().how
                                    : "No samples for " + Fmt.dur(end.gapMs()) + " before the run")
                        .fact("Last sample before", Fmt.time(prev.clockEnd()))
                        .fact("Started again", Fmt.time(cur.start()))
                        .detail(bad ? "The old process may have run a little after its last sample, so the real outage can be shorter."
                                : "Whether the application was down is not known: files of a run in between may be missing.")
                        .evidence(Evidence.metric(GAP_BEFORE)));
            }
            out.add(after, restart(prev, end, clock(endMinute[i])));
        }
        abruptEnds(runs, out);
        if (window != null)
            out.pageData("plannedHour", java.util.Map.of("from", clock(window[0]), "to", clock((window[0] + 60) % 1440), "count", window[1]));
    }

    /** Per run the run that came after it, -1 for none. Runs are in the order they started; each follows at most one other. */
    private static int[] next(List<RunResult> runs) {
        int[] next = new int[runs.size()];
        boolean[] taken = new boolean[runs.size()];
        Arrays.fill(next, -1);
        java.util.stream.IntStream.range(0, next.length).boxed().sorted(java.util.Comparator.comparingLong(i -> runs.get(i).info.clockEnd())).forEach(i -> {
            for (int j = i + 1; j < next.length && next[i] < 0; j++)
                if (!taken[j] && runs.get(j).info.start() >= runs.get(i).info.clockEnd() - HANDOVER_MS) { next[i] = j; taken[j] = true; }
        });
        return next;
    }

    /** Says so when another JVM's run was still going on when this one started: the analysis takes a folder as one application. */
    private static void parallel(List<RunResult> runs, int i, AllRunsOutput out) {
        RunInfo run = runs.get(i).info;
        List<RunResult> others = runs.subList(0, i).stream().filter(r -> r.info.clockEnd() > run.start() + HANDOVER_MS).toList();
        if (others.isEmpty()) return;
        out.add(runs.get(i), Finding.info(PARALLEL, "Ran at the same time as " + (others.size() == 1 ? "the run of " + others.get(0).label() : others.size() + " other runs"))
                .fact("Overlap", others.stream().map(r -> Fmt.dur(Math.min(run.clockEnd(), r.info.clockEnd()) - run.start()) + " with the run of " + r.label()).collect(Collectors.joining(", ")))
                .detail("Several JVMs write to this folder. Restarts are matched by time, so they can be matched wrongly, and runs of different JVMs are compared with each other.")
                .action("Give each JVM a folder of its own and analyse the folders one by one."));
    }

    private static long gap(List<RunResult> runs, int i, int next) { return Math.max(0, runs.get(next).info.start() - runs.get(i).info.clockEnd()); }

    private static RunEnd end(List<RunResult> runs, int i, int nextRun, RunNotes notes, boolean inPlannedHour) {
        RunResult run = runs.get(i);
        List<String> attached = run.attachment(EndStateCheck.END_STATE);
        List<String> signs = attached == null ? List.of() : attached;
        if (nextRun < 0) return new RunEnd(i == runs.size() - 1 ? Cause.LATEST : Cause.NO_NEXT, null, signs, List.of(), false, 0);
        RunResult next = runs.get(nextRun);
        long gap = gap(runs, i, nextRun);
        String note = notes.about(run.info.clockEnd(), next.info.start());
        if (note != null) return new RunEnd(Cause.NOTED, note, signs, List.of(), false, gap);
        List<Finding> full = findings(run, HeapCheck.HIGH);
        if (!full.isEmpty()) {
            List<Finding> why = new ArrayList<>(findings(run, HeapCheck.LEAK));   // the same live heap, measured over the run
            why.addAll(full);
            return new RunEnd(Cause.HEAP_FULL, null, signs, why, false, gap);
        }
        List<Finding> deadlock = new ArrayList<>(findings(run, DeadlockCheck.DEADLOCK));
        deadlock.addAll(findings(run, DeadlockCheck.LAST_SAMPLE));
        if (!deadlock.isEmpty()) return new RunEnd(Cause.DEADLOCK, null, signs, deadlock, false, gap);
        List<Finding> hung = findings(run, EndStateCheck.HUNG).stream().filter(f -> f.deadline() > 0).toList();
        if (!hung.isEmpty()) return new RunEnd(Cause.HUNG, null, signs, hung, false, gap);
        String version = run.info.version(), after = next.info.version();
        if (version != null && after != null && !version.equals(after)) return new RunEnd(Cause.NEW_VERSION, after, signs, List.of(), false, gap);
        if (run.info.shutdown() != null) return new RunEnd(Cause.STOPPED, run.info.shutdown().isEmpty() ? null : run.info.shutdown(), signs, List.of(), false, gap);
        String moved = version != null && after != null ? null : CodeVersionCheck.changed(run.attachment(CodeVersionCheck.LINES), next.attachment(CodeVersionCheck.LINES));
        if (moved != null) return new RunEnd(Cause.CODE_CHANGED, null, signs, List.of(), false, gap);
        boolean marked = runs.subList(0, i).stream().anyMatch(r -> r.info.shutdown() != null);   // this folder's runs write a marker when they stop
        if (run.info.truncatedEnd() || marked) return new RunEnd(Cause.ABRUPT, null, signs, List.of(), false, gap);
        return new RunEnd(Cause.UNKNOWN, null, signs, List.of(), inPlannedHour, gap);
    }

    private static List<Finding> findings(RunResult run, Kind kind) { return run.findings().stream().filter(f -> f.kind == kind).toList(); }

    /** Several abrupt ends among the last runs: nothing in the files explains them, so they are a problem of their own. */
    private static void abruptEnds(List<RunResult> runs, AllRunsOutput out) {
        List<RunResult> all = runs.stream().filter(r -> r.end().cause().ended()).toList();
        List<RunResult> ended = all.subList(Math.max(0, all.size() - LOOK_BACK), all.size());
        List<RunResult> abrupt = ended.stream().filter(r -> r.end().cause() == Cause.ABRUPT).toList();
        if (abrupt.size() < ABRUPT_WARN) return;
        boolean critical = abrupt.size() >= ABRUPT_CRITICAL && 2 * abrupt.size() >= ended.size();
        String times = abrupt.subList(Math.max(0, abrupt.size() - 3), abrupt.size()).stream().map(r -> Fmt.time(r.info.end())).collect(Collectors.joining(", "));
        out.add(runs.get(runs.size() - 1), Finding.of(critical ? Severity.CRITICAL : Severity.WARNING, ABRUPT_ENDS,
                        abrupt.size() + " of the last " + ended.size() + " runs stopped abruptly")
                .fact("Last ones", times)
                .fact("Uptime then", abrupt.stream().map(r -> Fmt.dur(r.info.uptime())).collect(Collectors.joining(", ")))
                .detail("Their last file ends in the middle of a snapshot, or has no shutdown marker although earlier runs wrote one: the process was killed or crashed. "
                        + "Nothing measured in these runs explains it. If these were deliberate, note them in " + RunNotes.FILE + ".")
                .action("Look for hs_err_pid files, the operating system's out-of-memory killer and the service log at " + times + ".")
                .acrossRuns(abrupt.get(0).key())
                .about(""));
    }

    /** The hour of the day (any 60 minutes, also across midnight) that holds most run ends, when that is most of them: {from minute, count}. */
    private static int[] plannedWindow(int[] endMinute) {
        if (endMinute.length < PLANNED_MIN) return null;
        int best = -1, bestCount = 0;
        for (int from : endMinute) {
            int c = (int) Arrays.stream(endMinute).filter(m -> inWindow(m, from)).count();
            if (c > bestCount) { bestCount = c; best = from; }
        }
        return bestCount >= PLANNED_MIN && bestCount >= PLANNED_SHARE * endMinute.length ? new int[]{best, bestCount} : null;
    }

    private static boolean inWindow(int minute, int from) { return ((minute - from) % 1440 + 1440) % 1440 < 60; }

    private static String clock(int minute) { return Fmt.f("%02d:%02d", minute / 60, minute % 60); }

    /** The restart, as a finding of the run after it. */
    private static Finding restart(RunInfo prev, RunEnd end, String clock) {
        Snapshot last = prev.last();
        Finding f = switch (end.cause()) {
            case HEAP_FULL -> Finding.warning(RESTART_HEAP_FULL, "Restart after the heap filled up")
                    .detail("The live heap was close to its limit at the end of the run before, so an OutOfMemoryError is the likely cause. The full heap is a finding of that run.");
            case DEADLOCK -> Finding.warning(RESTART_DEADLOCK, "Restart after a deadlock")
                    .fact("Deadlock", end.explainedBy().get(0).title)
                    .detail("The previous run's last samples show threads deadlocked, so it was probably restarted because it hung. The deadlock itself is a finding of that run.");
            case HUNG -> Finding.warning(RESTART_HUNG, "Restart after the application hung")
                    .fact("Hung", end.explainedBy().get(0).title)
                    .detail("No request completed any more in the previous run's last samples. That is a finding of that run.");
            case ABRUPT -> Finding.info(RESTART_ABRUPT, "Restart after an abrupt stop")
                    .detail("The previous run's last file ends mid-snapshot or lacks the shutdown marker that earlier runs wrote, so it was killed or crashed.");
            case NOTED, NEW_VERSION, CODE_CHANGED, STOPPED -> Finding.info(RESTART_PLANNED, "Restart: " + end.label())
                    .detail(end.cause() == Cause.NOTED ? "As noted in " + RunNotes.FILE + "." : end.cause() == Cause.STOPPED ? "The application wrote a marker when it stopped."
                            : end.cause() == Cause.CODE_CHANGED ? "Methods of the application are seen at other lines in this run than in the one before, so its code was changed in between."
                            : "This run has another version of the application than the one before.");
            default -> Finding.info(RESTART, "Restart after " + Fmt.dur(prev.uptime()) + " of uptime" + (end.planned() ? ", probably planned" : ""))
                    .detail((last.heapUsed < 0 ? "The last file is complete. The heap is not in the files (no <memory>), so a full heap cannot be ruled out. "
                            : "The heap was not full and the last file is complete. ")
                            + (end.planned() ? "It ended in the hour of the day in which most runs end." : "How the run ended is not known: a normal stop looks like this, and so does a "
                            + "kill or crash between two snapshots. A line in " + RunNotes.FILE + ", or a shutdown marker written by the application, tells them apart."));
        };
        return f.fact("Previous run", "started " + prev.label() + ", ran " + Fmt.dur(prev.uptime()))
                .fact("Its last sample", Fmt.time(prev.end()) + (prev.truncatedEnd() ? " (file ends mid-snapshot)" : ""))
                .fact("In its last samples", end.signs().isEmpty() ? "nothing unusual" : "unusual for that run: " + String.join("; ", end.signs()))
                .fact("Heap used then", last.heapUsed < 0 ? null : Fmt.bytes(last.heapUsed) + (last.heapMax > 0 ? " of " + Fmt.bytes(last.heapMax) : "") + " (with garbage)")
                .fact("Threads then", last.threadCount < 0 ? null : last.threadCount)
                .fact("Time of day", clock)
                .fact("Gap before restart", Fmt.dur(end.gapMs()));
    }
}
