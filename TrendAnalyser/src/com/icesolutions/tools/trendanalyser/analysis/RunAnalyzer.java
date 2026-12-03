package com.icesolutions.tools.trendanalyser.analysis;

import java.util.ArrayList;
import java.util.List;
import com.icesolutions.tools.trendanalyser.checks.Checks;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.report.Json;
import com.icesolutions.tools.trendanalyser.report.ReportModel;
import com.icesolutions.tools.trendanalyser.util.LongList;
import com.icesolutions.tools.trendanalyser.util.Stats;

/** Runs every check over the snapshots of one run, then collects their output. */
public final class RunAnalyzer {
    private final String key;
    private final List<Check> checks = Checks.forEachRun();
    private final SampleBuilder samples = new SampleBuilder();
    private final LongList times = new LongList();
    private final java.util.BitSet threadDumps = new java.util.BitSet();
    private static final long COVERS_MS = 30 * 60_000L;   // a sample says something about at most this long before it
    private final java.util.Map<String, Integer> blocks = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, Long> covered = new java.util.HashMap<>(), blockTs = new java.util.HashMap<>();
    private final List<String> problems = new ArrayList<>();
    private List<List<Object>> files = List.of();
    private boolean truncatedEnd;
    private String shutdown, version;
    private long start = -1, firstTs = -1;
    private Snapshot last;

    public RunAnalyzer(String key) { this.key = key; }

    public void accept(Snapshot s) {
        if (last == null) {
            firstTs = s.ts;
            start = s.uptime >= 0 ? s.ts - s.uptime : s.ts;
        }
        if (s.threadsLogged) threadDumps.set(times.size());
        count("threads", s.threadsLogged, s.ts);
        count("memory", s.memoryLogged, s.ts);
        count("server", s.serverLogged, s.ts);
        count("system", s.systemLogged, s.ts);
        times.add(s.ts);
        if (s.appVersion != null) version = s.appVersion;
        Sample sample = samples.next(s);
        for (Check c : checks) c.onSample(sample);
        last = s;
    }

    private void count(String block, boolean has, long ts) {
        blocks.merge(block, has ? 1 : 0, Integer::sum);
        if (!has) return;
        Long before = blockTs.put(block, ts);
        if (before != null) covered.merge(block, Math.min(COVERS_MS, ts - before), Long::sum);
    }

    public void problem(String message) { problems.add(message); }

    public void truncatedEnd() { truncatedEnd = true; }

    /** The reason in the application's shutdown marker at the end of the file read last, null without one. */
    public void shutdown(String reason) { shutdown = reason; }

    /** One row per file read for this run (see {@link RunInfo#files}). */
    public void files(List<List<Object>> rows) { files = rows; }

    public boolean isEmpty() { return last == null; }

    public RunResult finish() {
        long[] t = times.toArray();
        boolean[] dumps = new boolean[t.length];
        for (int i = 0; i < dumps.length; i++) dumps[i] = threadDumps.get(i);
        RunInfo info = new RunInfo(key, RunInfo.labelFor(start), start, firstTs, last.ts, Stats.medianDelta(t), t, dumps, java.util.Map.copyOf(blocks), java.util.Map.copyOf(covered),
                truncatedEnd, shutdown, version, List.copyOf(problems), last, files);
        RunOutput out = new RunOutput(info);
        for (Check c : checks) { out.reporting(c.needs()); c.finish(info, out); }
        RunResult result = new RunResult(info, out);
        result.freezePage(Json.write(ReportModel.run(result)));
        return result;
    }
}
