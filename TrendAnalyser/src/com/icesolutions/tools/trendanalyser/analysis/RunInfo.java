package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * What is known about a run when its checks finish.
 *
 * @param key          run key: the start time from the file names, "#2" etc. when the JVM restarted in one file set
 * @param label        start time as shown in the report
 * @param start        when the JVM started (from the uptime in the first sample)
 * @param firstTs      first sample available (later than start when the first files are gone)
 * @param end          last sample
 * @param times        the time of every sample
 * @param threadDumps  per sample, whether its snapshot had a thread dump
 * @param blocks       per block of a snapshot (threads, memory, server, system), how many samples have it
 * @param covered      ...and the time those samples cover, ms
 * @param truncatedEnd the last file ends in the middle of a snapshot
 * @param shutdown     the reason in the marker the application wrote when it stopped ("" when it gives none); null without a marker
 * @param version      the application's version, null when it is not in the files
 * @param problems     messages about damaged or overlapping files
 * @param last         the last snapshot
 * @param files        one row per file: name, size, first and last sample, snapshots used, skipped, problem
 */
public record RunInfo(String key, String label, long start, long firstTs, long end, long intervalMs, long[] times, boolean[] threadDumps, java.util.Map<String, Integer> blocks, java.util.Map<String, Long> covered,
                      boolean truncatedEnd, String shutdown, String version, List<String> problems, Snapshot last, List<List<Object>> files) {

    public int samples() { return times.length; }

    /** The last sample by the clock as it was then: {@link #end} without the times the clock was set back. To compare with other runs. */
    public long clockEnd() { return end - last.clockBack; }

    /** Hours between the first and the last sample. */
    public double sampledHours() { return (end - firstTs) / 3.6e6; }

    /** Enough samples for trend verdicts (leaks, growing methods). */
    public boolean longEnoughForTrends() { return sampledHours() >= Thresholds.MIN_HOURS_FOR_TREND; }

    /** True when samples with this block cover at least a tenth of the run. They need not be many: a thread dump every few minutes among lighter snapshots every few seconds covers all of it. */
    public boolean has(String block) { return blocks.getOrDefault(block, 0) > 0 && covered.getOrDefault(block, 0L) * 10 >= end - firstTs; }

    /** How long the JVM has run at the last sample, ms. */
    public long uptime() { return end - start; }

    /** Trend fits start here: the start plus the warm-up. */
    public long trendsFrom() { return start + Settings.get().warmupMs(); }

    public static String labelFor(long start) { return Fmt.time(start); }
}
