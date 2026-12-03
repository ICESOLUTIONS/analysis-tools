package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.icesolutions.tools.leanconnectiontrendanalyser.SeriesStats.Accel;
import com.icesolutions.tools.leanconnectiontrendanalyser.SeriesStats.LoadTrend;
import com.icesolutions.tools.leanconnectiontrendanalyser.SeriesStats.Step;
import com.icesolutions.tools.leanconnectiontrendanalyser.SeriesStats.Trend;

/** Growth, load time and sudden changes per series, and the findings worth pointing out. */
final class Analysis {
    static final long DAY = 1440;
    static final double MONTH = 30.44;
    static final long MiB = 1L << 20;

    /** A trend needs this many points, spread over at least TREND_MIN_DAYS. */
    static final int TREND_MIN_POINTS = 4;
    static final int TREND_MIN_DAYS = 14;
    static final int LOAD_MIN_POINTS = 5;
    /** A sudden change: at least a quarter, and at least this much. */
    static final double STEP_SHARE = 0.25;
    static final long STEP_MIN_BYTES = MiB;
    static final long STEP_MIN_OBJECTS = 100;

    record Finding(String kind, boolean warn, String site, String table, String text, double rank) {}

    record Change(String site, long fromT, long toT, boolean warn, List<Item> items) {
        record Item(String table, Step step) {}
    }

    final Dataset ds;
    final int windowDays;
    final List<Finding> findings = new ArrayList<>();
    final List<Change> changes = new ArrayList<>();

    private Analysis(Dataset ds, int windowDays) {
        this.ds = ds;
        this.windowDays = windowDays;
    }

    static Analysis run(Dataset ds, int windowDays) {
        Analysis a = new Analysis(ds, windowDays);
        for (Series s : ds.series) s.st = a.analyse(s, ds.lastFullT);
        ds.total.st = ds.total.n > 0 ? a.analyse(ds.total, ds.lastFullT) : new SeriesStats();
        for (Series s : ds.series) { // a table is present when it was in its site's latest snapshot
            if (s.isTable()) s.st.present = s.st.lastT >= ds.site(s.site).st.lastT;
        }
        a.growth();
        a.acceleration();
        a.load();
        a.objectSize();
        a.changes();
        a.structure();
        return a;
    }

    // ------------------------------------------------------------------ per series

    SeriesStats analyse(Series s, long lastFullT) {
        SeriesStats st = new SeriesStats();
        int n = s.n;
        st.n = n;
        st.firstT = s.t[0];
        st.lastT = s.t[n - 1];
        st.objects = s.obj[n - 1];
        st.size = s.size[n - 1];
        st.present = st.lastT >= lastFullT;
        st.loadMs = recentLoad(s);
        st.steps = steps(s);

        long winFrom = st.lastT - windowDays * DAY;
        int wi = indexFrom(s, winFrom);
        st.winT = s.t[wi];
        st.winObjects = s.obj[wi];
        st.winSize = s.size[wi];

        long lastStep = Long.MIN_VALUE;
        for (Step p : st.steps) lastStep = Math.max(lastStep, p.toT());
        int si = indexFrom(s, Math.max(winFrom, lastStep));
        st.trend = trend(s, si, n);

        int ai = wi;
        while (ai < n && s.obj[ai] <= 0) ai++;
        if (ai < n - 1 && s.obj[n - 1] > 0) {
            st.aoT = s.t[ai];
            st.aoFrom = (double) s.size[ai] / s.obj[ai];
            st.aoTo = (double) s.size[n - 1] / s.obj[n - 1];
        }
        if (s.hasLoad) {
            st.loadTrend = loadTrend(s, si, n);
            if (!Double.isNaN(st.loadMs) && st.size >= 64 * 1024) st.msPerMiB = st.loadMs / ((double) st.size / MiB);
        }
        st.accel = accel(s, Math.max(lastStep, st.lastT - 150 * DAY));
        return st;
    }

    static int indexFrom(Series s, long t) {
        int i = 0;
        while (i < s.n - 1 && s.t[i] < t) i++;
        return i;
    }

    static double recentLoad(Series s) {
        double[] v = new double[5];
        int c = 0;
        long from = s.t[s.n - 1] - 30 * DAY;
        for (int i = s.n - 1; i >= 0 && c < v.length && s.t[i] >= from; i--) if (!Double.isNaN(s.load[i])) v[c++] = s.load[i];
        return Stats.median(v, c);
    }

