package com.icesolutions.tools.codehealth;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Configurable limits used when turning metrics into findings. Overridable via a .properties file. */
final class Thresholds {

    /** Methods with cyclomatic complexity above this are flagged. */
    int complexity = 10;
    /** Methods with more lines of code than this are flagged. */
    int methodLength = 70;
    /** Methods whose control-flow nesting reaches this depth are flagged. */
    int nesting = 4;
    /** Functions with more parameters than this are flagged. */
    int parameters = 4;
    /** Functions with at least this many separate nested-logic chunks are flagged as a bumpy road. */
    int bumps = 3;
    /** Conditions with at least this many &amp;&amp; / || operators are flagged. */
    int conditionOperators = 3;
    /** Files with more lines of code than this are flagged. */
    int fileLength = 600;
    /** Lines longer than this are counted as long. */
    int lineLength = 120;
    /** Minimum number of consecutive significant lines that count as a duplicate. */
    int duplicationLines = 6;
    /** Minimum number of tokens in a duplicated block. */
    int duplicationTokens = 30;

    static Thresholds load(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        Thresholds t = new Thresholds();
        t.complexity = get(p, "complexity", t.complexity);
        t.methodLength = get(p, "method.length", t.methodLength);
        t.nesting = get(p, "nesting", t.nesting);
        t.parameters = get(p, "parameters", t.parameters);
        t.bumps = get(p, "bumps", t.bumps);
        t.conditionOperators = get(p, "condition.operators", t.conditionOperators);
        t.fileLength = get(p, "file.length", t.fileLength);
        t.lineLength = get(p, "line.length", t.lineLength);
        t.duplicationLines = get(p, "duplication.lines", t.duplicationLines);
        t.duplicationTokens = get(p, "duplication.tokens", t.duplicationTokens);
        return t;
    }

    private static int get(Properties p, String key, int def) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            return def;
        }
        try {
            int value = Integer.parseInt(v.trim());
            if (value < 1) {
                throw new IllegalArgumentException("config value for '" + key + "' must be >= 1");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("config value for '" + key + "' is not a number: " + v);
        }
    }
}
