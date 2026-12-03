package com.icesolutions.tools.trendanalyser.input;

import java.nio.file.Path;

/**
 * A trend file. {@code key} is the application start time from the name ("20261105-154615"); all files with the
 * same key belong to one run. {@code split}/{@code suffix} is the part after it ("_1", ".trend.1", ...).
 */
public record TrendFile(Path path, String key, int split, String suffix, long size) {
    public String name() { return path.getFileName().toString(); }
}
