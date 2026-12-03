package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/** The short version of the report, for the console. Plain ASCII, so a Windows console shows it right. */
final class ConsoleReport {
    static final int PER_GROUP = 5;

    private ConsoleReport() {}

    static void print(PrintStream out, Dataset ds, Analysis an, int files, List<String> warnings, Path report) {
        SeriesStats tot = ds.total.st;
        long partial = ds.snapshots.stream().filter(s -> s.partial != null).count();
        long sites = ds.sites.values().stream().filter(s -> s.st.present).count();
        long tables = ds.series.stream().filter(s -> s.isTable() && s.st.present && ds.site(s.site).st.present).count();
        out.println(ascii("LeanConnection table trends: " + ds.snapshots.size() + " snapshots"
                + (partial > 0 ? " (" + partial + " partial)" : "") + " from " + Fmt.date(ds.snapshots.get(0).t())
                + " to " + Fmt.date(ds.snapshots.get(ds.snapshots.size() - 1).t()) + ", " + files + (files == 1 ? " file" : " files")));
        out.println(ascii("Now: " + sites + " sites, " + tables + " tables, " + Fmt.bytes(tot.size) + " in "
                + Fmt.num(tot.objects) + " objects" + (Double.isNaN(tot.loadMs) ? "" : "; loading every table takes " + Fmt.ms(tot.loadMs))));
        if (tot.trend != null) {
            out.println(ascii("Growth: " + Fmt.bytesSigned(tot.trend.sizePerMonth()) + "/month (" + Fmt.pct(tot.trend.pctPerMonth())
                    + "/month), " + Fmt.bytes(tot.trend.proj12()) + " in 12 months at this rate"));
        } else {
            out.println(ascii("Growth: needs " + Analysis.TREND_MIN_POINTS + " snapshots over " + Analysis.TREND_MIN_DAYS
                    + " days; change since " + Fmt.date(tot.winT) + ": " + Fmt.bytesSigned(tot.size - tot.winSize)));
        }
        for (var kind : Main.KINDS.entrySet()) {
            List<Analysis.Finding> fs = an.findings.stream().filter(f -> f.kind().equals(kind.getKey()))
                    .sorted((a, b) -> a.warn() != b.warn() ? (a.warn() ? -1 : 1) : Double.compare(b.rank(), a.rank())).toList();
            if (fs.isEmpty()) continue;
            out.println();
            out.println(ascii(kind.getValue() + " (" + fs.size() + ")"));
            for (Analysis.Finding f : fs.subList(0, Math.min(PER_GROUP, fs.size()))) {
                String who = f.site() + (f.table().isEmpty() ? "" : " | " + f.table());
                out.println(ascii("  " + (f.warn() ? "! " : "  ") + who + ": " + f.text()));
            }
            if (fs.size() > PER_GROUP) out.println("    ... and " + (fs.size() - PER_GROUP) + " more in the report");
        }
        if (!warnings.isEmpty()) {
            out.println();
            for (String w : warnings) out.println(ascii("Note: " + w));
        }
        out.println();
        out.println("Report: " + report.toAbsolutePath());
    }

    static String ascii(String s) {
        return s.replace("→", "->").replace("−", "-").replace("·", "|").replace("–", "-").replace("…", "...");
    }
}
