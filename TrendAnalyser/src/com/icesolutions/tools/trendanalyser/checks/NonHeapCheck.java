package com.icesolutions.tools.trendanalyser.checks;

import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.report.ChartDef;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.Stats;

/**
 * Memory outside the heap, and classes. Metaspace holds class definitions: it grows when classes are loaded and
 * shrinks when they are unloaded, so Metaspace and loaded classes that keep growing point at class-loader leaks.
 * Older files have no current Metaspace size, only its peak, which never goes down. Direct buffers (NIO, network and
 * compression libraries) are also outside the heap: when they keep growing, the process grows while the heap looks fine.
 */
public final class NonHeapCheck implements Check {
    static final double MIN_GROWTH_PER_HOUR = Fmt.MB;
    static final double MIN_GROWTH = 20 * Fmt.MB;
    static final double MIN_CLASSES_PER_HOUR = 100, MIN_CLASSES = 1000;

    static final Kind METASPACE = Kind.problem("metaspace", "Metaspace growth");
    static final Kind CLASSES = Kind.problem("class-growth", "Loaded classes keep growing");
    static final Kind DIRECT = Kind.problem("direct-growth", "Direct buffers keep growing");
    static final Kind POOL_FULL = Kind.problem("pool-full", "Memory pool nearly full");
    static final double NEARLY_FULL = 0.9;   // used share of a non-heap pool's maximum
    public static final Metric META_END = Metric.of("metaEnd", "Metaspace at end of run", "bytes", 45);
    public static final Metric CLASSES_END = Metric.of("classesEnd", "Loaded classes at end of run", "int", 46).column("Classes").noChart();
    static final ChartDef CLASS_CHART = new ChartDef("classes", ChartDef.MEMORY, "Classes", "int", 25);

