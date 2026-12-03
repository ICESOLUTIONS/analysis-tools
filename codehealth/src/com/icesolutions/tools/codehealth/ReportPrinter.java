package com.icesolutions.tools.codehealth;

import java.io.PrintStream;
import java.util.List;
import java.util.Locale;

/** Renders reports as a text table, JSON or CSV. */
final class ReportPrinter {

    private static final String RESET = "\u001B[0m";
    private static final String GREEN = "\u001B[32m";
    private static final String YELLOW = "\u001B[33m";
    private static final String RED = "\u001B[31m";
    private static final String BOLD = "\u001B[1m";
    private static final String DIM = "\u001B[2m";

    private final PrintStream out;
    private final boolean color;

    ReportPrinter(PrintStream out, boolean color) {
        this.out = out;
        this.color = color;
    }

    // ---------------------------------------------------------------- text

    void printText(List<FileReport> reports, boolean details, String root) {
        int pathWidth = 4;
        for (FileReport r : reports) {
            pathWidth = Math.max(pathWidth, r.path.length());
        }
        out.println(c(BOLD, "Code Health Report") + (root != null ? "  " + root : ""));
        out.println();
        out.println(c(BOLD, String.format(Locale.ROOT, "%6s  %-8s %7s %5s %8s  %s",
            "Score", "Status", "Code", "Fns", "Findings", "File")));
        for (FileReport r : reports) {
            long issues = r.findings.stream().filter(f -> f.penalty > 0).count();
            String score = r.error != null ? "   -  " : String.format(Locale.ROOT, "%6.1f", r.score);
            out.println(String.format(Locale.ROOT, "%s  %s %7d %5d %8d  %s",
                c(colorFor(r), score), c(colorFor(r), String.format("%-8s", r.status())),
                r.codeLines, r.functions.size(), issues, r.path));
        }

        if (details) {
            for (FileReport r : reports) {
                printDetails(r);
            }
        }
        printSummary(reports);
    }

    private void printDetails(FileReport r) {
        if (r.error == null && r.findings.isEmpty()) {
            return;
        }
        out.println();
        out.println(c(BOLD, r.path) + "  " + c(colorFor(r),
            r.error != null ? "error" : String.format(Locale.ROOT, "%.1f %s", r.score, r.status())));
        if (r.error != null) {
            out.println("    " + c(RED, r.error));
            return;
        }
        for (Finding f : r.findings) {
            String sev = switch (f.severity) {
                case CRITICAL -> c(RED, "CRITICAL");
                case WARNING -> c(YELLOW, "WARNING ");
                case INFO -> c(DIM, "INFO    ");
            };
            String penalty = f.penalty > 0 ? String.format(Locale.ROOT, "-%.2f", f.penalty) : "     ";
            String where = f.function != null
                ? f.function + " (line " + f.line + "): "
                : "line " + f.line + ": ";
            out.println(String.format(Locale.ROOT, "    %s %s  %-26s %s%s",
                sev, penalty, f.category.displayName, where, f.message));
        }
    }

    private void printSummary(List<FileReport> reports) {
        List<FileReport> ok = reports.stream().filter(r -> r.error == null).toList();
        long java = ok.stream().filter(r -> r.language == Language.JAVA).count();
        long js = ok.size() - java;
        long code = ok.stream().mapToLong(r -> r.codeLines).sum();
        double avg = ok.stream().mapToDouble(r -> r.score).average().orElse(0);
        double weighted = code == 0 ? avg
            : ok.stream().mapToDouble(r -> r.score * r.codeLines).sum() / code;
        long healthy = ok.stream().filter(r -> r.score >= 9).count();
        long alert = ok.stream().filter(r -> r.score < 4).count();
        long errors = reports.size() - ok.size();

        out.println();
        out.println(c(BOLD, "Summary"));
        out.printf(Locale.ROOT, "  Files analysed : %d (Java: %d, JavaScript: %d)%s%n", ok.size(), java, js,
            errors > 0 ? c(RED, ", failed: " + errors) : "");
        out.printf(Locale.ROOT, "  Lines of code  : %,d%n", code);
        out.printf(Locale.ROOT, "  Average score  : %.1f  (weighted by lines of code: %.1f)%n", avg, weighted);
        out.printf(Locale.ROOT, "  %s %d   %s %d   %s %d%n",
            c(GREEN, "Healthy (9-10):"), healthy,
            c(YELLOW, "Warning (4-8.9):"), ok.size() - healthy - alert,
            c(RED, "Alert (1-3.9):"), alert);
    }

