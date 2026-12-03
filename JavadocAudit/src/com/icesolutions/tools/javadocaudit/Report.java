package com.icesolutions.tools.javadocaudit;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes the self-contained HTML report: the page, its style and script, and the findings as JSON. */
final class Report {
    private Report() {}

    private static final int SNIPPET_LINES = 24;
    private static final int SNIPPET_CHARS = 2400;

    static void write(Auditor.Result r, Settings s, Path out) throws IOException {
        String project = s.projectName();
        String page = resource("page.html")
                .replace("{{TITLE}}", html(project + " · Javadoc audit"))
                .replace("{{PROJECT}}", html(project))
                .replace("/*{{CSS}}*/", resource("page.css"))
                .replace("/*{{JS}}*/", resource("report.js"))
                .replace("{{DATA}}", Json.write(data(r, s)));
        Path parent = out.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(out, page, StandardCharsets.UTF_8);
    }

    static Map<String, Object> data(Auditor.Result r, Settings s) {
        Map<String, Object> d = new LinkedHashMap<>();
        List<String> roots = new ArrayList<>();
        for (Path p : s.inputs) roots.add(p.toAbsolutePath().normalize().toString());
        d.put("roots", roots);
        d.put("project", s.projectName());
        d.put("when", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        d.put("link", s.linkTemplate());
        d.put("visibility", s.visibility.name().toLowerCase());
        d.put("notes", s.describe());

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("files", r.files.size());
        stats.put("generated", r.generated);
        stats.put("parseErrors", r.parseErrors);
        stats.put("notUtf8", r.notUtf8);
        stats.put("api", r.api);
        stats.put("documented", r.documented);
        stats.put("javadocs", r.javadocs);
        stats.put("comments", r.comments);
        stats.put("packages", r.packages.size());
        stats.put("lines", r.lines);
        stats.put("codeLines", r.codeLines);
        stats.put("commentLines", r.commentLines);
        stats.put("blankLines", r.blankLines);
        stats.put("javadocLines", r.javadocLines);
        stats.put("classes", r.count(Decl.Kind.CLASS));
        stats.put("interfaces", r.count(Decl.Kind.INTERFACE));
        stats.put("enums", r.count(Decl.Kind.ENUM));
        stats.put("records", r.count(Decl.Kind.RECORD));
        stats.put("annotations", r.count(Decl.Kind.ANNOTATION));
        stats.put("methods", r.count(Decl.Kind.METHOD));
        stats.put("constructors", r.count(Decl.Kind.CONSTRUCTOR));
        stats.put("fields", r.count(Decl.Kind.FIELD));
        stats.put("enumConstants", r.count(Decl.Kind.ENUM_CONSTANT));
        d.put("stats", stats);

        List<Object> cats = new ArrayList<>();
        for (Rule.Category c : Rule.Category.values()) cats.add(List.of(c.name(), c.title, c.why));
        d.put("cats", cats);

        int[] counts = new int[Rule.values().length];
        for (Finding f : r.findings) counts[f.rule.ordinal()]++;
        List<Object> rules = new ArrayList<>();
        for (Rule rule : Rule.values()) {
            rules.add(List.of(rule.name(), rule.category.ordinal(), rule.severity.ordinal(), rule.title, rule.why,
                    counts[rule.ordinal()], s.disabled.contains(rule)));
        }
        d.put("rules", rules);

        // packages, with their findings per severity
        Map<String, Integer> pkgIndex = new HashMap<>();
        List<String> pkgNames = new ArrayList<>(r.packages.keySet());
        for (Finding f : r.findings) {
            if (!r.packages.containsKey(f.pkg) && !pkgNames.contains(f.pkg)) pkgNames.add(f.pkg);
        }
        for (int i = 0; i < pkgNames.size(); i++) pkgIndex.put(pkgNames.get(i), i);
        int[][] bySeverity = new int[pkgNames.size()][3];
        for (Finding f : r.findings) bySeverity[pkgIndex.get(f.pkg)][f.rule.severity.ordinal()]++;
        List<Object> pkgs = new ArrayList<>();
        for (int i = 0; i < pkgNames.size(); i++) {
            Auditor.PackageStats ps = r.packages.get(pkgNames.get(i));
            pkgs.add(List.of(pkgNames.get(i), ps == null ? 0 : ps.files, ps == null ? 0 : ps.api,
                    ps == null ? 0 : ps.documented, bySeverity[i][0], bySeverity[i][1], bySeverity[i][2],
                    ps == null ? 0 : ps.codeLines));
        }
        d.put("pkgs", pkgs);

        List<Object> clusters = new ArrayList<>();
        for (CopyPaste.Cluster c : r.clusters) clusters.add(List.of(c.text(), c.members().size()));
        d.put("clusters", clusters);

        // findings: files and snippets as tables, so each is written once
        Map<String, Integer> fileIndex = new HashMap<>();
        List<Object> files = new ArrayList<>();
        Map<String, Integer> snipIndex = new HashMap<>();
        List<String> snips = new ArrayList<>();
        List<Object> list = new ArrayList<>();
        for (Finding f : r.findings) {
            Integer fi = fileIndex.get(f.path);
            if (fi == null) {
                fi = files.size();
                fileIndex.put(f.path, fi);
                String abs = f.file == null ? "" : f.file.path.toAbsolutePath().toString().replace('\\', '/');
                files.add(List.of(f.path, abs, pkgIndex.get(f.pkg)));
            }
            String snip = snippet(f);
            int si = -1;
            if (snip != null && !snip.isBlank()) {
                Integer x = snipIndex.get(snip);
                if (x == null) {
                    x = snips.size();
                    snipIndex.put(snip, x);
                    snips.add(snip);
                }
                si = x;
            }
            list.add(new Object[] {f.rule.ordinal(), fi, f.line, f.member(), f.message, si, f.cluster});
        }
        d.put("files", files);
        d.put("snips", snips);
        d.put("f", list);
        return d;
    }

    /** The text shown when a finding is opened: the comment and the declaration under it. */
    static String snippet(Finding f) {
        String s = f.snippet;
        if (s == null) {
            StringBuilder sb = new StringBuilder();
            if (f.comment != null) sb.append(indentFix(f.comment.text));
            if (f.decl != null && !f.decl.signature.isEmpty() && (f.comment == null || f.comment.attachedTo == f.decl)) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(f.decl.signature);
            }
            s = sb.toString();
        }
        String[] lines = s.split("\n", -1);
        if (lines.length > SNIPPET_LINES) {
            s = String.join("\n", java.util.Arrays.copyOf(lines, SNIPPET_LINES)) + "\n…";
        }
        if (s.length() > SNIPPET_CHARS) s = s.substring(0, SNIPPET_CHARS) + "…";
        return s;
    }

    /** Lines after the first keep their indentation in the file; take away what they share. */
    private static String indentFix(String text) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").split("\n", -1);
        int min = Integer.MAX_VALUE;
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            if (l.isBlank()) continue;
            int n = 0;
            while (n < l.length() && l.charAt(n) == ' ') n++;
            // javadoc lines start with " *": keep that one space
            if (n < l.length() && l.charAt(n) == '*' && n > 0) n--;
            min = Math.min(min, n);
        }
        if (min == Integer.MAX_VALUE || min == 0) return String.join("\n", lines);
        StringBuilder sb = new StringBuilder(lines[0]);
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            sb.append('\n').append(l.length() >= min && l.substring(0, min).isBlank() ? l.substring(min) : l.strip());
        }
        return sb.toString();
    }

    private static String html(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String resource(String name) {
        try (InputStream in = Report.class.getResourceAsStream("report/" + name)) {
            if (in == null) throw new IllegalStateException("Missing resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
