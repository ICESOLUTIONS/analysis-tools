package com.icesolutions.tools.trendanalyser;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import com.icesolutions.tools.trendanalyser.analysis.AllRunsOutput;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;
import com.icesolutions.tools.trendanalyser.analysis.RunResult;
import com.icesolutions.tools.trendanalyser.checks.Checks;
import com.icesolutions.tools.trendanalyser.input.FileScanner;
import com.icesolutions.tools.trendanalyser.input.Progress;
import com.icesolutions.tools.trendanalyser.input.RunReader;
import com.icesolutions.tools.trendanalyser.input.TrendFile;
import com.icesolutions.tools.trendanalyser.report.ConsoleReport;
import com.icesolutions.tools.trendanalyser.report.HtmlReport;
import com.icesolutions.tools.trendanalyser.report.Json;
import com.icesolutions.tools.trendanalyser.report.ReportModel;
import com.icesolutions.tools.trendanalyser.summary.Summary;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Reads a folder of trend files and writes an HTML report.
 * <ol>
 *   <li>{@link FileScanner} finds the files; files with the same start time in the name are one run.</li>
 *   <li>{@link RunReader} streams each run's snapshots through the checks ({@link Checks}); runs in parallel.</li>
 *   <li>The cross-run checks compare the runs.</li>
 *   <li>{@link ReportModel} and {@link HtmlReport} write the page; {@link ConsoleReport} prints a summary.</li>
 * </ol>
 */
public final class Main {
    private Main() { }

    public static void main(String[] args) throws Exception {
        Settings settings = Settings.parse(args);
        if (settings == null) { System.out.println(Settings.usage()); return; }
        Settings.set(settings);

        FileScanner.Result scan = FileScanner.scan(settings.inputs(), settings.recursive());
        if (scan.files().isEmpty()) {
            System.err.println("No trend*.trend files found in " + settings.inputs());
            System.exit(1);
        }
        long bytes = scan.files().stream().mapToLong(TrendFile::size).sum();
        System.err.printf("Reading %d files (%s) from %d run(s), app package %s*%n", scan.files().size(), Fmt.bytes(bytes),
                scan.files().stream().map(TrendFile::key).distinct().count(), settings.appPrefix());
        if (!scan.ignored().isEmpty())
            System.err.printf("WARNING: %d file(s) look like trend files but do not match trend<yyyyMMdd-HHmmss>[_<split>].trend and are ignored, e.g. %s%n",
                    scan.ignored().size(), String.join(", ", scan.ignored().subList(0, Math.min(5, scan.ignored().size()))));

        long started = System.currentTimeMillis();
        Analysis analysis = analyse(scan.files(), new Progress(scan.files().size(), bytes), settings.threads());
        if (analysis == null) {
            System.err.println("The files contained no complete snapshots.");
            System.exit(1);
        }
        Path out = settings.out() != null ? settings.out() : defaultReportPath(settings.inputs().get(0));
        String index = Json.write(ReportModel.index(new ReportModel.Input(scan.files().size(), bytes, scan.ignored()), analysis.runs(), analysis.allRuns(), analysis.summary()));
        HtmlReport.write(out, index, analysis.runs().stream().map(RunResult::pageJson).toList());
        ConsoleReport.print(analysis.runs(), analysis.summary(), out, System.currentTimeMillis() - started);
        if (settings.open() && Desktop.isDesktopSupported()) Desktop.getDesktop().browse(out.toUri());
    }

    /** Everything the report is made from. */
    public record Analysis(List<RunResult> runs, AllRunsOutput allRuns, Summary summary) { }

    /** Reads the files and runs every check; null when they contain no complete snapshot. */
    public static Analysis analyse(List<TrendFile> files, Progress progress, int threads) throws Exception {
        Map<String, List<TrendFile>> byRun = new TreeMap<>();
        for (TrendFile f : files) byRun.computeIfAbsent(f.key(), k -> new ArrayList<>()).add(f);
        List<CrossRunCheck> crossRunChecks = Checks.acrossRuns();
        List<RunResult> runs = readRuns(byRun, crossRunChecks, progress, threads);
        if (runs.isEmpty()) return null;
        AllRunsOutput allRuns = new AllRunsOutput();
        for (CrossRunCheck c : crossRunChecks) { allRuns.reporting(c.needs()); c.finish(runs, allRuns); }
        return new Analysis(runs, allRuns, new Summary(runs, allRuns));
    }

    /** Reads and analyses the runs, several at a time; returns them in start order. */
    private static List<RunResult> readRuns(Map<String, List<TrendFile>> byRun, List<CrossRunCheck> crossRunChecks, Progress progress, int threads)
            throws Exception {
        RunReader reader = new RunReader(crossRunChecks, progress);
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, byRun.size()));
        try {
            List<Future<List<RunResult>>> futures = new ArrayList<>();
            for (List<TrendFile> files : byRun.values()) futures.add(pool.submit(() -> reader.read(files)));
            List<RunResult> runs = new ArrayList<>();
            for (Future<List<RunResult>> f : futures) runs.addAll(f.get());
            runs.sort(Comparator.comparingLong(r -> r.info.start()));
            return runs;
        } finally {
            pool.shutdown();
            progress.done();
        }
    }

    private static Path defaultReportPath(Path input) {
        Path dir = Files.isDirectory(input) ? input : input.toAbsolutePath().getParent();
        return dir.resolve("trend-report.html");
    }
}