    void printPackages(List<PackageGraph> graphs, boolean details) {
        for (PackageGraph g : graphs) {
            String unit = g.language == Language.JAVA ? "packages" : "directories";
            out.println();
            out.println(c(BOLD, g.language.displayName() + " package dependencies"));
            out.printf(Locale.ROOT, "  %d %s, %d dependencies between them, %s, %s%n",
                g.nodes.size(), unit, g.edgeCount(),
                g.twoWay.isEmpty() ? c(GREEN, "no two-way dependencies")
                    : c(RED, g.twoWay.size() + " two-way dependenc" + (g.twoWay.size() == 1 ? "y" : "ies")),
                g.cycles.isEmpty() ? c(GREEN, "no cycles")
                    : c(RED, g.cycles.size() + " cycle group(s) involving " + g.packagesInCycles() + " " + unit));

            if (!g.twoWay.isEmpty()) {
                out.println();
                out.println("  Two-way dependencies (A uses B and B uses A):");
                for (PackageGraph.TwoWay tw : g.twoWay) {
                    out.println("    " + c(RED, tw.forward().from + "  <->  " + tw.forward().to));
                    for (PackageGraph.Edge e : List.of(tw.forward(), tw.backward())) {
                        boolean weaker = e == tw.weaker();
                        out.printf(Locale.ROOT, "      %s -> %s: %d reference(s) in %d file(s)%s%n",
                            e.from, e.to, e.references, e.files.size(),
                            weaker ? c(YELLOW, "   <- fewest references, likely easiest to remove") : "");
                        int limit = details ? e.evidence.size() : Math.min(3, e.evidence.size());
                        for (int k = 0; k < limit; k++) {
                            PackageGraph.Evidence ev = e.evidence.get(k);
                            out.println(c(DIM, "          " + ev.file() + ":" + ev.line() + "  " + ev.reference()));
                        }
                        if (e.references > limit) {
                            out.println(c(DIM, "          ... " + (e.references - limit) + " more"
                                + (details ? "" : " (use --details or the HTML report)")));
                        }
                    }
                }
            }
            if (!g.cycles.isEmpty()) {
                out.println();
                out.println("  Cycle groups: " + unit + " that can all reach each other through their dependencies.");
                out.println(c(DIM, "  Every two-way dependency lies inside a group; a group can also contain longer cycles."));
                for (int k = 0; k < g.cycles.size(); k++) {
                    PackageGraph.Cycle cy = g.cycles.get(k);
                    out.println("    " + c(RED, "Group " + (k + 1) + ": " + cy.packages().size() + " " + unit
                        + ", " + cy.internalEdges() + " dependencies between them") + ": " + String.join(", ", cy.packages()));
                    out.println("      shortest cycle : " + String.join(" -> ", cy.path()));
                    if (!cy.twoWay().isEmpty()) {
                        out.println("      two-way pairs  : " + String.join(", ", cy.twoWay().stream()
                            .map(tw -> tw.forward().from + " <-> " + tw.forward().to).toList()));
                    }
                    out.printf(Locale.ROOT, "      to break it    : remove %d dependenc%s (%d reference(s) in total):%n",
                        cy.cuts().size(), cy.cuts().size() == 1 ? "y" : "ies", cy.cutReferences());
                    for (PackageGraph.Edge e : cy.cuts()) {
                        out.printf(Locale.ROOT, "        %s -> %s  (%d reference(s) in %d file(s))%n",
                            e.from, e.to, e.references, e.files.size());
                        if (details) {
                            for (PackageGraph.Evidence ev : e.evidence) {
                                out.println(c(DIM, "            " + ev.file() + ":" + ev.line() + "  " + ev.reference()));
                            }
                        }
                    }
                }
            }

            if (details) {
                int width = g.nodes.keySet().stream().mapToInt(String::length).max().orElse(10);
                out.println();
                out.println(c(BOLD, String.format(Locale.ROOT, "  %-" + width + "s %5s %5s %5s %5s %5s %5s  %s",
                    g.language == Language.JAVA ? "Package" : "Directory", "Files", "Types", "Ca", "Ce", "I", "D", "Cycle")));
                for (PackageGraph.Node node : g.nodes.values()) {
                    out.printf(Locale.ROOT, "  %-" + width + "s %5d %5d %5d %5d %5.2f %5.2f  %s%n",
                        node.name, node.files.size(), node.types, node.afferent(), node.efferent(),
                        node.instability(), node.distance(), node.cycleGroup >= 0 ? c(RED, "yes") : "");
                }
                out.println(c(DIM, "  Ca = packages depending on it, Ce = packages it depends on, "
                    + "I = instability Ce/(Ca+Ce), D = distance from main sequence |A+I-1|"));
            }
        }
    }

    private String colorFor(FileReport r) {
        if (r.error != null) {
            return RED;
        }
        return r.score >= 9 ? GREEN : r.score >= 4 ? YELLOW : RED;
    }

    private String c(String code, String s) {
        return color ? code + s + RESET : s;
    }

