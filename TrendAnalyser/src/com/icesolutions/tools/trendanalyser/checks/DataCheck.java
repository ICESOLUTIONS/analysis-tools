package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/** The basics of a run (how long, how many samples) and problems with its files. */
public final class DataCheck implements Check {
    static final Kind TRUNCATED = Kind.event("truncated", "Files ending mid-snapshot");
    static final Kind FILE_PROBLEM = Kind.event("file-problem", "File problems");
    static final Kind MISSING_START = Kind.event("missing-start", "Runs without data from their start");
    static final Kind SLOW_SNAPSHOT = Kind.problem("slow-snapshot", "Slow snapshots");
    static final Kind MISSING_BLOCKS = Kind.event("missing-blocks", "Blocks left out of the trend files");

    /** Top-level blocks of a snapshot: name, what is unknown without it, and whether to mention it when no snapshot has it. */
    private static final String[][] BLOCKS = {
            {"threads", "threads, CPU and allocation per thread, locks, deadlocks, requests in flight and the application code", "always"},
            {"memory", "heap, Metaspace, GC and full GCs, and whether a run ended with a full heap", "always"},
            {"server", "thread pools and request statistics", "partly"},
            {"system", "process CPU, cores, class loading and the JVM's identity", "partly"}};
    private int withUptime;
    static final double SLOW_MS = 1000;   // a snapshot that takes this long pauses the writer noticeably (warning when the median does)

    private final DoubleList tookMs = new DoubleList();

    public static final Metric UPTIME = Metric.of("uptime", "Uptime", "dur", 10).column("Ran for")
            .chartWith(Charts.RUN_UPTIME, "Uptime");
    public static final Metric SAMPLES = Metric.of("samples", "Samples", "int", 20).column("Samples").noChart();

    @Override
    public void onSample(Sample s) {
        if (s.snap.uptime >= 0) withUptime++;
        // the first snapshot of a run is slow (classes loading, JIT), so it is left out
        if (!s.isFirst() && s.snap.snapshotNanos >= 0) tookMs.add(s.snap.snapshotNanos / 1e6);
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        out.tile("Ran for", run.end() - run.start(), "dur", "until last sample");
        out.tile("Samples", run.samples(), "int", "every " + Fmt.dur(run.intervalMs()));
        out.metric(UPTIME, (double) (run.end() - run.start()));
        out.metric(SAMPLES, (double) run.samples());

        jvm(run, out);
        snapshotTime(out);
        missingBlocks(run, out);

        String problems = String.join(" ", run.problems());
        if (run.truncatedEnd())
            out.add(Finding.info(TRUNCATED, "Last file ends in the middle of a snapshot")
                    .detail("The process probably stopped while writing (killed, crashed) or was still writing. " + problems));
        else if (!run.problems().isEmpty())
            out.add(Finding.info(FILE_PROBLEM, "File problems").detail(problems));

        long missing = run.firstTs() - run.start();
        if (missing > Math.max(3 * run.intervalMs(), 15 * 60_000L))
            out.add(Finding.info(MISSING_START, "No data for the first " + Fmt.dur(missing) + " of the run")
                    .detail("The application started " + Fmt.time(run.start()) + " (from the uptime in the first sample), but the first sample available is from "
                            + Fmt.time(run.firstTs()) + ". The files from the beginning of the run are not in the folder (deleted or rotated away?). "
                            + "Trends for this run only cover " + Fmt.time(run.firstTs()) + " – " + Fmt.time(run.end()) + "."));
    }

    /**
     * Blocks the writer left out. The core blocks (threads, memory) are mentioned whenever they are missing; the
     * optional ones (server, system) only when they come and go within the run, since many setups never log them.
     */
    private void missingBlocks(RunInfo run, RunOutput out) {
        int samples = run.samples();
        List<String[]> facts = new ArrayList<>();
        boolean none = false, partly = false;
        for (int i = 0; i < BLOCKS.length; i++) {
            int n = run.blocks().getOrDefault(BLOCKS[i][0], 0);
            if (n == samples || (n == 0 && BLOCKS[i][2].equals("partly"))) continue;
            none |= n == 0;
            partly |= n > 0;
            facts.add(new String[]{"<" + BLOCKS[i][0] + ">", (n == 0 ? "in none of the samples" : Fmt.f("in %d of %d samples (%.0f %%)", n, samples, 100.0 * n / samples))
                    + "; unknown without it: " + BLOCKS[i][1]});
        }
        if (facts.isEmpty()) return;
        Finding f = Finding.info(MISSING_BLOCKS, (none && partly ? "Blocks left out of, or only partly in, " : none ? "Blocks left out of " : "Blocks only partly in ") + "the trend files");
        for (String[] x : facts) f.fact(x[0], x[1]);
        if (withUptime == 0) f.fact("Uptime", "unknown (it is in <memory> and <system>): restarts are only seen from file names, and a run starts at its first sample");
        out.add(f.detail("The trend writer can leave blocks out. What they hold is unknown for those samples: it is left out of the charts and checks "
                + "(gaps, not zeros). Amounts are counted from the last snapshot that had the block: CPU, allocation and blocked time per thread from "
                + "the last thread dump, so thread dumps in only some of the snapshots work; GC time needs <memory> in two snapshots in a row."));
    }

    /** Process id, JVM, cores and heap limit for the run's banner, when the file has them. */
    private static void jvm(RunInfo run, RunOutput out) {
        Snapshot last = run.last();
        Map<String, Object> jvm = new LinkedHashMap<>();
        if (last.pid >= 0) jvm.put("pid", last.pid);
        if (last.vm != null) jvm.put("vm", last.vm);
        if (last.cpuCount > 0) jvm.put("cores", last.cpuCount);
        if (last.heapMax > 0) jvm.put("maxHeap", last.heapMax);
        if (!jvm.isEmpty()) out.pageData("jvm", jvm);
    }

    /** How long taking a snapshot took (&lt;info time&gt;). */
    private void snapshotTime(RunOutput out) {
        double[] ms = tookMs.toArray();
        if (!Stats.hasData(ms)) return;
        double median = Stats.median(ms), max = Stats.max(ms);
        out.tile("Snapshot took", median, "ms", "median; max " + Fmt.ms((long) max));
        if (max >= SLOW_MS)
            out.add(Finding.of(median >= SLOW_MS ? Severity.WARNING : Severity.INFO, SLOW_SNAPSHOT,
                            "Taking a snapshot took up to " + Fmt.ms((long) max))
                    .fact("Snapshot time", "median " + Fmt.ms((long) median) + ", max " + Fmt.ms((long) max))
                    .detail("A snapshot that takes long means the JVM was stalled (GC pauses, swapping, a saturated CPU) or the snapshot itself "
                            + "is expensive (very many threads, a class histogram). Gaps between samples longer than the interval point the same way.")
                    .action(median >= SLOW_MS ? "See whether samples also came late or GC pauses were long in this run; if not, the snapshot itself collects too much." : null)
                    .rate(median, "ms"));
    }
}
