package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Writes made-up trend files (one per year, appended daily like the real ones) with the patterns the report should
 * find: steady growth, growth that speeds up, a clean-up, objects getting bigger, slower loading, a partial
 * snapshot, and sites and tables that come and go. Run: {@code SampleData <folder> [days]}.
 */
public final class SampleData {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

    /** A table: objects now, bytes per object, growth per day (objects), bytes per object growth per day. */
    static final class Table {
        final String name;
        double objects, bytesPer, perDay, bytesPerDay, loadPerMb, loadDrift;
        /** Days from the start before bytes per object begin to grow. */
        int bytesFrom;
        final boolean timed;
        LocalDate from, cleanupOn;
        double cleanupKeep = 1, speedUpFrom = Double.NaN, speedUp = 1;

        Table(String name, double objects, double bytesPer, double perDay, boolean timed) {
            this.name = name;
            this.objects = objects;
            this.bytesPer = bytesPer;
            this.perDay = perDay;
            this.timed = timed;
            this.loadPerMb = 90;
        }
    }

    static final class Site {
        final String id;
        final List<Table> tables = new ArrayList<>();
        LocalDate from, until;

        Site(String id) {
            this.id = id;
        }

        Table add(String name, double objects, double bytesPer, double perDay, boolean timed) {
            Table t = new Table(name, objects, bytesPer, perDay, timed);
            tables.add(t);
            return t;
        }
    }

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args.length > 0 ? args[0] : "sample");
        int days = args.length > 1 ? Integer.parseInt(args[1]) : 420;
        write(dir, LocalDate.of(2025, 1, 6), days, 7);
        System.out.println("Wrote sample trend files to " + dir.toAbsolutePath());
    }

    static void write(Path dir, LocalDate start, int days, long seed) throws IOException {
        Files.createDirectories(dir);
        Random rnd = new Random(seed);
        LocalDate end = start.plusDays(days - 1);
        List<Site> sites = sites(start, end, rnd);
        Map<Integer, Writer> files = new LinkedHashMap<>();
        try {
            for (int d = 0; d < days; d++) {
                LocalDate day = start.plusDays(d);
                if (rnd.nextDouble() < 0.04) continue; // a day without a snapshot now and then
                LocalDateTime at = day.atTime(6, 0).plusMinutes(rnd.nextInt(30));
                boolean partial = d == 40 || d == days / 2;
                List<Site> today = new ArrayList<>();
                for (Site s : sites) {
                    if (s.from != null && day.isBefore(s.from)) continue;
                    if (s.until != null && day.isAfter(s.until)) continue;
                    if (partial && today.size() >= 3) break;
                    today.add(s);
                }
                Writer w = files.computeIfAbsent(day.getYear(), y -> open(dir.resolve(y + ".trend")));
                if (partial) at = at.plusHours(10);
                w.write("<sites sites=\"" + today.size() + "\" date=\"" + at.format(DATE) + "\">\n");
                for (Site s : today) {
                    w.write("\t<site id=\"" + s.id + "\">\n");
                    for (Table t : s.tables) {
                        if (t.from != null && day.isBefore(t.from)) continue;
                        long objects = Math.round(value(t, start, day, rnd));
                        double per = t.bytesPer + t.bytesPerDay * Math.max(0, daysFrom(start, day) - t.bytesFrom);
                        long size = Math.round(objects * per * (1 + rnd.nextGaussian() * 0.002));
                        if (objects == 0) size = 0;
                        if (!t.timed) {
                            w.write("\t\t<list objects=\"" + objects + "\" size=\"" + size + "\" name=\"" + t.name + "\" />\n");
                            continue;
                        }
                        double mb = size / 1048576.0;
                        double perMb = t.loadPerMb * Math.exp(t.loadDrift * daysFrom(start, day));
                        double us = Math.max(300, (2 + mb * perMb) * 1000 * (1 + rnd.nextGaussian() * 0.12));
                        String v = String.format(Locale.ROOT, "%.2f", us);
                        String r = String.format(Locale.ROOT, "%.1f", us);
                        w.write("\t\t<list objects=\"" + objects + "\" size=\"" + size + "\" name=\"" + t.name + "\">\n");
                        w.write("\t\t\t<time count=\"1\" total=\"" + Math.round(us) + "\" average=\"" + v + "\" min=\"" + r + "\" max=\""
                                + r + "\" short=\"" + v + "\" long=\"" + v + "\" />\n");
                        w.write("\t\t</list>\n");
                    }
                    w.write("\t</site>\n");
                }
                w.write("</sites>\n");
            }
        } finally {
            for (Writer w : files.values()) {
                w.write("</sites>\n"); // the real files end with a stray one too
                w.close();
            }
        }
    }

    private static Writer open(Path p) {
        try {
            Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8);
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            return w;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static int days(LocalDate a, LocalDate b) {
        return (int) daysFrom(a, b);
    }

    private static long daysFrom(LocalDate a, LocalDate b) {
        return b.toEpochDay() - a.toEpochDay();
    }

    private static double value(Table t, LocalDate start, LocalDate day, Random rnd) {
        long d = daysFrom(t.from != null ? t.from : start, day);
        double rate = t.perDay;
        double v;
        if (!Double.isNaN(t.speedUpFrom) && d > t.speedUpFrom) v = t.objects + rate * t.speedUpFrom + rate * t.speedUp * (d - t.speedUpFrom);
        else v = t.objects + rate * d;
        if (t.cleanupOn != null && !day.isBefore(t.cleanupOn)) {
            long since = daysFrom(t.cleanupOn, day);
            double atCleanup = value(withoutCleanup(t), start, t.cleanupOn, rnd);
            v = atCleanup * t.cleanupKeep + rate * since;
        }
        if (t.perDay != 0) v += rnd.nextGaussian() * Math.abs(rate) * 0.3;
        return Math.max(0, v);
    }

    private static Table withoutCleanup(Table t) {
        Table c = new Table(t.name, t.objects, t.bytesPer, t.perDay, t.timed);
        c.from = t.from;
        c.speedUpFrom = t.speedUpFrom;
        c.speedUp = t.speedUp;
        return c;
    }

    static List<Site> sites(LocalDate start, LocalDate end, Random rnd) {
        List<Site> out = new ArrayList<>();
        String[] names = {"north-plant", "south-lab", "harbour", "east-fill", "west-pack", "river-qc", "hill-api", "lake-site",
            "demo", "training", "old-line", "new-line"};
        for (int i = 0; i < names.length; i++) {
            Site s = new Site(names[i]);
            double scale = Math.pow(0.62, i) * (0.8 + rnd.nextDouble() * 0.4);
            double busy = names[i].startsWith("demo") || names[i].startsWith("training") ? 0 : scale;
            Table k = s.add("kanban", 14000 * scale, 640, 22 * busy, true);
            s.add("kanban.history", 14000 * scale, 220, 22 * busy, false).bytesPerDay = 0.25 * (busy > 0 ? 1 : 0);
            s.add("kanban.changelog", 7000 * scale, 270, 15 * busy, false);
            s.add("kanban.comments", 8000 * scale, 160, 9 * busy, false);
            s.add("product", 1600 * scale, 580, 0.4 * busy, true);
            s.add("product.bom", 750 * scale, 5400, 0.2 * busy, false);
            s.add("product.category", 1, 7000 * scale + 300, 0, true);
            s.add("deviation", 2700 * scale, 2200, 3 * busy, true);
            s.add("system.properties", 10, 48, 0, true);
            s.add("system.properties.user", 20, 28, 0.01, true);
            out.add(s);
            if (i == 0) { // grows steadily, then a clean-up of the kanban tables
                s.add("kanban.samples", 70, 10000, 0.6, false);
                LocalDate cleanup = end.minusDays(75);
                for (Table t : s.tables) {
                    if (t.name.startsWith("kanban") && !t.name.equals("kanban.samples")) {
                        t.cleanupOn = cleanup;
                        t.cleanupKeep = 0.45;
                    }
                }
            }
            if (i == 1) { // growth speeds up in the last weeks; loading gets slower per MB
                Table b = s.add("kanban.batchstop", 110, 5100, 0.5, false);
                b.speedUpFrom = days(start, end) - 35;
                b.speedUp = 14;
                k.loadDrift = 0.004;
            }
            if (i == 2) { // objects get bigger lately: history kept inside each object
                Table h = s.tables.get(1);
                h.bytesFrom = days(start, end) - 120;
                h.bytesPerDay = 10;
            }
            if (i == 3) { // a table added later
                Table f = s.add("product.forecast", 0, 2000, 6, false);
                f.from = start.plusDays(120);
            }
            if (i == 10) s.until = end.minusDays(60);
            if (i == 11) s.from = start.plusDays(200);
        }
        return out;
    }
}