    static List<Step> steps(Series s) {
        int n = s.n;
        if (n < 2) return List.of();
        double noiseSize = 0, noiseObj = 0;
        if (n >= 10) { // a series that always moves a lot needs a bigger jump to count
            double[] ds = new double[n - 1], dob = new double[n - 1];
            for (int i = 1; i < n; i++) {
                ds[i - 1] = Math.abs(s.size[i] - s.size[i - 1]);
                dob[i - 1] = Math.abs(s.obj[i] - s.obj[i - 1]);
            }
            noiseSize = 6 * Stats.median(ds, n - 1);
            noiseObj = 6 * Stats.median(dob, n - 1);
        }
        List<Step> out = new ArrayList<>();
        for (int i = 1; i < n; i++) {
            long dz = s.size[i] - s.size[i - 1], dob = s.obj[i] - s.obj[i - 1];
            boolean bz = Math.abs(dz) >= STEP_MIN_BYTES && rel(dz, s.size[i - 1]) >= STEP_SHARE && Math.abs(dz) >= noiseSize;
            boolean bo = Math.abs(dob) >= STEP_MIN_OBJECTS && rel(dob, s.obj[i - 1]) >= STEP_SHARE && Math.abs(dob) >= noiseObj;
            if (bz || bo) out.add(new Step(s.t[i - 1], s.t[i], s.obj[i - 1], s.obj[i], s.size[i - 1], s.size[i]));
        }
        return out;
    }

    private static double rel(long d, long prev) {
        return prev <= 0 ? Double.POSITIVE_INFINITY : Math.abs((double) d) / prev;
    }

    static Trend trend(Series s, int from, int to) {
        int m = to - from;
        if (m < TREND_MIN_POINTS || s.t[to - 1] - s.t[from] < TREND_MIN_DAYS * DAY) return null;
        double[] x = new double[m], ys = new double[m], yo = new double[m];
        for (int k = 0; k < m; k++) {
            x[k] = (s.t[from + k] - s.t[from]) / (double) DAY;
            ys[k] = s.size[from + k];
            yo[k] = s.obj[from + k];
        }
        double perDay = Stats.theilSen(x, ys, m);
        double objPerDay = Stats.theilSen(x, yo, m);
        long size = s.size[to - 1];
        double pct = size > 0 ? perDay * MONTH / size : Double.NaN;
        return new Trend(s.t[from], m, perDay * MONTH, objPerDay * MONTH, pct, Math.max(0, size + perDay * 365));
    }

    static LoadTrend loadTrend(Series s, int from, int to) {
        double[] x = new double[to - from], y = new double[to - from], z = new double[to - from];
        int c = 0;
        for (int i = from; i < to; i++) {
            if (Double.isNaN(s.load[i])) continue;
            x[c] = (s.t[i] - s.t[from]) / (double) DAY;
            y[c] = s.load[i];
            z[c] = s.size[i];
            c++;
        }
        if (c < LOAD_MIN_POINTS || x[c - 1] - x[0] < TREND_MIN_DAYS) return null;
        double perMonth = Stats.theilSen(x, y, c) * MONTH;
        double typical = Stats.median(y, c);
        double sizeTypical = Stats.median(z, c);
        double sizePct = sizeTypical > 0 ? Stats.theilSen(x, z, c) * MONTH / sizeTypical : Double.NaN;
        return new LoadTrend(perMonth, typical > 0 ? perMonth / typical : Double.NaN, typical, sizePct);
    }

    /** Growth in the last 30 days against the months before it, when it has at least doubled. */
    static Accel accel(Series s, long from) {
        long split = s.t[s.n - 1] - 30 * DAY;
        int b0 = indexFrom(s, from), r0 = indexFrom(s, split);
        if (s.t[b0] < from || r0 <= b0) return null;
        Trend before = trend(s, b0, r0), recent = trend(s, r0, s.n);
        if (before == null || recent == null || s.t[r0 - 1] - s.t[b0] < 30 * DAY) return null;
        double r = recent.sizePerMonth(), b = before.sizePerMonth();
        if (r >= MiB && r >= 2 * Math.max(b, MiB / 2.0)) return new Accel(r, b);
        return null;
    }

    // ------------------------------------------------------------------ findings

