package com.icesolutions.tools.trendanalyser.input;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds the trend files in the given folders and files. */
public final class FileScanner {
    /** trend&lt;yyyyMMdd-HHmmss&gt;[_&lt;split&gt;].trend, also with a suffix after .trend and gzipped (.gz). */
    private static final Pattern NAME = Pattern.compile("(?i)trend(\\d{8}-\\d{6})(?:[_.-]([^.]+?))?\\.trend(?:[._-]([^.]+))?(\\.gz)?");

    /** The trend files found, and files that look like trend files but don't match the naming. */
    public record Result(List<TrendFile> files, List<String> ignored) { }

    private FileScanner() { }

    public static Result scan(List<Path> inputs, boolean recursive) throws IOException {
        List<TrendFile> files = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        for (Path in : inputs) {
            if (Files.isDirectory(in)) {
                try (Stream<Path> st = recursive ? Files.walk(in) : Files.list(in)) {
                    st.filter(Files::isRegularFile).forEach(p -> {
                        TrendFile tf = toTrendFile(p, false);
                        if (tf != null) files.add(tf);
                        else if (looksLikeTrendFile(p)) ignored.add(p.getFileName().toString());
                    });
                }
            } else if (Files.isRegularFile(in)) {
                files.add(toTrendFile(in, true));
            } else {
                System.err.println("Skipping " + in + " (not found)");
            }
        }
        files.sort(Comparator.comparing(TrendFile::key).thenComparingInt(TrendFile::split).thenComparing(TrendFile::suffix));
        ignored.sort(null);
        return new Result(files, ignored);
    }

    private static boolean looksLikeTrendFile(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.contains("trend") && !n.endsWith(".html");
    }

    /** @param forced a file named explicitly on the command line: accepted even with another name */
    private static TrendFile toTrendFile(Path p, boolean forced) {
        String n = p.getFileName().toString();
        long size;
        try { size = Files.size(p); } catch (IOException e) { size = 0; }
        Matcher m = NAME.matcher(n);
        if (m.matches()) {
            String suffix = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : "";
            int split = suffix.matches("\\d{1,9}") ? Integer.parseInt(suffix) : 0;
            return new TrendFile(p, m.group(1), split, suffix, size);
        }
        return forced ? new TrendFile(p, n, 0, "", size) : null;
    }
}
