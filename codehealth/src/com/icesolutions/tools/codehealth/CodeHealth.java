package com.icesolutions.tools.codehealth;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Command-line entry point. */
public final class CodeHealth {

    static final String VERSION = "1.0.0";

    private static final Set<String> DEFAULT_EXCLUDED_DIRS = Set.of(
        "node_modules", "bower_components", "jspm_packages", "target", "build", "dist", "out",
        "coverage", "vendor", ".git", ".svn", ".hg", ".idea", ".vscode", ".gradle", ".next", ".nuxt");

    private static final String USAGE = """
        Usage: codehealth [options] <file-or-directory>...

        Static code health analyser for Java and JavaScript (.java .js .mjs .cjs .jsx).
        Prints a code health score from 10.0 (healthy) down to 1.0 (severe problems) per file.

        Options:
          -d, --details          Show the findings behind each file's score
          -f, --format <fmt>     Output format: text (default), json, csv, html
          -o, --output <file>    Write the report to <file> instead of the console
                                 (html defaults to codehealth-report.html)
              --no-open          Don't open the HTML report in the browser automatically
          -p, --packages         Analyse dependencies between internal packages: two-way
                                 dependencies, cycles and package metrics
              --fail-on-cycles   Exit with code 1 if packages depend on each other in a cycle
                                 (implies --packages)
          -s, --sort <order>     Sort by: path (default), score (worst first)
              --min-score <n>    Exit with code 1 if any file scores below <n> (for CI)
              --config <file>    Load thresholds from a .properties file
              --exclude <glob>   Skip matching files/dirs (repeatable), e.g. --exclude "**/test/**"
              --no-default-excludes
                                 Also scan node_modules, build, dist, target, vendor, ...
              --no-duplication   Disable duplicate code detection
              --no-color         Disable coloured output
          -h, --help             Show this help
          -V, --version          Show the version

        Score:  9-10 Healthy   4-8.9 Warning   1-3.9 Alert
        Exit codes: 0 ok, 1 --min-score or --fail-on-cycles check failed, 2 usage or I/O error
        """;

    private CodeHealth() { }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        Options opt;
        try {
            opt = Options.parse(args);
        } catch (IllegalArgumentException e) {
            err.println("codehealth: " + e.getMessage());
            err.println("Try 'codehealth --help' for more information.");
            return 2;
        }
        if (opt.help) {
            out.print(USAGE);
            return 0;
        }
        if (opt.version) {
            out.println("codehealth " + VERSION);
            return 0;
        }

        Thresholds th = new Thresholds();
        if (opt.config != null) {
            try {
                th = Thresholds.load(Path.of(opt.config));
            } catch (IOException | IllegalArgumentException e) {
                err.println("codehealth: cannot read config " + opt.config + ": " + e.getMessage());
                return 2;
            }
        }

        List<Input> inputs = new ArrayList<>();
        try {
            for (String p : opt.paths) {
                collect(p, opt, inputs, opt.paths.size() > 1);
            }
        } catch (IllegalArgumentException | IOException e) {
            err.println("codehealth: " + e.getMessage());
            return 2;
        }
        if (inputs.isEmpty()) {
            err.println("codehealth: no Java or JavaScript source files found");
            return 2;
        }

        final Thresholds thresholds = th;
        List<FileReport> reports = new ArrayList<>(inputs.parallelStream()
            .map(in -> analyze(in, thresholds)).filter(Objects::nonNull).toList());
        int skipped = inputs.size() - reports.size();
        if (reports.isEmpty()) {
            err.println("codehealth: no analysable source files found (" + skipped + " minified files skipped)");
            return 2;
        }
        if (opt.duplication) {
            DuplicationDetector.detect(reports, th);
        }
        reports.forEach(r -> Scorer.score(r, thresholds));

        Comparator<FileReport> byPath = Comparator.comparing(r -> r.path);
        reports.sort(opt.sortByScore ? Comparator.comparingDouble((FileReport r) -> r.score).thenComparing(byPath) : byPath);

        List<PackageGraph> graphs = opt.packages ? PackageGraph.build(reports) : null;
        String rootLabel = opt.paths.size() == 1 ? Path.of(opt.paths.get(0)).toAbsolutePath().normalize().toString() : null;

