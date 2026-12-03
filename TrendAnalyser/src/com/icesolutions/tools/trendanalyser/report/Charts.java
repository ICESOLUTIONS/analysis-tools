package com.icesolutions.tools.trendanalyser.report;

import com.icesolutions.tools.trendanalyser.Settings;

/** The charts of the report. Several checks may add series to the same chart. */
public final class Charts {
    private Charts() { }

    public static final ChartDef HEAP = new ChartDef("heap", ChartDef.MEMORY, "Heap", "bytes", 10);
    public static final ChartDef NON_HEAP = new ChartDef("non-heap", ChartDef.MEMORY, "Non-heap memory", "bytes", 20);
    public static final ChartDef GC_TIME = new ChartDef("gc-time", ChartDef.MEMORY, "Time spent in GC (share of wall time)", "pct", 30);
    public static final ChartDef THREADS = new ChartDef("threads", ChartDef.THREADS, "Threads", "int", 110);
    public static final ChartDef APP_STATES = new ChartDef("app-states", ChartDef.THREADS,
            "Application threads (" + Settings.get().appPrefix() + "*) by state", "int", 120);
    public static final ChartDef CPU = new ChartDef("cpu", ChartDef.THREADS, "CPU (share of all cores)", "pct", 130);
    /** For files that do not say how many cores there are. */
    public static final ChartDef CPU_ONE_CORE = new ChartDef("cpu1", ChartDef.THREADS, "CPU (100 % = one core)", "pct", 131);

    /** Charts in "Run by run" that several metrics share (see {@link Metric#chartWith}). */
    public static final String RUN_UPTIME = "Uptime and the gap before each run";
    public static final String RUN_HEAP = "Live heap per run (after GC): after warm-up → at the end";
    public static final String RUN_REQUESTS = "Peak requests in flight and busy web server threads";

    /** One chart per server thread pool. */
    public static ChartDef pool(String name) { return new ChartDef("pool:" + name, ChartDef.THREADS, name + " thread pool", "int", 200); }
}