    private List<Series> tables() {
        return ds.series.stream().filter(Series::isTable).toList();
    }

    void growth() {
        for (Series s : tables()) {
            Trend tr = s.st.trend;
            if (tr == null || !s.st.present) continue;
            boolean big = tr.sizePerMonth() >= MiB;
            boolean fast = tr.sizePerMonth() >= MiB / 4.0 && tr.pctPerMonth() >= 0.05 && s.st.size >= MiB;
            if (!big && !fast) continue;
            boolean warn = (tr.pctPerMonth() >= 0.10 && tr.sizePerMonth() >= 10 * MiB)
                    || (tr.proj12() >= 2 * s.st.size && s.st.size >= 10 * MiB);
            String text = Fmt.bytesSigned(tr.sizePerMonth()) + "/month (" + Fmt.pct(tr.pctPerMonth()) + "/month); "
                    + Fmt.bytes(s.st.size) + " now, " + Fmt.bytes(tr.proj12()) + " in 12 months at this rate";
            findings.add(new Finding("growth", warn, s.site, s.table, text, tr.sizePerMonth()));
        }
    }

    void acceleration() {
        for (Series s : tables()) {
            Accel ac = s.st.accel;
            if (ac == null || !s.st.present) continue;
            boolean warn = ac.recent() >= 10 * MiB && ac.recent() >= 4 * Math.max(ac.before(), MiB / 2.0);
            String text = Fmt.bytesSigned(ac.recent()) + "/month in the last 30 days, "
                    + Fmt.bytesSigned(ac.before()) + "/month before that";
            findings.add(new Finding("accel", warn, s.site, s.table, text, ac.recent() - ac.before()));
        }
    }

    void load() {
        for (Series s : tables()) {
            LoadTrend lt = s.st.loadTrend;
            if (lt == null || !s.st.present) continue;
            if (lt.pctPerMonth() < 0.10 || lt.perMonth() < 20 || lt.typical() < 100) continue;
            boolean slowerPerMb = Double.isNaN(lt.sizePctPerMonth()) || lt.pctPerMonth() - lt.sizePctPerMonth() >= 0.10;
            boolean warn = (slowerPerMb && lt.typical() >= 500) || (lt.typical() >= 1000 && lt.pctPerMonth() >= 0.20);
            String text = "load time " + Fmt.msSigned(lt.perMonth()) + "/month (" + Fmt.pct(lt.pctPerMonth())
                    + "/month), " + Fmt.ms(lt.typical()) + " now; size "
                    + (Double.isNaN(lt.sizePctPerMonth()) ? "–" : Fmt.pct(lt.sizePctPerMonth()) + "/month")
                    + (slowerPerMb ? ", so each MB takes longer to load" : "");
            findings.add(new Finding("load", warn, s.site, s.table, text, lt.perMonth()));
        }
    }

    void objectSize() {
        for (Series s : tables()) {
            SeriesStats st = s.st;
            if (Double.isNaN(st.aoFrom) || st.aoFrom <= 0 || !st.present) continue;
            double ratio = st.aoTo / st.aoFrom;
            if (ratio < 1.5 || st.objects < 50 || st.size < MiB) continue;
            int i = indexFrom(s, st.aoT);
            boolean warn = ratio >= 2 && st.size >= 10 * MiB;
            String text = "average object " + Fmt.bytes(st.aoFrom) + " → " + Fmt.bytes(st.aoTo) + " since "
                    + Fmt.date(st.aoT) + " (" + Fmt.num(s.obj[i]) + " → " + Fmt.num(st.objects) + " objects, "
                    + Fmt.bytes(s.size[i]) + " → " + Fmt.bytes(st.size) + ")";
            findings.add(new Finding("objsize", warn, s.site, s.table, text, ratio * Math.log(st.size)));
        }
    }

