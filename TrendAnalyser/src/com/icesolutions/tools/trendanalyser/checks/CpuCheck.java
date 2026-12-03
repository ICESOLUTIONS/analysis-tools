package com.icesolutions.tools.trendanalyser.checks;

import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * CPU: the whole JVM process when the file has it, all Java threads, and the application's
 * threads: the thread groups that run application code. Their CPU is counted whether or not a sample caught the
 * thread in application code, since a pool thread between two short requests is idle at most samples. The process
 * minus its Java threads is the CPU of GC and JIT threads and of threads that started and ended between two samples.
 * With the core count, a process that uses (nearly) all cores is reported.
 */
public final class CpuCheck implements Check {
    static final double SATURATED = 0.9;    // share of all cores
    static final long SATURATED_MS = 6 * 60_000L;   // for at least this long without a break

    private static final String APP = Settings.get().appPrefix() + "*";
    static final Kind SATURATION = Kind.problem("cpu-saturated", "CPU saturated");
    static final Kind OTHERS = Kind.problem("cpu-others", "CPU taken by other processes");
    static final Kind PERIODIC = Kind.problem("cpu-periodic", "CPU peaks at regular intervals");
    static final double PEAK_FACTOR = 2.0, PEAK_MIN_PCT = 50;   // a peak: this many times the median, and at least half a core above it
    /** Of all cores when the file says how many there are, and of one core when it does not; the two are never in the same chart or column. */
    public static final Metric APP_CPU = Metric.of("appCpuShare", "Average CPU of the threads that run " + APP + " code (share of all cores)", "pct", 79).notable(5).column("CPU " + APP).byLoad();
    static final Metric APP_CPU_ONE = Metric.of("appCpu", "Average CPU of the threads that run " + APP + " code (100 % = one core)", "pct", 80);
    static final Metric PROCESS_LAST_HOUR = Metric.of("procCpuLast", "CPU of the JVM process in the last hour", "pct", 0).noChart();
    public static final Metric PROCESS_CPU = Metric.of("procCpu", "Average CPU of the JVM process (share of all cores)", "pct", 78).notable(5)
            .column("CPU (machine)").byLoad().lastHour(PROCESS_LAST_HOUR);

    private final DoubleList all = new DoubleList(), app = new DoubleList(), process = new DoubleList(), outside = new DoubleList(), machine = new DoubleList();
    private long othersFrom = -1, othersLongestFrom, othersLongestTo;   // the machine's CPU full while this JVM used little of it
    private double othersMachine, othersProcess;                      // ...summed over the longest such stretch, as shares
    private int othersIntervals, othersLongest;
    private long cpuMs, appCpuMs, wallMs, processMs, processWallMs;
    private long processSinceDump;   // process CPU since the last sample with per-thread CPU; -1 when part of it is unknown
    private int cores = -1, run, longestRun;
    private long runFrom, longestFrom, longestTo;
    /** In the current and in the longest saturated stretch: CPU of the process and of all Java threads (ms), CPU per work, and the lowest live heap share. */
    private Stretch stretch = new Stretch(), longest = new Stretch();
    private String oldName;

    private static final class Stretch {
        long processMs, threadsMs;
        boolean threadsKnown = true;
        double liveShare = Double.NaN, machine = Double.NaN;   // machine: the lowest load of the whole machine in the stretch
        final java.util.Map<String, Long> work = new java.util.HashMap<>();

