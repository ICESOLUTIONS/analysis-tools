package com.icesolutions.tools.codehealth;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.Map;

import com.icesolutions.tools.codehealth.Finding.Category;
import com.icesolutions.tools.codehealth.Finding.Severity;

/**
 * Turns metrics into findings and a 1-10 code health score. Every file starts at 10.0; each finding
 * deducts a penalty that grows with how far the threshold is exceeded. Each category's total penalty is
 * capped so one kind of problem cannot dominate, and the score never drops below 1.0.
 */
final class Scorer {

    private Scorer() { }

    static void score(FileReport r, Thresholds th) {
        if (r.error != null) {
            r.score = 0;
            return;
        }
        for (FunctionMetrics f : r.functions) {
            scoreFunction(r, f, th);
        }
        scoreFile(r, th);

        Map<Category, Double> totals = new EnumMap<>(Category.class);
        for (Finding f : r.findings) {
            totals.merge(f.category, f.penalty, Double::sum);
        }
        double deduction = 0;
        for (Map.Entry<Category, Double> e : totals.entrySet()) {
            double total = e.getValue();
            double cap = e.getKey().cap;
            if (total > cap) {
                double factor = cap / total;
                r.findings.stream().filter(f -> f.category == e.getKey()).forEach(f -> f.penalty *= factor);
                total = cap;
            }
            deduction += total;
        }
        r.score = Math.round(Math.max(1.0, 10.0 - deduction) * 10.0) / 10.0;
        r.findings.sort(Comparator.comparingDouble((Finding f) -> -f.penalty).thenComparingInt(f -> f.line));
    }

    private static void scoreFunction(FileReport r, FunctionMetrics f, Thresholds th) {
        if (f.complexity > th.complexity) {
            add(r, Category.COMPLEX_METHOD, f.complexity > 2 * th.complexity, f,
                "cyclomatic complexity %d (threshold %d)".formatted(f.complexity, th.complexity),
                Math.min(2.0, 0.5 + 0.1 * (f.complexity - th.complexity)));
        }
        if (f.linesOfCode > th.methodLength) {
            add(r, Category.LARGE_METHOD, f.linesOfCode > 2 * th.methodLength, f,
                "%d lines of code (threshold %d)".formatted(f.linesOfCode, th.methodLength),
                Math.min(1.5, 0.4 + 0.01 * (f.linesOfCode - th.methodLength)));
        }
        if (f.maxNesting >= th.nesting) {
            add(r, Category.DEEP_NESTING, f.maxNesting >= th.nesting + 2, f,
                "control flow nested %d levels deep (threshold %d)".formatted(f.maxNesting, th.nesting),
                Math.min(1.5, 0.5 + 0.3 * (f.maxNesting - th.nesting)));
        }
        if (f.bumps >= th.bumps) {
            add(r, Category.BUMPY_ROAD, f.bumps >= th.bumps + 2, f,
                "%d separate blocks of nested conditional logic (threshold %d)".formatted(f.bumps, th.bumps),
                Math.min(1.0, 0.4 + 0.2 * (f.bumps - th.bumps)));
        }
        if (f.parameters > th.parameters) {
            add(r, Category.MANY_PARAMETERS, f.parameters > th.parameters + 3, f,
                "%d parameters (threshold %d)".formatted(f.parameters, th.parameters),
                Math.min(1.0, 0.25 + 0.15 * (f.parameters - th.parameters - 1)));
        }
        for (FunctionMetrics.ComplexCondition c : f.complexConditions) {
            r.findings.add(new Finding(Category.COMPLEX_CONDITIONAL,
                c.operators() >= th.conditionOperators + 3 ? Severity.CRITICAL : Severity.WARNING,
                c.line(), f.name,
                "condition with %d logical operators (threshold %d)".formatted(c.operators(), th.conditionOperators),
                Math.min(0.5, 0.2 + 0.1 * (c.operators() - th.conditionOperators))));
        }
    }

    private static void scoreFile(FileReport r, Thresholds th) {
        if (r.codeLines > th.fileLength) {
            r.findings.add(new Finding(Category.LARGE_FILE,
                r.codeLines > 2 * th.fileLength ? Severity.CRITICAL : Severity.WARNING, 1, null,
                "%d lines of code (threshold %d)".formatted(r.codeLines, th.fileLength),
                Math.min(2.5, 0.5 + (r.codeLines - th.fileLength) / 500.0)));
        }
        if (r.duplicatedLines > 0 && r.codeLines > 0) {
            double ratio = Math.min(1.0, (double) r.duplicatedLines / r.codeLines);
            r.findings.add(new Finding(Category.DUPLICATION, ratio >= 0.2 ? Severity.CRITICAL : Severity.WARNING,
                r.duplicates.get(0).startLine(), null,
                "%d of %d code lines (%.0f%%) duplicated in %d block(s)".formatted(
                    r.duplicatedLines, r.codeLines, ratio * 100, r.duplicates.size()),
                Math.min(3.0, 0.25 + ratio * 6)));
            for (FileReport.DuplicateBlock b : r.duplicates) {
                String where = b.otherPath().equals(r.path)
                    ? "line " + b.otherLine() : b.otherPath() + ":" + b.otherLine();
                r.findings.add(new Finding(Category.DUPLICATION, Severity.INFO, b.startLine(), null,
                    "lines %d-%d also appear at %s".formatted(b.startLine(), b.endLine(), where), 0));
            }
        }
        if (r.longLines > 0) {
            r.findings.add(new Finding(Category.LONG_LINES, Severity.INFO, r.firstLongLine, null,
                "%d line(s) longer than %d characters".formatted(r.longLines, th.lineLength),
                Math.min(0.5, 0.02 * r.longLines)));
        }
    }

    private static void add(FileReport r, Category c, boolean critical, FunctionMetrics f, String msg, double penalty) {
        r.findings.add(new Finding(c, critical ? Severity.CRITICAL : Severity.WARNING, f.startLine, f.name,
            msg, penalty));
    }
}