        String outputFile = opt.output != null ? opt.output : opt.format.equals("html") ? "codehealth-report.html" : null;
        PrintStream target = out;
        try {
            if (outputFile != null) {
                target = new PrintStream(Files.newOutputStream(Path.of(outputFile)), false, StandardCharsets.UTF_8);
            }
            boolean color = outputFile == null && opt.color && System.console() != null && System.getenv("NO_COLOR") == null;
            ReportPrinter printer = new ReportPrinter(target, color);
            switch (opt.format) {
                case "json" -> printer.printJson(reports, graphs, rootLabel);
                case "csv" -> printer.printCsv(reports);
                case "html" -> target.print(HtmlReport.render(reports, graphs, rootLabel));
                default -> {
                    printer.printText(reports, opt.details, rootLabel);
                    if (skipped > 0) {
                        target.println("  Skipped        : " + skipped + " minified/generated file(s)");
                    }
                    if (graphs != null) {
                        if (graphs.isEmpty()) {
                            target.println();
                            target.println("Package dependencies: fewer than two packages found, nothing to analyse.");
                        }
                        printer.printPackages(graphs, opt.details);
                    }
                }
            }
            target.flush();
            if (target.checkError()) {
                throw new IOException("write failed");
            }
        } catch (IOException e) {
            err.println("codehealth: cannot write " + (outputFile != null ? outputFile : "report") + ": " + e.getMessage());
            return 2;
        } finally {
            if (target != out) {
                target.close();
            }
        }
        if (outputFile != null) {
            out.println("Report written to " + Path.of(outputFile).toAbsolutePath().normalize());
        }
        if (opt.format.equals("html") && opt.open) {
            String skip = BrowserOpener.skipReason();
            String problem = null;
            if (skip == null) {
                try {
                    problem = BrowserOpener.opener.open(Path.of(outputFile));
                } catch (RuntimeException | Error e) {
                    problem = e.getClass().getSimpleName(); // never let opening a browser fail the run
                }
            }
            if (skip == null && problem == null) {
                out.println("Opened in your default browser (use --no-open to turn this off)");
            } else if (problem != null) {
                err.println("codehealth: could not open the report in a browser (" + problem + "); open the file above manually");
            }
        }