        /** The part of the CPU outside Java threads (GC, JIT, short-lived threads); NaN when unknown. */
        double outside() { return threadsKnown && processMs > 0 ? Math.max(0, 1 - (double) threadsMs / processMs) : Double.NaN; }
    }
    private boolean hasProcess;
    private final com.icesolutions.tools.trendanalyser.analysis.AppTotals appCpu = new com.icesolutions.tools.trendanalyser.analysis.AppTotals(t -> t.cpuMs);
    private double[] appPct;
    /** Per sample: what the application's threads used most CPU on (endpoint, task or thread group), null when unknown. */
    private final java.util.List<String> topWork = new java.util.ArrayList<>();

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("system"); }

    @Override
    public void onSample(Sample s) {
        if (s.snap.cpuCount > 0) cores = s.snap.cpuCount;
        appCpu.add(s, s.threadDeltasKnown);
        topWork.add(topWork(s));
        // the machine's load since the snapshot before: in the first one of a run, since some earlier moment
        machine.add(s.hasInterval() && s.snap.machineLoad >= 0 ? 100 * s.snap.machineLoad : Double.NaN);
        if (!s.hasInterval()) { all.add(Double.NaN); app.add(Double.NaN); process.add(Double.NaN); outside.add(Double.NaN); return; }
        others(s);
        // per-thread CPU covers the time since the last thread dump (threadDt), the process CPU the time since the last sample
        if (s.threadDeltasKnown) {
            all.add(100.0 * s.cpuMs / s.threadDt);
            app.add(s.threadDt);   // the interval; the CPU is divided by it when the application's groups are known
            cpuMs += s.cpuMs;
            wallMs += s.threadDt;
        } else { all.add(Double.NaN); app.add(Double.NaN); }
        if (processSinceDump >= 0) processSinceDump = s.processCpuMs >= 0 ? processSinceDump + s.processCpuMs : -1;
        outside.add(s.threadDeltasKnown && processSinceDump >= 0 ? 100.0 * Math.max(0, processSinceDump - s.cpuMs) / s.threadDt : Double.NaN);
        if (s.threadsKnown) processSinceDump = 0;
        if (s.processCpuMs >= 0) {
            hasProcess = true;
            process.add(100.0 * s.processCpuMs / s.dt);
            processMs += s.processCpuMs;
            processWallMs += s.dt;
            boolean saturated = cores > 0 && s.processCpuMs >= SATURATED * cores * s.dt;
            if (saturated) {
                if (run++ == 0) { runFrom = s.prev.ts; stretch = new Stretch(); }
                add(stretch, s);
                if (s.ts - runFrom > longestTo - longestFrom) { longestRun = run; longestFrom = runFrom; longestTo = s.ts; longest = stretch; }
            } else run = 0;
        } else {
            process.add(Double.NaN);
            run = 0;
        }
    }

    /** The machine's CPU full in this interval, while this JVM used less than half of it. */
    private void others(Sample s) {
        double load = s.snap.machineLoad, own = cores > 0 && s.processCpuMs >= 0 ? (double) s.processCpuMs / (s.dt * cores) : Double.NaN;
        if (!(load >= SATURATED) || !(own < load / 2)) { othersFrom = -1; return; }
        if (othersFrom < 0) { othersFrom = s.prev.ts; othersIntervals = 0; othersMachine = 0; othersProcess = 0; }
        othersIntervals++;
        othersMachine += load;
        othersProcess += own;
        if (s.ts - othersFrom > othersLongestTo - othersLongestFrom) {
            othersLongestFrom = othersFrom; othersLongestTo = s.ts; othersLongest = othersIntervals;
            othersShare = new double[]{othersMachine / othersIntervals, othersProcess / othersIntervals};
        }
    }

    private double[] othersShare;

    private void add(Stretch st, Sample s) {
        if (oldName == null) oldName = s.snap.oldGenName();
        double live = HeapCheck.liveShare(s.snap, oldName);
        if (!Double.isNaN(live)) st.liveShare = Double.isNaN(st.liveShare) ? live : Math.min(st.liveShare, live);
        st.processMs += s.processCpuMs;
        if (s.snap.machineLoad >= 0) st.machine = Double.isNaN(st.machine) ? s.snap.machineLoad : Math.min(st.machine, s.snap.machineLoad);
        if (s.threadDeltasKnown && s.threadDt == s.dt) st.threadsMs += s.cpuMs;
        else st.threadsKnown = false;
        if (s.threadDeltasKnown) for (com.icesolutions.tools.trendanalyser.analysis.ThreadSample t : s.threads) if (t.creditCpuMs > 0) st.work.merge(t.endpointOrGroup(), t.creditCpuMs, Long::sum);
    }

    @Override
    public void finish(RunInfo info, RunOutput out) {
        appPct = app.toArray();
        double[] cpuOfApp = appCpu.values();
        for (int i = 0; i < appPct.length; i++) if (!Double.isNaN(appPct[i])) { appCpuMs += (long) cpuOfApp[i]; appPct[i] = 100.0 * cpuOfApp[i] / appPct[i]; }
        com.icesolutions.tools.trendanalyser.report.ChartDef chart = cores > 0 ? Charts.CPU : Charts.CPU_ONE_CORE;
        if (hasProcess) {
            out.series(chart, key("procCpuPct"), "Whole JVM process", 3, scaled(process.toArray()));
            out.threadSeries(chart, key("outsideCpuPct"), "Outside Java threads (GC, JIT, short-lived threads)", 4, scaled(outside.toArray()));
        }
        if (cores > 0 && Stats.hasData(machine.toArray())) out.series(chart, "machineCpuPct", "Whole machine (all processes)", 5, machine.toArray());
        out.threadSeries(chart, key("cpuPct"), "All Java threads", 1, scaled(all.toArray()));
        out.threadSeries(chart, key("appCpuPct"), "Threads that run " + APP + " code", 2, scaled(appPct));
        double scale = cores > 0 ? 100.0 / cores : 100.0;
        String of = cores > 0 ? "of all " + cores + " cores" : "of one core";
        Double average = wallMs > 0 ? scale * appCpuMs / wallMs : null;
        out.tile("CPU of " + APP + " threads", average, "pct", wallMs > 0 ? of + "; all threads " + Fmt.pct1(scale * cpuMs / wallMs) : null);
        out.metric(cores > 0 ? APP_CPU : APP_CPU_ONE, average);
        if (hasProcess && processWallMs > 0) {
            double mean = scale * processMs / processWallMs, last = Stats.mean(Stats.lastHour(info.times(), scaled(process.toArray())));
            double box = Stats.mean(machine.toArray());
            out.tile("CPU of the process", mean, "pct", of + (Double.isNaN(last) ? "" : "; last hour " + Fmt.pct1(last)) + (cores > 0 && !Double.isNaN(box) ? "; whole machine " + Fmt.pct1(box) : ""));
            if (cores > 0) {
                out.metric(PROCESS_CPU, mean);
                out.metric(PROCESS_LAST_HOUR, Double.isNaN(last) ? null : last);
            }
        }
        if (longestTo - longestFrom >= SATURATED_MS) out.add(saturated(info));
        if (othersLongestTo - othersLongestFrom >= SATURATED_MS) out.add(Finding.warning(OTHERS, "Other processes kept the CPU busy for " + Fmt.dur(othersLongestTo - othersLongestFrom))
                .fact("When", Fmt.time(othersLongestFrom) + " – " + Fmt.time(othersLongestTo))
                .fact("Whole machine", Fmt.share(othersShare[0]) + " of all " + cores + " cores on average, in " + Fmt.count(othersLongest, "interval") + " in a row")
                .fact("This JVM", Fmt.share(othersShare[1]) + " of them")
                .detail("The machine's CPU was full, and most of it was not this JVM: another process, a backup or virus scan, or another virtual machine on the same host. "
                        + "Requests wait for a core all the same.")
                .action("Find what else ran on the machine at " + Fmt.time(othersLongestFrom) + ": the task manager's or the hypervisor's history, scheduled tasks, backups.")
                .impact("requests waited for a free core")
                .share((double) (othersLongestTo - othersLongestFrom) / Math.max(1, info.end() - info.firstTs()), "of the run")
                .rate(100.0 * (othersLongestTo - othersLongestFrom) / Math.max(1, info.end() - info.firstTs()), "pct")
                .seen(othersLongestFrom, othersLongestTo)
                .evidence(evidence("machineCpuPct", "procCpuPct").sparkline("machineCpuPct").sparkPeak()));
        periodicPeaks(info, out);
    }

    /** CPU series are kept in % of one core, and shown in % of all cores when the file says how many there are. */
    private double[] scaled(double[] v) {
        if (cores <= 0) return v;
        double[] out = new double[v.length];
        for (int i = 0; i < v.length; i++) out[i] = v[i] / cores;
        return out;
    }

    private String key(String series) { return cores > 0 ? series : series + "1"; }

    private Evidence evidence(String... series) {
        return Evidence.series(cores > 0 ? "CPU (share of all " + cores + " cores)" : "CPU (100 % = one core)", "pct", java.util.Arrays.stream(series).map(this::key).toArray(String[]::new));
    }

    private Finding saturated(RunInfo info) {
        double outside = longest.outside();
        java.util.List<java.util.Map.Entry<String, Long>> top = longest.work.entrySet().stream()
                .sorted(java.util.Map.Entry.<String, Long>comparingByValue().reversed()).limit(3).toList();
        java.util.function.ToDoubleFunction<java.util.Map.Entry<String, Long>> share = e -> longest.processMs > 0 ? 100.0 * e.getValue() / longest.processMs : 0;
        boolean gc = outside >= 0.5;
        String span = Fmt.time(longestFrom) + " – " + Fmt.time(longestTo);
        Finding f = Finding.warning(SATURATION, "CPU saturated for " + Fmt.dur(longestTo - longestFrom))
                .fact("When", span)
                .fact("Process CPU", "at least " + Math.round(SATURATED * 100) + " % of all " + cores + " cores in " + Fmt.count(longestRun, "interval") + " in a row")
                .fact("Outside Java threads", Double.isNaN(outside) ? null : Fmt.share(outside) + " of the CPU then (GC, JIT, short-lived threads)")
                .fact("Whole machine", Double.isNaN(longest.machine) ? null : Fmt.share(longest.machine) + " of all cores then")
                .codeLines("Most CPU then (est.)", top.stream().map(e -> e.getKey() + Fmt.f(" (%.0f %%)", share.applyAsDouble(e))).toList())
                .detail("Requests wait for a core, so everything gets slower.")
                .action(gc ? "GC and JIT used " + Fmt.share(outside) + " of the CPU then, not the application: look at the heap and the GC findings of this run."
                        : top.isEmpty() ? "The files have no thread dumps for that time, so what used the CPU is not known; log thread dumps when it happens again."
                        : "Start with " + top.get(0).getKey() + Fmt.f(", which used %.0f %% of the CPU then (est.)", share.applyAsDouble(top.get(0)))
                          + (top.size() > 1 ? Fmt.f(", then %s (%.0f %%).", top.get(1).getKey(), share.applyAsDouble(top.get(1))) : "."))
                .impact("requests waited for a free core")
                .share((double) (longestTo - longestFrom) / Math.max(1, info.end() - info.firstTs()), "of the run")
                .rate(100.0 * (longestTo - longestFrom) / Math.max(1, info.end() - info.firstTs()), "pct")
                .seen(longestFrom, longestTo)
                .evidence(evidence("procCpuPct", "cpuPct", "outsideCpuPct").sparkline(key("procCpuPct")).sparkPeak());
        if (gc && longest.liveShare >= HeapCheck.WORKING_HARD)
            f.partOf("GC and JIT used " + Fmt.share(outside) + " of the CPU while the old generation was at " + Fmt.share(longest.liveShare) + " of its limit or more after GC", HeapCheck.LEAK, HeapCheck.HIGH);
        return f;
    }

    /** What the application's threads used most CPU on in the interval before a sample. */
    private static String topWork(Sample s) {
        if (!s.threadDeltasKnown) return null;
        java.util.Map<String, Long> by = new java.util.HashMap<>();
        for (com.icesolutions.tools.trendanalyser.analysis.ThreadSample t : s.threads) if (t.creditCpuMs > 0 && t.inApp()) by.merge(t.endpointOrGroup(), t.creditCpuMs, Long::sum);
        return by.entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse(null);
    }

    /** CPU peaks of the application's threads that come at regular intervals: scheduled work. */
    private void periodicPeaks(RunInfo info, RunOutput out) {
        double[] v = appPct;
        double median = Stats.median(v);
        if (Double.isNaN(median)) return;
        double level = Math.max(PEAK_FACTOR * median, median + PEAK_MIN_PCT);
        long[] t = info.times();
        com.icesolutions.tools.trendanalyser.util.LongList at = new com.icesolutions.tools.trendanalyser.util.LongList();
        com.icesolutions.tools.trendanalyser.util.Tally work = new com.icesolutions.tools.trendanalyser.util.Tally(1);
        double sum = 0;
        boolean inPeak = false;
        for (int i = 0; i < v.length && i < t.length; i++) {
            boolean peak = !Double.isNaN(v[i]) && v[i] >= level;
            if (peak && !inPeak) { at.add(t[i]); sum += v[i]; if (topWork.get(i) != null) work.add(topWork.get(i), 1); }
            inPeak = peak;
        }
        long every = Stats.regularGap(at.toArray(), info.intervalMs(), FullGcCheck.RHYTHM_INTERVALS * info.intervalMs());
        if (every <= 0) return;
        java.util.List<java.util.Map.Entry<String, long[]>> top = work.sortedBy(0);
        String what = top.isEmpty() ? null : top.get(0).getKey();
        out.add(Finding.info(PERIODIC, "CPU peaks about every " + Fmt.dur(every) + (what == null ? "" : ", mostly in " + what))
                .fact("Peaks", at.size() + ", about every " + Fmt.dur(every))
                .fact("Height", Fmt.f("%.0f %% of a core on average at a peak, %.0f %% normally", sum / at.size(), median))
                .codeLines("Most CPU at the peaks", top.stream().limit(3).map(e -> e.getKey() + " (in " + e.getValue()[0] + " of " + at.size() + ")").toList())
                .detail("Something runs on a schedule and takes this much CPU each time. That is fine when it is meant to; it matters when the peaks "
                        + "fall into busy hours, or grow.")
                .action(what == null ? "Find the scheduled work behind the peaks in the task table."
                        : "Check whether " + what + " needs to run this often and at these times.")
                .rate(sum / at.size(), "pct")
                .needs("threads")
                .evidence(evidence("appCpuPct", "cpuPct").sparkPeak())
                .about(what == null ? "" : what));
    }
}
