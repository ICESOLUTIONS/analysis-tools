package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.icesolutions.tools.leanconnectiontrendanalyser.SeriesStats.Step;

/** Writes the self-contained HTML page: the template, its script and style, and the data as JSON. */
final class Report {
    static final int TOP_SITES = 8;

    private Report() {}

    static void write(Path out, Dataset ds, Analysis an, List<Path> files, List<String> warnings) throws IOException {
        String html = render(ds, an, files, warnings);
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(out, html, StandardCharsets.UTF_8);
    }

    static String render(Dataset ds, Analysis an, List<Path> files, List<String> warnings) throws IOException {
        String json = Json.write(data(ds, an, files, warnings));
        String page = resource("page.html");
        return page.replace("@@CSS@@", resource("page.css"))
                .replace("@@JS@@", resource("report.js"))
                .replace("@@DATA@@", json);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = Report.class.getResourceAsStream("report/" + name)) {
            if (in == null) throw new IOException("missing resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static Map<String, Object> data(Dataset ds, Analysis an, List<Path> files, List<String> warnings) {
        Map<String, Object> root = new LinkedHashMap<>();
        Axis axis = Axis.of(ds.snapshots);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("generated", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        List<Object> fl = new ArrayList<>();
        for (Path p : files) fl.add(p.getFileName().toString());
        meta.put("files", fl);
        meta.put("window", an.windowDays);
        meta.put("first", ds.snapshots.get(0).t());
        meta.put("last", ds.snapshots.get(ds.snapshots.size() - 1).t());
        meta.put("firstFull", ds.firstFullT);
        meta.put("lastFull", ds.lastFullT);
        meta.put("count", ds.snapshots.size());
        meta.put("partial", ds.snapshots.stream().filter(s -> s.partial != null).count());
        meta.put("duplicates", ds.duplicates);
        meta.put("bucketDays", axis.bucketDays);
        meta.put("trendMinPoints", Analysis.TREND_MIN_POINTS);
        meta.put("trendMinDays", Analysis.TREND_MIN_DAYS);
        meta.put("warnings", warnings.size() > 50 ? warnings.subList(0, 50) : warnings);
        meta.put("moreWarnings", Math.max(0, warnings.size() - 50));
        root.put("meta", meta);

        root.put("axis", Map.of("t", axis.t, "full", axis.full));
        root.put("overview", overview(ds));
        root.put("total", stats(ds.total.st));

        List<Object> series = new ArrayList<>();
        for (Series s : ds.series) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("s", s.site);
            m.put("tb", s.table);
            Long[] obj = new Long[axis.length()], size = new Long[axis.length()];
            Double[] load = s.hasLoad ? new Double[axis.length()] : null;
            for (int i = 0; i < s.n; i++) {
                int k = axis.index(s.t[i]);
                if (k < 0) continue;
                obj[k] = s.obj[i];
                size[k] = s.size[i];
                if (load != null) load[k] = Double.isNaN(s.load[i]) ? null : Math.round(s.load[i] * 10) / 10.0;
            }
            m.put("o", delta(obj));
            m.put("z", delta(size));
            if (load != null) m.put("l", load);
            m.put("st", stats(s.st));
            series.add(m);
        }
        root.put("series", series);

        List<Object> findings = new ArrayList<>();
        List<Analysis.Finding> sorted = new ArrayList<>(an.findings);
        sorted.sort(Comparator.comparing(Analysis.Finding::kind).thenComparing(f -> !f.warn()).thenComparingDouble(f -> -f.rank()));
        for (Analysis.Finding f : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("k", f.kind());
            m.put("warn", f.warn());
            m.put("site", f.site());
            m.put("table", f.table());
            m.put("text", f.text());
            findings.add(m);
        }
        root.put("findings", findings);

        List<Object> changes = new ArrayList<>();
        for (Analysis.Change c : an.changes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("site", c.site());
            m.put("from", c.fromT());
            m.put("to", c.toT());
            m.put("warn", c.warn());
            List<Object> items = new ArrayList<>();
            for (Analysis.Change.Item it : c.items()) {
                Step p = it.step();
                items.add(List.of(it.table(), p.objFrom(), p.objTo(), p.sizeFrom(), p.sizeTo(), Analysis.dropped(p)));
            }
            m.put("items", items);
            changes.add(m);
        }
        root.put("changes", changes);

        List<Object> snaps = new ArrayList<>();
        for (Snapshot s : ds.snapshots) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", s.t());
            m.put("sites", s.sites.size());
            m.put("tables", s.sites.values().stream().mapToInt(Map::size).sum());
            m.put("file", s.file);
            m.put("partial", s.partial);
            snaps.add(m);
        }
        root.put("snapshots", snaps);
        return root;
    }