        boolean failed = false;
        if (opt.minScore != null && reports.stream().anyMatch(r -> r.error != null || r.score < opt.minScore)) {
            err.printf(Locale.ROOT, "FAILED: at least one file scored below %.1f%n", opt.minScore);
            failed = true;
        }
        if (opt.failOnCycles && graphs != null && graphs.stream().anyMatch(g -> !g.cycles.isEmpty())) {
            int pairs = graphs.stream().mapToInt(g -> g.twoWay.size()).sum();
            int groups = graphs.stream().mapToInt(g -> g.cycles.size()).sum();
            err.printf(Locale.ROOT, "FAILED: %d package cycle group(s), %d two-way dependenc%s%n",
                groups, pairs, pairs == 1 ? "y" : "ies");
            failed = true;
        }
        return failed ? 1 : 0;
    }

    private record Input(Path file, Path root, String displayPath, Language language, boolean explicit) { }

    /** Returns null for minified/generated files found while scanning a directory. */
    private static FileReport analyze(Input in, Thresholds th) {
        try {
            byte[] bytes = Files.readAllBytes(in.file());
            String content = new String(bytes, StandardCharsets.UTF_8);
            if (!in.explicit() && looksMinified(content)) {
                return null;
            }
            FileReport r = FileAnalyzer.analyze(in.displayPath(), content, in.language(), th);
            r.file = in.file();
            r.root = in.root();
            return r;
        } catch (IOException | RuntimeException | StackOverflowError e) {
            FileReport r = new FileReport(in.displayPath(), in.language());
            r.error = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
            return r;
        }
    }

    /** Heuristic: minified/bundled code has very long lines on average. */
    static boolean looksMinified(String content) {
        if (content.length() < 2000) {
            return false;
        }
        int lines = 1;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n') {
                lines++;
            }
        }
        return content.length() / lines > 250;
    }

    private static void collect(String arg, Options opt, List<Input> inputs, boolean multipleRoots) throws IOException {
        Path root = Path.of(arg);
        if (!Files.exists(root)) {
            throw new IllegalArgumentException("no such file or directory: " + arg);
        }
        if (Files.isRegularFile(root)) {
            Language lang = Language.fromFileName(root.getFileName().toString());
            if (lang == null) {
                throw new IllegalArgumentException("unsupported file type (expected .java/.js/.mjs/.cjs/.jsx): " + arg);
            }
            inputs.add(new Input(root, root.toAbsolutePath().getParent(), slashes(arg), lang, true));
            return;
        }
        List<PathMatcher> excludes = opt.excludes.stream()
            .map(g -> FileSystems.getDefault().getPathMatcher("glob:" + g)).toList();

        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(root)) {
                    return FileVisitResult.CONTINUE;
                }
                String name = dir.getFileName().toString();
                if (opt.defaultExcludes && (DEFAULT_EXCLUDED_DIRS.contains(name) || name.startsWith("."))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return excluded(root.relativize(dir), excludes) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString();
                Language lang = Language.fromFileName(name);
                if (lang == null || !attrs.isRegularFile() || Language.isMinified(name)) {
                    return FileVisitResult.CONTINUE;
                }
                Path rel = root.relativize(file);
                if (!excluded(rel, excludes)) {
                    String display = multipleRoots ? slashes(root.resolve(rel).toString()) : slashes(rel.toString());
                    inputs.add(new Input(file, root, display, lang, false));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE; // unreadable entries are skipped
            }
        });
    }

    /** Matches a glob against the relative path, and patterns without '/' also against any path element. */
    private static boolean excluded(Path rel, List<PathMatcher> matchers) {
        for (PathMatcher m : matchers) {
            if (m.matches(rel)) {
                return true;
            }
            for (Path element : rel) {
                if (m.matches(element)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String slashes(String s) {
        return s.replace('\\', '/');
    }

    /** Parsed command-line options. */
    static final class Options {
        final List<String> paths = new ArrayList<>();
        final List<String> excludes = new ArrayList<>();
        boolean details;
        boolean help;
        boolean version;
        boolean sortByScore;
        boolean duplication = true;
        boolean color = true;
        boolean defaultExcludes = true;
        boolean open = true;
        boolean packages;
        boolean failOnCycles;
        String output;
        String format = "text";
        String config;
        Double minScore;

        static Options parse(String[] args) {
            Options o = new Options();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                String value = null;
                if (a.startsWith("--") && a.contains("=")) {
                    value = a.substring(a.indexOf('=') + 1);
                    a = a.substring(0, a.indexOf('='));
                }
                switch (a) {
                    case "-h", "--help" -> o.help = true;
                    case "-V", "--version" -> o.version = true;
                    case "-d", "--details" -> o.details = true;
                    case "--no-duplication" -> o.duplication = false;
                    case "-p", "--packages" -> o.packages = true;
                    case "--fail-on-cycles" -> {
                        o.failOnCycles = true;
                        o.packages = true;
                    }
                    case "-o", "--output" -> o.output = value != null ? value : next(args, ++i, a);
                    case "--no-color" -> o.color = false;
                    case "--no-open" -> o.open = false;
                    case "--no-default-excludes" -> o.defaultExcludes = false;
                    case "-f", "--format" -> {
                        o.format = (value != null ? value : next(args, ++i, a)).toLowerCase(Locale.ROOT);
                        if (!Set.of("text", "json", "csv", "html").contains(o.format)) {
                            throw new IllegalArgumentException("unknown format: " + o.format);
                        }
                    }
                    case "-s", "--sort" -> {
                        String s = value != null ? value : next(args, ++i, a);
                        if (!s.equals("score") && !s.equals("path")) {
                            throw new IllegalArgumentException("unknown sort order: " + s);
                        }
                        o.sortByScore = s.equals("score");
                    }
                    case "--min-score" -> {
                        String s = value != null ? value : next(args, ++i, a);
                        try {
                            o.minScore = Double.parseDouble(s);
                        } catch (NumberFormatException e) {
                            throw new IllegalArgumentException("--min-score expects a number, got: " + s);
                        }
                    }
                    case "--config" -> o.config = value != null ? value : next(args, ++i, a);
                    case "--exclude" -> o.excludes.add(value != null ? value : next(args, ++i, a));
                    default -> {
                        if (a.startsWith("-") && a.length() > 1) {
                            throw new IllegalArgumentException("unknown option: " + a);
                        }
                        o.paths.add(a);
                    }
                }
            }
            if (o.paths.isEmpty() && !o.help && !o.version) {
                throw new IllegalArgumentException("missing file or directory to analyse");
            }
            return o;
        }

        private static String next(String[] args, int i, String option) {
            if (i >= args.length) {
                throw new IllegalArgumentException("option " + option + " requires a value");
            }
            return args[i];
        }
    }
}
