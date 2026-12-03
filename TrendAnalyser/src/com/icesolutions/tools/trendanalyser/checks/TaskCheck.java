package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.LongList;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Scheduled tasks and other work that a thread's name gives away without being an HTTP request
 * ("Scheduler-Worker 0: cleanup"): how often each was caught running, what it used, how long it ran without
 * a pause, and whether its starts follow a rhythm. A table only; a task that burns CPU for long is the loop check's
 * to report, and it names the task.
 */
public final class TaskCheck implements Check {
    static final int MAX_TASKS = 500, MAX_STARTS = 500;

    private static final class Task {
        long samples, working, cpuMs, allocBytes, longestMs;
        final LongList starts = new LongList();
    }

    /** A task followed on one thread: since when, and since when without a pause. */
    private record Running(String task, long since) { }

    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private Map<Long, Running> running = new HashMap<>();

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        if (!s.threadsKnown) return;
        Map<Long, Running> now = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (ThreadSample t : s.threads) {
            if (t.task == null) continue;
            String key = t.endpointOrGroup();
            Task task = tasks.get(key);
            if (task == null) {
                if (tasks.size() >= MAX_TASKS) continue;
                tasks.put(key, task = new Task());
            }
            if (seen.add(key)) task.samples++;
            if (t.info.isWorking()) task.working++;
            task.cpuMs += t.creditCpuMs;
            if (t.allocBytes > 0) task.allocBytes += t.allocBytes;
            Running was = running.get(t.info.id);
            boolean same = was != null && was.task.equals(key);
            if (!same && task.starts.size() < MAX_STARTS) task.starts.add(s.ts);
            // one stretch of work as long as the thread never paused in between
            Running r = same && t.uninterrupted() ? was : new Running(key, s.ts);
            task.longestMs = Math.max(task.longestMs, s.ts - r.since);
            now.put(t.info.id, r);
        }
        running = now;
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (tasks.isEmpty()) return;
        Table t = Table.of("Scheduled tasks and other named work",
                        "Work that a thread's name gives away without being a request. Samples = samples that caught it; Working = of those, with the thread running or "
                        + "blocked rather than parked. CPU and allocation are credited to the task the thread had at the sample (est.). Longest = the longest it was "
                        + "seen on one thread without that thread pausing. Rhythm = when its starts come at regular intervals.")
                .col("Task", "code").col("Samples", "int").col("Working", "int").col("CPU (est.)", "ms").col("Allocated (est.)", "bytes")
                .col("Longest without a pause", "dur").col("Rhythm", "text")
                .mergeByKey(1, "Samples", Agg.SUM, "Working", Agg.SUM, "CPU (est.)", Agg.SUM, "Allocated (est.)", Agg.SUM, "Longest without a pause", Agg.MAX);
        tasks.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().cpuMs, a.getValue().cpuMs)).forEach(e -> {
            Task k = e.getValue();
            long every = Stats.regularGap(k.starts.toArray(), run.intervalMs(), FullGcCheck.RHYTHM_INTERVALS * run.intervalMs());
            t.row(e.getKey(), k.samples, k.working, k.cpuMs, k.allocBytes > 0 ? k.allocBytes : null, k.longestMs > 0 ? k.longestMs : null,
                    every > 0 ? "about every " + Fmt.dur(every) : "");
        });
        out.table(t);
    }
}
