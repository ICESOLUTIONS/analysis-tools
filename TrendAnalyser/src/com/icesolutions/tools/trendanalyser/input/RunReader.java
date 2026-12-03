package com.icesolutions.tools.trendanalyser.input;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;
import com.icesolutions.tools.trendanalyser.analysis.RunAnalyzer;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Reads the files of one run key and analyses them. Files are read in the order of their first snapshot
 * (rotation schemes differ: the file without a split id can be the oldest or the newest). If the uptime goes
 * backwards, the JVM restarted while writing to the same file set, and a new run begins.
 */
public final class RunReader {
    private final List<CrossRunCheck> crossRunChecks;
    private final Progress progress;

    public RunReader(List<CrossRunCheck> crossRunChecks, Progress progress) {
        this.crossRunChecks = crossRunChecks;
        this.progress = progress;
    }

    /** @param files all files with the same run key */
    public List<RunResult> read(List<TrendFile> files) {
        Map<TrendFile, Long> firstTs = new HashMap<>();
        for (TrendFile f : files) firstTs.put(f, SnapshotParser.firstTimestamp(f.path()));
        List<TrendFile> ordered = new ArrayList<>(files);
        ordered.sort(Comparator.comparingLong((TrendFile f) -> firstTs.get(f)).thenComparingInt(TrendFile::split));

        String key = ordered.get(0).key();
        List<RunResult> results = new ArrayList<>();
        List<List<Object>> fileRows = new ArrayList<>();
        State st = new State(key);
        for (int i = 0; i < ordered.size(); i++) {
            TrendFile f = ordered.get(i);
            List<String> problems = new ArrayList<>();
            long[] counts = {0, 0, -1, -1}; // used, skipped, first, last
            String shutdown = SnapshotParser.parse(f.path(), snap -> {
                if (counts[2] < 0) counts[2] = snap.ts;
                counts[3] = snap.ts;
                if (st.accept(snap, results, fileRows)) counts[0]++;
                else counts[1]++;
            }, problems);
            fileRows.add(Arrays.asList(f.name(), f.size(), counts[2] < 0 ? null : counts[2], counts[3] < 0 ? null : counts[3],
                    counts[0], counts[1], problems.isEmpty() ? "" : problems.get(0).contains("incomplete") ? "ends mid-snapshot" : "read error"));
            if (st.run != null) {
                st.run.shutdown(shutdown);
                problems.forEach(st.run::problem);
                if (!problems.isEmpty() && i == ordered.size() - 1) st.run.truncatedEnd();
            }
            progress.fileDone(f.size());
        }
        if (st.run != null) {
            if (st.skipped > 0) st.run.problem(st.skipped + " snapshots were duplicates or out of order and were skipped.");
            results.add(st.finish(fileRows));
        }
        return results;
    }

    /** The run being read; starts a new one when the uptime goes backwards. */
    private final class State {
        final String key;
        RunAnalyzer run;
        int segment = 1, skipped;
        long prevTs = -1, prevUptime = -1, prevPid = -1, clockBack;

        State(String key) { this.key = key; }

        /** @return false when the snapshot was skipped */
        boolean accept(Snapshot snap, List<RunResult> results, List<List<Object>> fileRows) {
            boolean samePid = snap.pid < 0 || prevPid < 0 || snap.pid == prevPid;
            snap.ts += clockBack;
            snap.clockBack = clockBack;
            if (run != null && snap.ts <= prevTs) {
                // the same snapshot again, or one out of order, has an uptime that does not rise
                if (!samePid || snap.uptime < 0 || prevUptime < 0 || snap.uptime <= prevUptime) { skipped++; return false; }
                long back = prevTs + (snap.uptime - prevUptime) - snap.ts;
                run.problem("The clock was set back by " + Fmt.dur(back) + " after " + Fmt.time(prevTs) + ": the times after that are shown as if it had not been.");
                clockBack += back;
                snap.ts += back;
                snap.clockBack = clockBack;
            }
            boolean restarted = snap.uptime >= 0 && prevUptime >= 0 && snap.uptime < prevUptime;
            boolean otherProcess = !samePid;
            if (run != null && (restarted || otherProcess)) {
                run.problem((restarted ? "Uptime went backwards" : "The process id changed") + " after " + Fmt.time(prevTs)
                        + ": the application restarted but kept writing to the same file set.");
                results.add(finish(fileRows));
                segment++;
                snap.ts -= clockBack;
                snap.clockBack = clockBack = 0;
            }
            if (run == null) run = new RunAnalyzer(key + (segment > 1 ? "#" + segment : ""));
            run.accept(snap);
            prevTs = snap.ts;
            prevUptime = snap.uptime;
            prevPid = snap.pid;
            return true;
        }

        RunResult finish(List<List<Object>> fileRows) {
            run.files(List.copyOf(fileRows));
            RunResult r = run.finish();
            run = null;
            for (CrossRunCheck c : crossRunChecks) c.onRun(r);
            return r;
        }
    }
}
