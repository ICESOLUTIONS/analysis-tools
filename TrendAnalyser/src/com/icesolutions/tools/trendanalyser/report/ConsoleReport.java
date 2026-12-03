package com.icesolutions.tools.trendanalyser.report;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.summary.Summary;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/** Printed when the analysis is done: the summary (as in the report), the latest runs and the findings grouped by kind. */
public final class ConsoleReport {
    private ConsoleReport() { }

    public static void print(List<RunResult> runs, Summary summary, Path report, long elapsedMs) {
        System.out.println();
        System.out.println(summary.text());
        System.out.printf("Runs (%d)%n", runs.size());
        List<RunResult> shown = runs.size() <= 12 ? runs : runs.subList(runs.size() - 10, runs.size());
        if (shown != runs) System.out.printf("  … %d earlier runs, see the report%n", runs.size() - shown.size());
        System.out.printf("  %-17s  %-17s  %-9s  %7s  %s%n", "Started", "Last sample", "Duration", "Samples", "Files");
        for (RunResult r : shown)
            System.out.printf("  %-17s  %-17s  %-9s  %7d  %d%s%n", r.label(), Fmt.time(r.info.end()), Fmt.dur(r.info.end() - r.info.start()),
                    r.info.samples(), r.info.files().size(), r.info.truncatedEnd() ? "  (ends mid-snapshot)" : "");

        List<Finding> findings = new ArrayList<>();
        runs.forEach(r -> findings.addAll(r.findings()));
        findings.sort(Comparator.comparing(f -> f.severity));
        Map<Kind, List<Finding>> byKind = new LinkedHashMap<>();
        for (Finding f : findings) byKind.computeIfAbsent(f.kind, k -> new ArrayList<>()).add(f);
        System.out.println();
        System.out.printf("Findings (%d, %d kinds)%n", findings.size(), byKind.size());
        for (List<Finding> group : byKind.values()) {
            Finding f = group.get(0);
            if (group.size() == 1) {
                System.out.printf("  %-8s [%s] %s%n", f.severity, f.runLabel(), f.title);
                for (Finding.Fact x : f.facts()) System.out.printf("           %-18s %s%n", x.label().isEmpty() ? "" : x.label() + ":", x.value());
                System.out.println("           " + f.detail());
            } else {
                long nRuns = group.stream().map(Finding::runKey).distinct().count();
                System.out.printf("  %-8s %s — %d times in %s, e.g. [%s] %s%n", f.severity, f.kind.label(), group.size(),
                        Fmt.count(nRuns, "run"), f.runLabel(), f.title);
            }
        }
        if (findings.isEmpty()) System.out.println("  None. Nothing stood out.");
        System.out.println();
        System.out.println("Report: " + report.toAbsolutePath().normalize() + "  (" + Fmt.dur(elapsedMs) + ")");
    }
}