    void changes() {
        Map<String, List<Change.Item>> groups = new TreeMap<>();
        for (Series s : tables()) {
            for (Step p : s.st.steps) {
                String key = s.site + '\u0001' + p.fromT() + '\u0001' + p.toT();
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new Change.Item(s.table, p));
            }
        }
        for (var e : groups.entrySet()) {
            String[] k = e.getKey().split("\u0001");
            List<Change.Item> items = new ArrayList<>(e.getValue());
            items.sort(Comparator.comparingDouble((Change.Item it) -> -Math.abs(it.step().sizeTo() - it.step().sizeFrom()))
                    .thenComparingDouble(it -> -Math.abs(it.step().objTo() - it.step().objFrom())));
            boolean warn = items.stream().anyMatch(it -> dropped(it.step()));
            Change c = new Change(k[0], Long.parseLong(k[1]), Long.parseLong(k[2]), warn, items);
            changes.add(c);
            StringBuilder text = new StringBuilder(span(c.fromT(), c.toT())).append(": ");
            for (int i = 0; i < Math.min(3, items.size()); i++) {
                if (i > 0) text.append("; ");
                text.append(items.get(i).table()).append(' ').append(describe(items.get(i).step()));
            }
            if (items.size() > 3) text.append("; and ").append(items.size() - 3).append(items.size() == 4 ? " more table" : " more tables");
            if (warn) text.append(". Was this a planned clean-up?");
            double moved = items.stream().mapToDouble(it -> Math.abs(it.step().sizeTo() - it.step().sizeFrom())
                    + 1024.0 * Math.abs(it.step().objTo() - it.step().objFrom())).sum();
            String table = items.size() == 1 ? items.get(0).table() : "";
            findings.add(new Finding("change", warn, c.site(), table, text.toString(), moved));
        }
        changes.sort(Comparator.comparingLong(Change::toT).reversed().thenComparing(Change::site));
    }

    /** Half or more of a sizeable table gone at once. */
    static boolean dropped(Step p) {
        return (p.objFrom() >= 1000 && p.objTo() <= p.objFrom() / 2) || (p.sizeFrom() >= 10 * MiB && p.sizeTo() <= p.sizeFrom() / 2);
    }

    static String describe(Step p) {
        StringBuilder b = new StringBuilder();
        if (p.objFrom() != p.objTo()) {
            b.append(Fmt.num(p.objFrom())).append(" → ").append(Fmt.num(p.objTo())).append(" objects");
            if (p.objFrom() > 0) b.append(" (").append(Fmt.pct((double) (p.objTo() - p.objFrom()) / p.objFrom())).append(')');
        }
        if (p.sizeFrom() != p.sizeTo()) {
            if (b.length() > 0) b.append(", ");
            b.append(Fmt.bytes(p.sizeFrom())).append(" → ").append(Fmt.bytes(p.sizeTo()));
            if (p.sizeFrom() > 0) b.append(" (").append(Fmt.pct((double) (p.sizeTo() - p.sizeFrom()) / p.sizeFrom())).append(')');
        }
        return b.toString();
    }

    static String span(long from, long to) {
        return "between " + Fmt.date(from) + " and " + Fmt.date(to);
    }

    void structure() {
        Map<String, List<String>> added = new LinkedHashMap<>(), removed = new LinkedHashMap<>();
        for (Series site : ds.sites.values()) {
            SeriesStats st = site.st;
            if (st.firstT > ds.firstFullT) {
                findings.add(new Finding("structure", false, site.site, "", "new site, first seen " + Fmt.date(st.firstT)
                        + " (" + Fmt.bytes(st.size) + " now)", st.firstT));
            }
            if (!st.present) {
                findings.add(new Finding("structure", true, site.site, "", "not in the snapshots since "
                        + Fmt.date(st.lastT) + " (had " + Fmt.bytes(st.size) + ")", st.lastT));
            }
        }
        for (Series s : tables()) {
            Series site = ds.site(s.site);
            if (!site.st.present) continue;
            if (s.st.firstT > site.st.firstT) added.computeIfAbsent(s.site, k -> new ArrayList<>()).add(s.table + " (" + Fmt.date(s.st.firstT) + ")");
            if (!s.st.present) removed.computeIfAbsent(s.site, k -> new ArrayList<>()).add(s.table + " (last " + Fmt.date(s.st.lastT) + ")");
        }
        for (Series site : ds.sites.values()) {
            List<String> a = added.get(site.site), r = removed.get(site.site);
            if (a == null && r == null) continue;
            StringBuilder b = new StringBuilder();
            if (a != null) b.append(a.size() == 1 ? "new table " : "new tables ").append(String.join(", ", a));
            if (r != null) b.append(b.length() > 0 ? "; " : "").append(r.size() == 1 ? "table gone: " : "tables gone: ").append(String.join(", ", r));
            findings.add(new Finding("structure", false, site.site, "", b.toString(), 0));
        }
    }
}