    // ---------------------------------------------------------------- JSON

    void printJson(List<FileReport> reports, List<PackageGraph> graphs, String root) {
        out.println(toJson(reports, graphs, root));
    }

    static String toJson(List<FileReport> reports, List<PackageGraph> graphs, String root) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"tool\": {\"name\": \"codehealth\", \"version\": ").append(q(CodeHealth.VERSION))
          .append("},\n  \"root\": ").append(root == null ? "null" : q(root))
          .append(",\n  \"generated\": ").append(q(java.time.OffsetDateTime.now()
              .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()))
          .append(",\n  \"files\": [");
        for (int i = 0; i < reports.size(); i++) {
            FileReport r = reports.get(i);
            sb.append(i == 0 ? "\n" : ",\n");
            sb.append("    {\"path\": ").append(q(r.path))
              .append(", \"language\": ").append(q(r.language.displayName()))
              .append(", \"score\": ").append(r.error != null ? "null" : num(r.score))
              .append(", \"status\": ").append(q(r.status()));
            if (r.error != null) {
                sb.append(", \"error\": ").append(q(r.error)).append('}');
                continue;
            }
            if (r.packageName != null) {
                sb.append(", \"package\": ").append(q(r.packageName));
            }
            sb.append(",\n     \"lines\": {\"total\": ").append(r.totalLines)
              .append(", \"code\": ").append(r.codeLines)
              .append(", \"comment\": ").append(r.commentLines)
              .append(", \"blank\": ").append(r.blankLines)
              .append(", \"duplicated\": ").append(r.duplicatedLines).append('}');
            sb.append(",\n     \"findings\": [");
            for (int k = 0; k < r.findings.size(); k++) {
                Finding f = r.findings.get(k);
                sb.append(k == 0 ? "\n" : ",\n");
                sb.append("       {\"category\": ").append(q(f.category.displayName))
                  .append(", \"severity\": ").append(q(f.severity.name()))
                  .append(", \"line\": ").append(f.line)
                  .append(", \"function\": ").append(f.function == null ? "null" : q(f.function))
                  .append(", \"message\": ").append(q(f.message))
                  .append(", \"penalty\": ").append(num(f.penalty)).append('}');
            }
            sb.append(r.findings.isEmpty() ? "]" : "\n     ]");
            sb.append(",\n     \"functions\": [");
            for (int k = 0; k < r.functions.size(); k++) {
                FunctionMetrics f = r.functions.get(k);
                sb.append(k == 0 ? "\n" : ",\n");
                sb.append("       {\"name\": ").append(q(f.name))
                  .append(", \"startLine\": ").append(f.startLine)
                  .append(", \"endLine\": ").append(f.endLine)
                  .append(", \"linesOfCode\": ").append(f.linesOfCode)
                  .append(", \"complexity\": ").append(f.complexity)
                  .append(", \"maxNesting\": ").append(f.maxNesting)
                  .append(", \"bumps\": ").append(f.bumps)
                  .append(", \"parameters\": ").append(f.parameters).append('}');
            }
            sb.append(r.functions.isEmpty() ? "]}" : "\n     ]}");
        }
        sb.append(reports.isEmpty() ? "]" : "\n  ]");

        if (graphs != null) {
            sb.append(",\n  \"packages\": [");
            for (int gi = 0; gi < graphs.size(); gi++) {
                appendGraph(sb.append(gi == 0 ? "\n" : ",\n"), graphs.get(gi));
            }
            sb.append(graphs.isEmpty() ? "]" : "\n  ]");
        }

        List<FileReport> ok = reports.stream().filter(r -> r.error == null).toList();
        long code = ok.stream().mapToLong(r -> r.codeLines).sum();
        double avg = ok.stream().mapToDouble(r -> r.score).average().orElse(0);
        double weighted = code == 0 ? avg : ok.stream().mapToDouble(r -> r.score * r.codeLines).sum() / code;
        sb.append(",\n  \"summary\": {\"files\": ").append(ok.size())
          .append(", \"failed\": ").append(reports.size() - ok.size())
          .append(", \"linesOfCode\": ").append(code)
          .append(", \"averageScore\": ").append(num(Math.round(avg * 10) / 10.0))
          .append(", \"weightedScore\": ").append(num(Math.round(weighted * 10) / 10.0));
        if (graphs != null) {
            sb.append(", \"twoWayDependencies\": ").append(graphs.stream().mapToInt(g -> g.twoWay.size()).sum())
              .append(", \"packageCycles\": ").append(graphs.stream().mapToInt(g -> g.cycles.size()).sum());
        }
        return sb.append("}\n}").toString();
    }

    private static void appendGraph(StringBuilder sb, PackageGraph g) {
        sb.append("    {\"language\": ").append(q(g.language.displayName()));
        sb.append(",\n     \"nodes\": [");
        int i = 0;
        for (PackageGraph.Node n : g.nodes.values()) {
            sb.append(i++ == 0 ? "\n" : ",\n");
            sb.append("       {\"name\": ").append(q(n.name))
              .append(", \"files\": ").append(n.files.size())
              .append(", \"types\": ").append(n.types)
              .append(", \"abstractTypes\": ").append(n.abstractTypes)
              .append(", \"afferent\": ").append(n.afferent())
              .append(", \"efferent\": ").append(n.efferent())
              .append(", \"instability\": ").append(num(n.instability()))
              .append(", \"abstractness\": ").append(num(n.abstractness()))
              .append(", \"distance\": ").append(num(n.distance()))
              .append(", \"cycleGroup\": ").append(n.cycleGroup >= 0 ? String.valueOf(n.cycleGroup) : "null")
              .append('}');
        }
        sb.append(g.nodes.isEmpty() ? "]" : "\n     ]");
        sb.append(",\n     \"edges\": [");
        i = 0;
        for (PackageGraph.Node n : g.nodes.values()) {
            for (PackageGraph.Edge e : n.out.values()) {
                sb.append(i++ == 0 ? "\n" : ",\n");
                sb.append("       {\"from\": ").append(q(e.from))
                  .append(", \"to\": ").append(q(e.to))
                  .append(", \"references\": ").append(e.references)
                  .append(", \"files\": ").append(e.files.size())
                  .append(", \"cyclic\": ").append(e.cyclic)
                  .append(", \"evidence\": [");
                for (int k = 0; k < e.evidence.size(); k++) {
                    PackageGraph.Evidence ev = e.evidence.get(k);
                    sb.append(k == 0 ? "" : ", ").append("{\"file\": ").append(q(ev.file()))
                      .append(", \"line\": ").append(ev.line())
                      .append(", \"ref\": ").append(q(ev.reference())).append('}');
                }
                sb.append("]}");
            }
        }
        sb.append(i == 0 ? "]" : "\n     ]");
        sb.append(",\n     \"twoWay\": [");
        for (int k = 0; k < g.twoWay.size(); k++) {
            PackageGraph.TwoWay tw = g.twoWay.get(k);
            sb.append(k == 0 ? "" : ", ").append("{\"a\": ").append(q(tw.forward().from))
              .append(", \"b\": ").append(q(tw.forward().to))
              .append(", \"weaker\": {\"from\": ").append(q(tw.weaker().from))
              .append(", \"to\": ").append(q(tw.weaker().to)).append("}}");
        }
        sb.append("],\n     \"cycles\": [");
        for (int k = 0; k < g.cycles.size(); k++) {
            PackageGraph.Cycle cy = g.cycles.get(k);
            sb.append(k == 0 ? "" : ", ").append("{\"packages\": ").append(list(cy.packages()))
              .append(", \"path\": ").append(list(cy.path()))
              .append(", \"internalEdges\": ").append(cy.internalEdges())
              .append(", \"twoWay\": [");
            for (int t = 0; t < cy.twoWay().size(); t++) {
                PackageGraph.TwoWay tw = cy.twoWay().get(t);
                sb.append(t == 0 ? "" : ", ").append("[").append(q(tw.forward().from)).append(", ")
                  .append(q(tw.forward().to)).append(']');
            }
            sb.append("], \"cuts\": [");
            for (int t = 0; t < cy.cuts().size(); t++) {
                PackageGraph.Edge e = cy.cuts().get(t);
                sb.append(t == 0 ? "" : ", ").append("{\"from\": ").append(q(e.from))
                  .append(", \"to\": ").append(q(e.to))
                  .append(", \"references\": ").append(e.references)
                  .append(", \"files\": ").append(e.files.size()).append('}');
            }
            sb.append("]}");
        }
        sb.append("]}");
    }

    private static String list(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            sb.append(i == 0 ? "" : ", ").append(q(items.get(i)));
        }
        return sb.append(']').toString();
    }

    // ---------------------------------------------------------------- CSV

    void printCsv(List<FileReport> reports) {
        out.println("path,language,score,status,total_lines,code_lines,functions,duplicated_lines,findings");
        for (FileReport r : reports) {
            long issues = r.findings.stream().filter(f -> f.penalty > 0).count();
            out.println(String.join(",", csv(r.path), r.language.displayName(),
                r.error != null ? "" : num(r.score), r.status(), String.valueOf(r.totalLines),
                String.valueOf(r.codeLines), String.valueOf(r.functions.size()),
                String.valueOf(r.duplicatedLines), String.valueOf(issues)));
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String num(double d) {
        return String.format(Locale.ROOT, "%.2f", d).replaceAll("0$", "").replaceAll("\\.0$", ".0");
    }

    private static String csv(String s) {
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
