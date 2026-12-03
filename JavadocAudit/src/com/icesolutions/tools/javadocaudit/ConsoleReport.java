package com.icesolutions.tools.javadocaudit;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The short summary printed after a run, and the list of rules. */
final class ConsoleReport {
    private ConsoleReport() {}

    static void summary(Auditor.Result r, Settings s, Path report, double seconds, PrintStream out) {
        int[] counts = new int[Rule.values().length];
        int[] sev = new int[3];
        for (Finding f : r.findings) {
            counts[f.rule.ordinal()]++;
            sev[f.rule.severity.ordinal()]++;
        }
        out.println();
        StringBuilder files = new StringBuilder(count(r.files.size() - r.generated, "file", "files"));
        files.append(", ").append(count(r.packages.size(), "package", "packages"));
        if (r.generated > 0) files.append(", ").append(count(r.generated, "generated file", "generated files")).append(" left out");
        if (r.parseErrors > 0) files.append(String.format(", %,d with syntax errors", r.parseErrors));
        if (r.notUtf8 > 0) files.append(String.format(", %,d not UTF-8", r.notUtf8));
        out.println("Checked " + s.projectName() + ": " + files + String.format(" in %.1f s", seconds));
        out.println(String.format("Lines: %,d code, %,d comment (%,d in javadoc), %,d blank", r.codeLines, r.commentLines,
                r.javadocLines, r.blankLines));
        List<String> kinds = new ArrayList<>();
        kinds.add(count(r.count(Decl.Kind.CLASS), "class", "classes"));
        kinds.add(count(r.count(Decl.Kind.INTERFACE), "interface", "interfaces"));
        if (r.count(Decl.Kind.ENUM) > 0) kinds.add(count(r.count(Decl.Kind.ENUM), "enum", "enums"));
        if (r.count(Decl.Kind.RECORD) > 0) kinds.add(count(r.count(Decl.Kind.RECORD), "record", "records"));
        if (r.count(Decl.Kind.ANNOTATION) > 0) kinds.add(count(r.count(Decl.Kind.ANNOTATION), "annotation type", "annotation types"));
        kinds.add(count(r.count(Decl.Kind.METHOD), "method", "methods"));
        kinds.add(count(r.count(Decl.Kind.CONSTRUCTOR), "constructor", "constructors"));
        kinds.add(count(r.count(Decl.Kind.FIELD), "field", "fields"));
        out.println("Declared: " + String.join(", ", kinds));
        int pct = r.api == 0 ? 100 : (int) Math.round(100.0 * r.documented / r.api);
        out.println(String.format("API documented: %,d of %,d %s members (%d%%)", r.documented, r.api,
                s.visibility == Decl.Visibility.PUBLIC ? "public" : s.visibility.name().toLowerCase() + " and up", pct));
        out.println(String.format("Findings: %,d high, %,d medium, %,d low", sev[0], sev[1], sev[2]));
        for (Rule.Category c : Rule.Category.values()) {
            List<Rule> rules = new ArrayList<>();
            int total = 0;
            for (Rule rule : Rule.values()) {
                if (rule.category == c && counts[rule.ordinal()] > 0) {
                    rules.add(rule);
                    total += counts[rule.ordinal()];
                }
            }
            if (rules.isEmpty()) continue;
            rules.sort((a, b) -> a.severity != b.severity ? a.severity.compareTo(b.severity) : counts[b.ordinal()] - counts[a.ordinal()]);
            out.println();
            out.println(String.format("%-71s %,7d", c.title, total));
            for (Rule rule : rules) {
                out.println(String.format("  %-6s %-42s %-19s %,7d", rule.severity.label(), rule.title, rule.name(),
                        counts[rule.ordinal()]));
            }
        }
        out.println();
        for (String note : s.describe()) out.println(note);
        out.println("Turn a rule off with --disable NAME, or with a line \"disable NAME\" in " + Settings.SETTINGS_FILE);
        out.println("Report: " + report);
    }

    private static String count(int n, String one, String many) {
        return String.format("%,d %s", n, n == 1 ? one : many);
    }

    static void rules(PrintStream out) {
        for (Rule.Category c : Rule.Category.values()) {
            out.println(c.title + ": " + c.why);
            for (Rule r : Rule.values()) {
                if (r.category != c) continue;
                out.println(String.format("  %-20s %-6s %s", r.name(), r.severity.label(), r.title));
                out.println(String.format("  %-20s        %s", "", r.why));
            }
            out.println();
        }
    }
}
