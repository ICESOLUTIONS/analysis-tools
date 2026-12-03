package com.icesolutions.tools.trendanalyser;

import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Command-line options. Parsed once at start-up and then read-only; {@link #get()} gives every part of the
 * analyser access to them (application package, time zone, warm-up) without passing them around.
 */
public record Settings(List<Path> inputs, Path out, boolean open, boolean recursive, String appPrefix,
                       List<String> ignorePrefixes, long warmupMs, ZoneId zone, int threads, boolean keepNames) {

    /** Frames of the trend writer itself: always in application code, never interesting. */
    public static final String TREND_WRITER = "dk.ice.glacier.managementinfo.";

    private static volatile Settings current = defaults();

    public static Settings get() { return current; }

    public static void set(Settings s) { current = s; }

    public static Settings defaults() {
        return new Settings(List.of(Path.of(".")), null, false, false, "dk.ice.", List.of(TREND_WRITER),
                15 * 60_000L, ZoneId.systemDefault(), Math.min(4, Runtime.getRuntime().availableProcessors()), false);
    }

    /** Returns null when only help was asked for. */
    public static Settings parse(String[] args) {
        Settings d = defaults();
        List<Path> inputs = new ArrayList<>();
        List<String> ignore = new ArrayList<>(d.ignorePrefixes());
        Path out = null;
        boolean open = false, recursive = false, keepNames = false;
        String app = d.appPrefix();
        long warmup = d.warmupMs();
        ZoneId zone = d.zone();
        int threads = d.threads();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "-o", "--out" -> out = Path.of(args[++i]);
                case "--app-package" -> { app = args[++i]; if (!app.endsWith(".")) app += "."; }
                case "--ignore-frame" -> ignore.add(args[++i]);
                case "--no-default-ignore" -> ignore.remove(TREND_WRITER);
                case "--zone" -> zone = ZoneId.of(args[++i]);
                case "--warmup-min" -> warmup = Long.parseLong(args[++i]) * 60_000L;
                case "--threads" -> threads = Math.max(1, Integer.parseInt(args[++i]));
                case "--open" -> open = true;
                case "--keep-names" -> keepNames = true;
                case "-r", "--recursive" -> recursive = true;
                case "-h", "--help" -> { return null; }
                default -> inputs.add(Path.of(a));
            }
        }
        if (inputs.isEmpty()) inputs.add(Path.of("."));
        return new Settings(List.copyOf(inputs), out, open, recursive, app, List.copyOf(ignore), warmup, zone, threads, keepNames);
    }

    public static String usage() {
        return """
                TrendAnalyser - analyse trend<start>[_<split>].trend files and write an HTML report

                Usage: java -jar trend-analyser.jar [folder|file ...] [options]

                  -o, --out <file>        report file (default: <folder>/trend-report.html)
                  --open                  open the report in the browser when done
                  -r, --recursive         also scan sub folders
                  --app-package <prefix>  package of your own code (default: dk.ice)
                  --ignore-frame <prefix> threads whose first application frame starts with this are
                                          left out of the thread analysis (repeatable; default
                                          dk.ice.glacier.managementinfo. = the trend writer itself)
                  --no-default-ignore     do not ignore the trend writer thread
                  --warmup-min <n>        minutes after start left out of trend fits (default 15)
                  --zone <zone-id>        time zone for console/finding times (default: system)
                  --keep-names            keep user names and query strings of requests (default: replaced
                                          by a tag, as the report is made to be handed on)
                  --threads <n>           runs analysed in parallel (default 4; more needs more heap)
                """;
    }
}