    private final DoubleList nonHeap = new DoubleList(), meta = new DoubleList(), code = new DoubleList(), direct = new DoubleList();
    private boolean hasDirect;
    private final DoubleList loaded = new DoubleList(), unloaded = new DoubleList();
    private String metaName;
    private boolean metaIsPeak, hasClasses;
    /** Non-heap pools that have a maximum (code cache segments, compressed class space, a capped Metaspace): used now, maximum. */
    private final java.util.Map<String, long[]> limited = new java.util.LinkedHashMap<>();

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("memory"); }

    @Override
    public void onSample(Sample s) {
        Snapshot snap = s.snap;
        if (metaName == null) metaName = snap.metaspaceName();
        nonHeap.add(snap.nonHeapUsed);
        meta.add(snap.poolNow(metaName));
        if (snap.poolNowIsPeak(metaName)) metaIsPeak = true;
        code.add(snap.codeCacheUsed());
        direct.add(snap.directBytes);
        if (snap.directBytes >= 0) hasDirect = true;
        loaded.add(snap.classesLoaded);
        unloaded.add(snap.classesUnloaded);
        if (snap.classesLoaded >= 0) hasClasses = true;
        for (com.icesolutions.tools.trendanalyser.model.PoolInfo p : snap.pools.values())
            if (!"HEAP".equals(p.type) && p.max > 0 && p.now() >= 0) limited.put(p.name, new long[]{p.now(), p.max});
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        double[] metaspace = meta.toArray(), classes = loaded.toArray(), gone = unloaded.toArray();
        out.series(Charts.NON_HEAP, "nonHeap", "Non-heap used", 1, nonHeap.toArray());
        out.series(Charts.NON_HEAP, "meta", metaIsPeak ? "Metaspace (peak: never goes down)" : "Metaspace", 2, metaspace);
        out.series(Charts.NON_HEAP, "code", "Code cache", 3, code.toArray());
        double[] buffers = direct.toArray();
        if (hasDirect) out.series(Charts.NON_HEAP, "direct", "Direct buffers", 4, buffers);
        out.metric(META_END, Stats.last(metaspace));
        if (hasClasses) {
            out.series(CLASS_CHART, "classes", "Loaded classes", 1, classes);
            out.series(CLASS_CHART, "unloaded", "Unloaded since start", 2, gone);
            out.metric(CLASSES_END, Stats.last(classes));
        }
        limited.forEach((name, v) -> {
            if (v[0] < NEARLY_FULL * v[1]) return;
            boolean code = name.startsWith("CodeHeap") || name.startsWith("Code Cache");
            out.add(Finding.warning(POOL_FULL, name + " nearly full (" + Fmt.share((double) v[0] / v[1]) + ")")
                    .fact("Pool", name)
                    .fact("Used", Fmt.bytes(v[0]) + " of " + Fmt.bytes(v[1]) + (metaIsPeak ? " (highest value so far)" : " at the last sample"))
                    .detail(code ? "This is where compiled code lives. When a segment is full the JIT compiler stops compiling, and code that would have been "
                                    + "compiled runs interpreted: everything gets slower without anything else changing."
                                 : "Class data lives here. When it is full, loading a class fails with an OutOfMemoryError although the heap has room.")
                    .action(code ? "Give the code cache more room (-XX:ReservedCodeCacheSize) and check the log for “CodeCache is full”."
                                 : "Raise the limit (-XX:CompressedClassSpaceSize or -XX:MaxMetaspaceSize) and find what keeps loading classes.")
                    .impact(code ? "the JIT compiler stops when it is full" : "class loading fails when it is full")
                    .rate(100.0 * v[0] / v[1], "pct")
                    .about(name));
        });
        if (!run.longEnoughForTrends()) return;

        Growth m = growth(run, metaspace);
        Growth c = hasClasses ? growth(run, classes) : null;
        String classFacts = c == null ? null : Fmt.f("%,.0f → %,.0f after warm-up", c.from, c.to)
                + (Stats.hasData(gone) ? Fmt.f(", %,.0f unloaded since start", Stats.last(gone)) : "");
        if (m != null && m.fit.slope() > MIN_GROWTH_PER_HOUR && m.fit.r2() >= 0.7 && m.to - m.from >= MIN_GROWTH) {
            Finding f = Finding.warning(METASPACE, "Metaspace keeps growing (" + Fmt.bytes(m.fit.slope()) + "/h)")
                    .fact("Metaspace", Fmt.bytes(m.from) + " → " + Fmt.bytes(m.to) + " after warm-up" + (metaIsPeak ? " (peak values)" : ""))
                    .fact("Growth", Fmt.bytes(m.fit.slope()) + " per hour (R² " + Fmt.f("%.2f", m.fit.r2()) + ")");
            if (classFacts != null) f.fact("Loaded classes", classFacts);
            out.add(f.detail("Steady growth usually means classes are being generated or class loaders are not released "
                            + "(redeploys, proxies, scripting, reflection).")
                    .action("Find which class loaders grow: jcmd <pid> VM.classloader_stats, twice, some hours apart.")
                    .rate(m.fit.slope() / Fmt.MB, "MB/h")
                    .evidence(Evidence.series("Metaspace", "bytes", "meta")));
        }
        Growth d = hasDirect ? growth(run, buffers) : null;
        if (d != null && d.fit.slope() > MIN_GROWTH_PER_HOUR && d.fit.r2() >= 0.7 && d.to - d.from >= MIN_GROWTH)
            out.add(Finding.warning(DIRECT, "Direct buffers keep growing (" + Fmt.bytes(d.fit.slope()) + "/h)")
                    .fact("Direct buffers", Fmt.bytes(d.from) + " → " + Fmt.bytes(d.to) + " after warm-up")
                    .fact("Growth", Fmt.bytes(d.fit.slope()) + " per hour (R² " + Fmt.f("%.2f", d.fit.r2()) + ")")
                    .detail("Direct buffers live outside the heap: NIO, network and compression libraries use them. When they keep growing, the process "
                            + "grows while the heap looks fine, until the limit (-XX:MaxDirectMemorySize, by default the heap's maximum) gives an OutOfMemoryError.")
                    .action("Find what holds the buffers: a pool or cache of ByteBuffers that only grows, or buffers that are never released. "
                            + "jcmd <pid> VM.native_memory summary (with -XX:NativeMemoryTracking=summary) shows the growth outside the heap.")
                    .rate(d.fit.slope() / Fmt.MB, "MB/h")
                    .evidence(Evidence.series("Direct buffers", "bytes", "direct")));
        if (c != null && c.fit.slope() > MIN_CLASSES_PER_HOUR && c.fit.r2() >= 0.7 && c.to - c.from >= MIN_CLASSES)
            out.add(Finding.warning(CLASSES, Fmt.f("Loaded classes keep growing (+%,.0f per hour)", c.fit.slope()))
                    .fact("Loaded classes", classFacts)
                    .fact("Growth", Fmt.f("%,.0f per hour (R² %.2f)", c.fit.slope(), c.fit.r2()))
                    .detail("Classes are loaded all the time and few are unloaded: generated classes (proxies, scripts, "
                            + "serializers) or class loaders that are kept alive. Metaspace follows.")
                    .action("Find which class loaders grow: jcmd <pid> VM.classloader_stats, twice, some hours apart.")
                    .rate(c.fit.slope(), "classes/h")
                    .needs("system")
                    .evidence(Evidence.series("Classes", "int", "classes", "unloaded").sparkline("classes")));
    }

    private record Growth(Stats.Fit fit, double from, double to) { }

    /** Linear fit after warm-up; null with too few points. */
    private static Growth growth(RunInfo run, double[] values) {
        if (!Stats.hasData(values)) return null;
        List<double[]> pts = Stats.after(run.times(), values, run.trendsFrom());
        if (pts.size() < 6) return null;
        return Stats.rises(pts) ? new Growth(Stats.fit(pts, run.firstTs()), pts.get(0)[1], pts.get(pts.size() - 1)[1]) : null;
    }
}
