package com.icesolutions.tools.trendanalyser.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One &lt;info&gt; element of a trend file: the state of the JVM at one moment. Missing numbers are -1. */
public final class Snapshot {
    public long ts = -1;            // epoch ms of the &lt;date&gt; element, plus clockBack
    /** How far the clock was set back earlier in the run, ms: added to the times, so they keep rising. */
    public long clockBack;
    public long uptime = -1;        // ms since the JVM started
    public int threadCount = -1, daemons = -1;
    /** Most threads alive at once since the JVM started. */
    public int peakThreads = -1;
    /** Threads started since the JVM started (&lt;summary created&gt;). */
    public long threadsCreated = -1;
    /** How long taking this snapshot took, ns (&lt;info time&gt;). */
    public long snapshotNanos = -1;
    /** From &lt;system&gt;: processor count, CPU used by the whole JVM process (ns, since start), process id, VM, max heap. */
    public int cpuCount = -1;
    public long processCpuNs = -1, pid = -1, maxMemory = -1;
    public String vm;
    /** Version and build of the application (&lt;version version build&gt; in &lt;system&gt;), null when the file does not have it. */
    public String appVersion;
    /** Classes loaded now, loaded since start, unloaded since start; JIT compilation time since start (ms). */
    public long classesLoaded = -1, classesTotal = -1, classesUnloaded = -1, jitMs = -1;
    /** True when the writer logs the monitors each thread holds (&lt;holds&gt;), so a waiter's claimed owner can be checked. */
    public boolean holdsLogged;
    /**
     * Which top-level blocks this snapshot has. The writer can leave blocks out, for a whole set of files or for a
     * while; numbers from a missing block are unknown, not zero.
     */
    public boolean threadsLogged, memoryLogged, serverLogged, systemLogged;
    /**
     * A class histogram was written with this snapshot (&lt;histogram&gt;). A live one ({@code live="true"}) runs a
     * full GC of its own, which shows in the GC counters and is not a problem of the application.
     */
    public boolean histogram, histogramLive;
    /** How long taking the histogram took, ms; -1 when not in the file. */
    public long histogramTookMs = -1;
    public long heapUsed = -1, heapCommitted = -1, heapMax = -1, nonHeapUsed = -1;
    public final List<ThreadInfo> threads = new ArrayList<>();
    /** Application frames with line numbers in any thread, the trend writer's included. */
    public final java.util.Set<String> appFrames = new java.util.HashSet<>();
    public final List<ServiceInfo> services = new ArrayList<>();
    public final Map<String, PoolInfo> pools = new LinkedHashMap<>();
    /** Garbage collector name -> {collection count, total time ms}, both counted since JVM start. */
    public final Map<String, long[]> gcs = new LinkedHashMap<>();
    /**
     * Garbage collector name -> {bytes in the old generation before, after} its last collection; empty when not in the
     * file. Exact for that one collection: after a full GC, "after" is the live data then.
     */
    public final Map<String, long[]> lastGcOld = new LinkedHashMap<>();
    /** Bytes allocated by all threads since the JVM started, ended threads too; -1 when not in the file. */
    public long allocatedTotal = -1;
    /** The application's object and connection pools; empty when not in the file. */
    public final List<ObjectPoolInfo> objectPools = new ArrayList<>();
    /** Bytes in direct buffers (outside the heap); -1 when not in the file. */
    public long directBytes = -1;
    /** CPU load of the whole machine, all processes, 0–1, since the snapshot before; -1 when not in the file. */
    public double machineLoad = -1;
    /** Garbage collector name -> how long its last collection took, ms; empty when not in the file. */
    public final Map<String, Long> lastGcMs = new LinkedHashMap<>();

    /** Collectors that stop the application completely (G1 "Old Generation", Serial/Parallel "MarkSweep", ...); concurrent ones are not. */
    private static final java.util.regex.Pattern FULL_GC = java.util.regex.Pattern.compile("(?i)old generation|marksweep|mark sweep|full|tenured|major");

    /** True for a collector whose collections are full (stop-the-world, whole heap) GCs. */
    public static boolean isFullGc(String collector) { return FULL_GC.matcher(collector).find() && !collector.contains("Concurrent"); }

    /**
     * GC counters since the JVM started, summed over the collectors: {all GC time ms, full GCs, full GC time ms};
     * null when the snapshot has no GC data. They are cumulative, so totals over a run are the last minus the first.
     */
    public long[] gcTotals() {
        if (gcs.isEmpty()) return null;
        long[] t = new long[3];
        gcs.forEach((name, c) -> { t[0] += c[1]; if (isFullGc(name)) { t[1] += c[0]; t[2] += c[1]; } });
        return t;
    }

    /** How long the JVM ran between two snapshots, ms: by its uptime when known, because the clock may have been set. */
    public static long between(Snapshot a, Snapshot b) { return a.uptime >= 0 && b.uptime >= a.uptime ? b.uptime - a.uptime : b.ts - a.ts; }

    /** The old generation heap pool ("G1 Old Gen", "Tenured Gen", ...), null when the GC has none. */
    public String oldGenName() { return poolName(OLD_GEN, "HEAP"); }

    private static final String OLD_GEN = "(?i).*(old|tenured).*";

    /** True for the name of an old generation pool. */
    public static boolean isOldGen(String pool) { return pool != null && pool.matches(OLD_GEN); }

    public String metaspaceName() { return poolName("(?i)metaspace", null); }

    /** Bytes used in a pool right after the last GC (&lt;usage&gt;), -1 when unknown. What survives GC, so the base of leak trends. */
    public long poolAfterGc(String name) {
        PoolInfo p = name == null ? null : pools.get(name);
        return p == null ? -1 : p.afterGc;
    }

    /** Bytes used in a pool now; for files without &lt;current&gt;, the peak of a non-heap pool (see {@link PoolInfo#now()}). */
    public long poolNow(String name) {
        PoolInfo p = name == null ? null : pools.get(name);
        return p == null ? -1 : p.now();
    }

    /** True when the pool's "now" value is really its peak (an older file without &lt;current&gt;). */
    public boolean poolNowIsPeak(String name) {
        PoolInfo p = name == null ? null : pools.get(name);
        return p != null && p.current < 0 && p.peak >= 0;
    }

    /** Bytes used by all code cache pools together now, -1 when unknown. */
    public long codeCacheUsed() {
        long sum = 0;
        boolean any = false;
        for (PoolInfo p : pools.values())
            if ((p.name.startsWith("CodeHeap") || p.name.startsWith("Code Cache")) && p.now() >= 0) { sum += p.now(); any = true; }
        return any ? sum : -1;
    }

    private String poolName(String regex, String type) {
        for (PoolInfo p : pools.values())
            if (p.name.matches(regex) && (type == null || type.equals(p.type))) return p.name;
        return null;
    }
}
