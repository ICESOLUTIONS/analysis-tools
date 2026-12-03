package com.icesolutions.tools.javadocaudit;

import java.awt.Desktop;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.tools.ToolProvider;

/** Command line entry: finds the files, parses them, runs the checks and writes the reports. */
public final class Main {
    private Main() {}

    private static final Set<String> SKIP_DIRS = Set.of(".git", ".svn", ".hg", "CVS", ".idea", ".gradle", "node_modules");

    public static void main(String[] args) throws Exception {
        PrintStream console = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        Settings s;
        try {
            s = Settings.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println();
            System.err.print(Settings.USAGE);
            System.exit(2);
            return;
        }
        if (s.help) {
            console.print(Settings.USAGE);
            return;
        }
        if (s.listRules) {
            ConsoleReport.rules(console);
            return;
        }
        if (ToolProvider.getSystemJavaCompiler() == null) {
            System.err.println("This tool uses javac's parser, so it needs a JDK 17 or later, not just a JRE.");
            System.err.println("Run it with the java of a JDK (java.home is " + System.getProperty("java.home") + ").");
            System.exit(2);
        }
        List<Extractor.Input> inputs = find(s);
        if (inputs.isEmpty()) {
            System.err.println("No .java files found in " + s.inputs);
            System.exit(1);
        }
        long t0 = System.nanoTime();
        console.println("Parsing " + String.format("%,d", inputs.size()) + " files …");
        int step = Math.max(500, inputs.size() / 10);
        int[] lastShown = {0};
        List<SourceFile> files = new Extractor(s).extract(inputs, done -> {
            synchronized (lastShown) {
                if (done - lastShown[0] >= step && done < inputs.size()) {
                    lastShown[0] = done;
                    console.println(String.format("  %,d of %,d", done, inputs.size()));
                }
            }
        });
        Auditor.Result result = new Auditor(s).run(files);
        Path out = s.report();
        Report.write(result, s, out.toAbsolutePath());
        ConsoleReport.summary(result, s, out.toAbsolutePath(), (System.nanoTime() - t0) / 1e9, console);
        if (s.open) open(out);
    }

    /** All .java files below the inputs, minus the excluded ones, with paths relative to their input. */
    static List<Extractor.Input> find(Settings s) throws IOException {
        List<Extractor.Input> out = new ArrayList<>();
        for (Path input : s.inputs) {
            Path root = input.toAbsolutePath().normalize();
            if (!Files.exists(root)) throw new UncheckedIOException(new IOException("No such file or folder: " + input));
            String prefix = s.inputs.size() > 1 && root.getFileName() != null ? root.getFileName() + "/" : "";
            if (Files.isRegularFile(root)) {
                out.add(new Extractor.Input(root, prefix.isEmpty() ? root.getFileName().toString() : prefix));
                continue;
            }
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && SKIP_DIRS.contains(String.valueOf(dir.getFileName()))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (!dir.equals(root) && excluded(s, root.relativize(dir).toString().replace('\\', '/') + "/")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    if (attrs.isRegularFile() && rel.endsWith(".java") && !excluded(s, rel)) {
                        out.add(new Extractor.Input(file, prefix + rel));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return out;
    }

    /**
     * Globs match the relative path with and without a leading slash, so that a glob starting with
     * two stars also matches at the top. A folder (ending in /) is excluded when the glob matches
     * what is inside it.
     */
    static boolean excluded(Settings s, String rel) {
        String p = rel.endsWith("/") ? rel + "x" : rel;
        Path plain = Path.of(p);
        Path slash = Path.of("/" + p);
        for (var m : s.excludes) {
            if (m.matches(plain) || m.matches(slash)) return true;
        }
        return false;
    }

    private static void open(Path report) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(report.toAbsolutePath().toUri());
                return;
            }
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            // fall through
        }
        System.out.println("Open " + report.toAbsolutePath().toUri() + " in a browser.");
    }
}
