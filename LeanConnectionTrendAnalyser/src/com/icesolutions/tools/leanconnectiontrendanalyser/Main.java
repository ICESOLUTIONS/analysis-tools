package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.awt.Desktop;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** Reads a folder of table trend files and writes an HTML report of how the sites' tables develop. */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        Settings cfg;
        try {
            cfg = Settings.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.print(Settings.USAGE);
            System.exit(2);
            return;
        }
        if (cfg.help) {
            System.out.print(Settings.USAGE);
            return;
        }
        try {
            System.exit(run(cfg, System.out));
        } catch (IOException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        }
    }

    static int run(Settings cfg, PrintStream con) throws IOException {
        List<String> warnings = new ArrayList<>();
        List<Path> files = new ArrayList<>();
        int otherKind = 0;
        for (Path in : cfg.inputs) {
            if (Files.isDirectory(in)) {
                List<Path> found;
                try (Stream<Path> st = cfg.recursive ? Files.walk(in) : Files.list(in)) {
                    found = st.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".trend"))
                            .sorted().toList();
                }
                for (Path p : found) {
                    if (TrendReader.isSitesFile(p)) files.add(p);
                    else otherKind++;
                }
            } else if (Files.isRegularFile(in)) {
                if (TrendReader.isSitesFile(in)) files.add(in);
                else warnings.add(in.getFileName() + " does not start with <sites>; skipped");
            } else {
                throw new IOException("not found: " + in);
            }
        }
        if (files.isEmpty()) {
            con.println("No table trend files found" + (otherKind > 0 ? " (" + otherKind + " .trend files of another kind were skipped)" : ""));
            warnings.forEach(w -> con.println("  " + w));
            return 1;
        }
        List<Snapshot> snaps = new ArrayList<>();
        for (Path f : files) snaps.addAll(TrendReader.read(f, warnings));
        if (snaps.isEmpty()) {
            con.println("The files hold no snapshots.");
            warnings.forEach(w -> con.println("  " + w));
            return 1;
        }
        if (otherKind > 0) warnings.add(otherKind + " .trend files of another kind were skipped");

        Dataset ds = Dataset.build(snaps);
        if (ds.duplicates > 0) warnings.add(ds.duplicates + " snapshots were in more than one file and are counted once");
        Analysis an = Analysis.run(ds, cfg.windowDays);
        Path out = cfg.out != null ? cfg.out : defaultOut(cfg);
        Report.write(out, ds, an, files, warnings);
        ConsoleReport.print(con, ds, an, files.size(), warnings, out);
        if (cfg.open) open(out, con);
        return 0;
    }

    private static Path defaultOut(Settings cfg) {
        Path in = cfg.inputs.get(0);
        Path dir = Files.isDirectory(in) ? in : in.toAbsolutePath().getParent();
        return dir.resolve("lean-connection-trend-report.html");
    }

    private static void open(Path out, PrintStream con) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(out.toAbsolutePath().toUri());
                return;
            }
            boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
            String[] cmd = windows ? new String[] {"cmd", "/c", "start", "", out.toAbsolutePath().toString()}
                    : new String[] {"xdg-open", out.toAbsolutePath().toString()};
            new ProcessBuilder(cmd).inheritIO().start();
        } catch (Exception e) {
            con.println("Could not open the browser: " + e.getMessage());
        }
    }

    /** Group titles, shared by the console and (in the same order) the page. */
    static final Map<String, String> KINDS = new LinkedHashMap<>();

    static {
        KINDS.put("growth", "Fastest growing tables");
        KINDS.put("accel", "Growth speeding up");
        KINDS.put("load", "Load time rising");
        KINDS.put("objsize", "Objects getting bigger");
        KINDS.put("change", "Sudden changes");
        KINDS.put("structure", "Sites and tables that came or went");
    }
}
