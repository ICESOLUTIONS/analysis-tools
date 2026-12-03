package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Command line options. */
final class Settings {
    static final String USAGE = """
            Usage: java -jar lean-connection-trend-analyser.jar <folder or file>... [options]
              -o, --out <file>     report file (default: lean-connection-trend-report.html in the folder)
              --open               open the report in the browser
              -r, --recursive      also read .trend files in sub folders
              --window <days>      days the growth rates are fitted over (default 90)
              -h, --help           this text
            """;

    final List<Path> inputs = new ArrayList<>();
    Path out;
    boolean open, recursive, help;
    int windowDays = 90;

    static Settings parse(String... args) {
        Settings s = new Settings();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "-o", "--out" -> s.out = Path.of(value(args, ++i, a));
                case "--open" -> s.open = true;
                case "-r", "--recursive" -> s.recursive = true;
                case "--window" -> {
                    String v = value(args, ++i, a);
                    try {
                        s.windowDays = Integer.parseInt(v);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("--window needs a number of days, not " + v);
                    }
                    if (s.windowDays < 14) throw new IllegalArgumentException("--window must be at least 14 days");
                }
                case "-h", "--help", "/?" -> s.help = true;
                default -> {
                    if (a.startsWith("-") && a.length() > 1) throw new IllegalArgumentException("Unknown option " + a);
                    s.inputs.add(Path.of(a));
                }
            }
        }
        if (!s.help && s.inputs.isEmpty()) throw new IllegalArgumentException("Give a folder or a file to read.");
        return s;
    }

    private static String value(String[] args, int i, String option) {
        if (i >= args.length) throw new IllegalArgumentException(option + " needs a value");
        return args[i];
    }
}