    /** First value as is, then the difference to the previous value; empty points stay null. */
    static Long[] delta(Long[] v) {
        Long[] out = new Long[v.length];
        Long prev = null;
        for (int i = 0; i < v.length; i++) {
            if (v[i] == null) continue;
            out[i] = prev == null ? v[i] : v[i] - prev;
            prev = v[i];
        }
        return out;
    }

    /** Full snapshots only: the top sites by size, the rest, and the total. */
    static Map<String, Object> overview(Dataset ds) {
        Axis ax = Axis.of(ds.full);
        int len = ax.length();
        List<Series> top = ds.sites.values().stream().filter(s -> s.st.present)
                .sorted(Comparator.comparingLong((Series s) -> -s.st.size)).limit(TOP_SITES).toList();
        Map<String, Integer> topIdx = new LinkedHashMap<>();
        for (int i = 0; i < top.size(); i++) topIdx.put(top.get(i).site, i);
        int rows = top.size() + 2; // top sites, other sites, total
        Long[][] size = new Long[rows][len], obj = new Long[rows][len];
        Double[][] load = new Double[rows][len];
        for (Snapshot s : ds.full) {
            int k = ax.index(s.t());
            if (k < 0) continue;
            for (int r = top.size(); r < rows; r++) {
                size[r][k] = 0L;
                obj[r][k] = 0L;
                load[r][k] = null;
            }
            for (int r = 0; r < top.size(); r++) {
                size[r][k] = null;
                obj[r][k] = null;
                load[r][k] = null;
            }
            for (var se : s.sites.entrySet()) {
                long so = 0, sz = 0;
                double sl = 0;
                boolean any = false;
                for (Snapshot.Entry e : se.getValue().values()) {
                    so += e.objects();
                    sz += e.size();
                    if (!Double.isNaN(e.loadMs())) {
                        sl += e.loadMs();
                        any = true;
                    }
                }
                Integer ti = topIdx.get(se.getKey());
                int r = ti != null ? ti : top.size();
                for (int row : new int[] {r, rows - 1}) { // its own row (or "other sites") and the total
                    size[row][k] = (size[row][k] == null ? 0 : size[row][k]) + sz;
                    obj[row][k] = (obj[row][k] == null ? 0 : obj[row][k]) + so;
                    if (any) load[row][k] = round1((load[row][k] == null ? 0 : load[row][k]) + sl);
                }
            }
        }
        List<Object> sites = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r < top.size() ? top.get(r).site : r == top.size() ? "" : "*");
            m.put("z", size[r]);
            m.put("o", obj[r]);
            m.put("l", load[r]);
            sites.add(m);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("t", ax.t);
        m.put("rows", sites);
        return m;
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    static Map<String, Object> stats(SeriesStats st) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("n", st.n);
        m.put("ft", st.firstT);
        m.put("lt", st.lastT);
        m.put("obj", st.objects);
        m.put("size", st.size);
        m.put("load", st.loadMs);
        m.put("present", st.present);
        m.put("w", new long[] {st.winT, st.winObjects, st.winSize});
        if (st.trend != null) {
            Map<String, Object> tr = new LinkedHashMap<>();
            tr.put("from", st.trend.fromT());
            tr.put("pts", st.trend.points());
            tr.put("size", st.trend.sizePerMonth());
            tr.put("obj", st.trend.objPerMonth());
            tr.put("pct", st.trend.pctPerMonth());
            tr.put("proj", st.trend.proj12());
            m.put("tr", tr);
        }
        if (st.accel != null) m.put("acc", List.of(st.accel.recent(), st.accel.before()));
        if (!Double.isNaN(st.aoFrom)) m.put("ao", List.of(st.aoT, st.aoFrom, st.aoTo));
        if (st.loadTrend != null) {
            m.put("ld", List.of(st.loadTrend.perMonth(), st.loadTrend.pctPerMonth(), st.loadTrend.typical(),
                    st.loadTrend.sizePctPerMonth()));
        }
        m.put("mpm", st.msPerMiB);
        m.put("steps", st.steps.size());
        return m;
    }
}
