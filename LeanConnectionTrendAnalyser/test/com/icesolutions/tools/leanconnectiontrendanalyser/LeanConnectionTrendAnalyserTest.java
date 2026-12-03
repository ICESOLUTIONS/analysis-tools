package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Plain-Java tests (no libraries). test.sh / test.bat run {@link #main}. {@code mvn test} runs {@link #testAll}:
 * Maven's Surefire runs the public {@code test*} methods of a plain class when no test framework is on the class path.
 */
public final class LeanConnectionTrendAnalyserTest {
    private static int failed, passed;

    public static void main(String[] args) throws Exception {
        if (run() > 0) System.exit(1);
    }

    public void testAll() throws Exception {
        int f = run();
        if (f > 0) throw new AssertionError(f + " checks failed; the lines starting with FAILED say which");
    }

    /** Runs every check, prints the count and returns how many failed. */
    static int run() throws Exception {
        failed = 0;
        passed = 0;
        Path tmp = Files.createTempDirectory("leanconnectiontrendanalyser-test");
        try {
            readerIsLenient(tmp);
            readerSkipsOtherFiles(tmp);
            partialSnapshots();
            trendAndSteps();
            accelerationAndLoad();
            jsonIsSafeInScript();
            sampleEndToEnd(tmp);
        } finally {
            try (Stream<Path> w = Files.walk(tmp)) {
                w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        System.out.println(passed + " checks passed, " + failed + " failed");
        return failed;
    }

    static void check(boolean ok, String what) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAILED: " + what);
        }
    }

    static void readerIsLenient(Path tmp) throws IOException {
        Path f = tmp.resolve("2025.trend");
        Files.writeString(f, """
                <?xml version="1.0" encoding="UTF-8"?>
                <sites sites="2" date="2025/01/07 10:28">
                	<site id="a&amp;b">
                		<list objects="10" size="1000" name="kanban">
                			<time count="1" total="71006" average="71006.00" min="71006.0" max="71006.0" short="71006.00" long="71006.00" />
                		</list>
                		<list objects="0" size="0" name="kanban.history" />
                	</site>
                	<!-- a comment with <tags> and "quotes -->
                	<site id="b">
                		<list objects="x" size="1" name="broken" />
                		<list objects="3" size="30" name="product" />
                	</site>
                </sites>
                </sites>
                <sites sites="2" date="2025/01/08 10:30">
                	<site id="b">
                		<list objects="4" size="40" name="product">
                			<time count="9" total="20989" average="2332.11" min="1338.0" max="9325.0" short="1608.44" long="1846.69" stdev="2623.93" />
                		</list>
                	</site>
                	<site id="c">
                		<list objects="1" size="10" name="product" />
                """);
        List<String> warnings = new ArrayList<>();
        List<Snapshot> s = TrendReader.read(f, warnings);
        check(s.size() == 2, "two snapshots, got " + s.size());
        Snapshot a = s.get(0);
        check(a.complete && a.declaredSites == 2 && a.sites.size() == 2, "first snapshot complete with 2 sites");
        check(a.sites.containsKey("a&b"), "entities in ids are decoded");
        Snapshot.Entry k = a.sites.get("a&b").get("kanban");
        check(k != null && k.objects() == 10 && k.size() == 1000 && Math.abs(k.loadMs() - 71.006) < 1e-9, "kanban entry with load time in ms");
        check(a.sites.get("a&b").get("kanban.history").time() == null, "self-closing list has no time");
        check(!a.sites.get("b").containsKey("broken") && a.sites.get("b").containsKey("product"), "a list with bad numbers is skipped");
        Snapshot b = s.get(1);
        check(!b.complete, "the cut-off snapshot is not complete");
        check(b.sites.containsKey("b") && !b.sites.containsKey("c"), "the site being written at the end is left out");
        check(b.sites.get("b").get("product").time().stdev() > 2000, "stdev is read");
        check(warnings.stream().anyMatch(w -> w.contains("not closed")), "a note about the cut-off snapshot");
        check(warnings.stream().anyMatch(w -> w.contains("without readable objects")), "a note about the bad list");
    }

    static void readerSkipsOtherFiles(Path tmp) throws IOException {
        Path other = tmp.resolve("trend1700000000000.trend");
        Files.writeString(other, "<?xml version=\"1.0\"?>\n<trend><snapshot/></trend>");
        check(!TrendReader.isSitesFile(other), "a JVM trend file is not a sites file");
        check(TrendReader.isSitesFile(tmp.resolve("2025.trend")), "a sites file is recognised");
    }

    static Snapshot snap(String date, int declared, String... sites) {
        Snapshot s = new Snapshot(TrendReader.parseDate(date), declared, "x.trend");
        s.complete = true;
        for (String id : sites) {
            var m = new java.util.LinkedHashMap<String, Snapshot.Entry>();
            m.put("kanban", new Snapshot.Entry(10, 100, null));
            s.sites.put(id, m);
        }
        return s;
    }

    static void partialSnapshots() {
        String[] many = new String[20];
        for (int i = 0; i < many.length; i++) many[i] = "s" + i;
        String[] fewer = java.util.Arrays.copyOf(many, 12);
        List<Snapshot> in = List.of(
                snap("2025/01/01 06:00", 20, many),
                snap("2025/01/02 06:00", 3, "s0", "s1", "s2"),
                snap("2025/01/03 06:00", 20, many),
                snap("2025/01/03 06:00", 20, "s0"), // the same moment again, in another file
                snap("2025/01/04 06:00", 12, fewer), // sites removed for good
                snap("2025/01/05 06:00", 12, fewer));
        Dataset ds = Dataset.build(in);
        check(ds.snapshots.size() == 5 && ds.duplicates == 1, "the duplicate is counted once");
        check(ds.snapshots.get(1).partial != null, "3 of 20 sites is partial");
        check(ds.snapshots.get(3).partial == null, "a lasting drop in sites is not partial");
        check(ds.snapshots.get(4).partial == null, "the latest snapshot after sites were removed is not partial");
        check(ds.total.n == 4, "totals skip the partial snapshot");
        check(ds.site("s0").n == 5, "a site keeps its points from the partial snapshot");
    }

    /** A table series: days → (objects, bytes, load ms). */
    static Series series(String site, String table, long[] days, long[] obj, long[] size, double[] load) {
        Series s = new Series(site, table);
        long t0 = TrendReader.parseDate("2025/01/01 06:00").toEpochSecond(java.time.ZoneOffset.UTC) / 60;
        for (int i = 0; i < days.length; i++) s.add(t0 + days[i] * Analysis.DAY, obj[i], size[i], load == null ? Double.NaN : load[i]);
        return s;
    }

    static void trendAndSteps() {
        int n = 120;
        long[] d = new long[n], o = new long[n], z = new long[n];
        for (int i = 0; i < n; i++) {
            d[i] = i;
            o[i] = 1000 + 10L * i;
            z[i] = 50 * Analysis.MiB + i * Analysis.MiB; // 1 MiB a day
            if (i >= 100) { // a clean-up on day 100 halves it, then it grows 2 MiB a day
                o[i] = 500 + 10L * (i - 100);
                z[i] = 70 * Analysis.MiB + (i - 100) * 2 * Analysis.MiB;
            }
        }
        Series s = series("x", "kanban", d, o, z, null);
        Analysis a = analysisOf(s);
        SeriesStats st = s.st;
        check(st.steps.size() == 1 && st.steps.get(0).sizeFrom() > st.steps.get(0).sizeTo(), "one step down found, got " + st.steps);
        check(st.trend != null && st.trend.fromT() == st.steps.get(0).toT(), "the trend starts after the step");
        double perMonth = st.trend.sizePerMonth() / Analysis.MiB;
        check(Math.abs(perMonth - 2 * Analysis.MONTH) < 0.5, "growth after the step is 2 MiB/day, got " + perMonth / Analysis.MONTH);
        check(a.changes.size() == 1 && a.changes.get(0).warn(), "the clean-up is a change worth a look");

        long[] d2 = {0, 7};
        Series two = series("x", "kanban", d2, new long[] {3908, 1516}, new long[] {8_104_352, 2_033_720}, null);
        analysisOf(two);
        check(two.st.trend == null, "two snapshots give no trend");
        check(two.st.steps.size() == 1, "but they do give a sudden change");
    }

    static Analysis analysisOf(Series... tables) {
        // build a dataset by hand: one site with the given tables
        List<Snapshot> snaps = new ArrayList<>();
        Series f = tables[0];
        for (int i = 0; i < f.n; i++) {
            Snapshot s = new Snapshot(java.time.LocalDateTime.ofEpochSecond(f.t[i] * 60, 0, java.time.ZoneOffset.UTC), 1, "t");
            s.complete = true;
            var m = new java.util.LinkedHashMap<String, Snapshot.Entry>();
            for (Series t : tables) {
                double l = t.load[i];
                Snapshot.Time time = Double.isNaN(l) ? null : new Snapshot.Time(1, l * 1000, l * 1000, l, l, l, l, Double.NaN);
                m.put(t.table, new Snapshot.Entry(t.obj[i], t.size[i], time));
            }
            s.sites.put(f.site, m);
            snaps.add(s);
        }
        Dataset ds = Dataset.build(snaps);
        Analysis a = Analysis.run(ds, 90);
        for (Series t : tables) {
            for (Series s : ds.series) if (s.table.equals(t.table) && s.site.equals(t.site)) t.st = s.st;
        }
        return a;
    }

    static void accelerationAndLoad() {
        int n = 150;
        long[] d = new long[n], o = new long[n], z = new long[n];
        double[] l = new double[n];
        for (int i = 0; i < n; i++) {
            d[i] = i;
            o[i] = 1000 + i;
            long base = 20 * Analysis.MiB + i * Analysis.MiB / 10; // 0.1 MiB a day ...
            if (i > 120) base += (i - 120) * Analysis.MiB; // ... then 1.1 MiB a day for the last 30 days
            z[i] = base;
            l[i] = 200 + i * 4.0 + (i % 3 == 0 ? 30 : 0); // load grows 4 ms a day, much faster than the size
        }
        Series s = series("x", "kanban", d, o, z, l);
        Analysis a = analysisOf(s);
        check(s.st.accel != null && s.st.accel.recent() > 4 * Math.max(s.st.accel.before(), 1), "growth speeding up found");
        check(a.findings.stream().anyMatch(f -> f.kind().equals("accel")), "an acceleration finding");
        check(s.st.loadTrend != null && Math.abs(s.st.loadTrend.perMonth() - 4 * Analysis.MONTH) < 3, "load trend 4 ms/day, got " + (s.st.loadTrend == null ? null : s.st.loadTrend.perMonth()));
        check(a.findings.stream().anyMatch(f -> f.kind().equals("load")), "a load finding");
    }

    static void jsonIsSafeInScript() {
        String j = Json.write(java.util.Map.of("x", "</script><b>&", "n", Double.NaN, "d", 0.1234567, "big", 1234.56));
        check(!j.contains("</") && !j.contains("<b>"), "no closing tags in JSON: " + j);
        check(j.contains("\"n\":null"), "NaN becomes null");
        check(j.contains("0.12346") && j.contains("1234.6"), "numbers rounded: " + j);
        Long[] v = Report.delta(new Long[] {10L, null, 15L, 15L, 12L});
        check(java.util.Arrays.equals(v, new Long[] {10L, null, 5L, 0L, -3L}), "delta encoding");
    }

    static void sampleEndToEnd(Path tmp) throws IOException {
        Path dir = tmp.resolve("sample");
        SampleData.write(dir, LocalDate.of(2025, 1, 6), 420, 7);
        Files.writeString(dir.resolve("trend1700000000000.trend"), "<?xml version=\"1.0\"?>\n<trend/>");
        Path out = tmp.resolve("report.html");
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int rc = Main.run(Settings.parse(dir.toString(), "-o", out.toString()), new PrintStream(buf, true, StandardCharsets.UTF_8));
        String console = buf.toString(StandardCharsets.UTF_8);
        check(rc == 0, "the run succeeds");
        String html = Files.readString(out);
        check(!html.contains("@@"), "all template markers replaced");
        check(html.contains("const DATA = {"), "data embedded");
        check(html.length() < 8_000_000, "report stays small: " + html.length());
        check(console.contains("Fastest growing tables"), "growth in the console");
        check(console.contains("Sudden changes") && console.contains("north-plant"), "the clean-up in the console");
        check(console.contains("Growth speeding up") && console.contains("kanban.batchstop"), "the speed-up in the console");
        check(console.contains("Objects getting bigger") && console.contains("harbour"), "bigger objects in the console");
        check(console.contains("Load time rising") && console.contains("south-lab"), "slower loading in the console");
        check(console.contains("new-line") && console.contains("old-line"), "a new and a gone site");
        check(console.contains("product.forecast"), "a new table");
        check(console.contains("1 .trend files of another kind"), "the other kind of file is skipped");
        check(console.contains("(2 partial)"), "the partial snapshots are found: " + console.lines().findFirst().orElse(""));
        if (failed > 0) System.out.println(console);
    }
}
