package com.icesolutions.tools.javadocaudit;

import java.nio.file.Files;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Runs every check over the parsed files and counts the documentation coverage. */
final class Auditor {
    /** Coverage of one package: API members, and how many of them have javadoc. */
    static final class PackageStats {
        final String name;
        int files, codeLines, api, documented;

        PackageStats(String name) {
            this.name = name;
        }
    }

    /** Everything the reports need. */
    static final class Result {
        List<SourceFile> files;
        List<Finding> findings;
        List<CopyPaste.Cluster> clusters;
        final Map<String, PackageStats> packages = new TreeMap<>();
        int api, documented, generated, parseErrors, notUtf8, javadocs, comments;
        /** Lines of the checked files (generated code left out). */
        int lines, codeLines, commentLines, blankLines, javadocLines;
        /** Declarations of each kind in the checked files; anonymous classes aren't counted. */
        final int[] kinds = new int[Decl.Kind.values().length];

        int count(Decl.Kind kind) {
            return kinds[kind.ordinal()];
        }
    }

    private final Settings settings;

    Auditor(Settings settings) {
        this.settings = settings;
    }

    Result run(List<SourceFile> files) {
        Result r = new Result();
        r.files = files;
        Index index = new Index(files);
        Findings out = new Findings(settings.disabled);
        DocChecks docs = new DocChecks(settings, index, out);
        CommentChecks comments = new CommentChecks(out);

        for (SourceFile f : files) {
            if (f.readError != null) {
                out.add(new Finding(Rule.PARSE_ERROR, f, 0, null, null, "Could not read the file: " + f.readError));
                continue;
            }
            if (f.generated) {
                r.generated++;
                continue;
            }
            r.comments += f.comments.size();
            for (Comment c : f.comments) {
                if (c.kind == Comment.Kind.JAVADOC) r.javadocs++;
            }
            if (!f.parseErrors.isEmpty()) {
                r.parseErrors++;
                Finding x = out.add(new Finding(Rule.PARSE_ERROR, f, lineOf(f.parseErrors.get(0)), null, null,
                        "Syntax error " + f.parseErrors.get(0) + (f.parseErrors.size() > 1 ? " (and more)" : "")));
                if (x != null) x.snippet = String.join("\n", f.parseErrors);
            }
            if (f.notUtf8) {
                r.notUtf8++;
                out.add(new Finding(Rule.NOT_UTF8, f, 0, null, null, "Not valid UTF-8: read as windows-1252"));
            }
            PackageStats ps = r.packages.computeIfAbsent(f.pkg, PackageStats::new);
            ps.files++;
            ps.codeLines += f.codeLines;
            r.lines += f.lines;
            r.codeLines += f.codeLines;
            r.commentLines += f.commentLines;
            r.blankLines += f.blankLines;
            r.javadocLines += f.javadocLines;
            for (Decl d : f.decls) {
                if (!d.anonymous) r.kinds[d.kind.ordinal()]++;
                docs.check(d);
                if (docs.inScope(d) && d.kind != Decl.Kind.PACKAGE && !DocChecks.exempt(d)) {
                    ps.api++;
                    r.api++;
                    if (d.doc != null && !d.doc.isEmpty()) {
                        ps.documented++;
                        r.documented++;
                    }
                }
            }
            comments.check(f);
        }

        Set<Decl> placeholders = new HashSet<>();
        for (Finding f : out.list) {
            if (f.rule == Rule.PLACEHOLDER && f.decl != null) placeholders.add(f.decl);
        }
        CopyPaste copies = new CopyPaste();
        copies.run(files, placeholders, out);
        r.clusters = copies.clusters;
        packageDocs(files, out);

        out.list.sort(Comparator.comparing((Finding f) -> f.path).thenComparingInt(f -> f.line)
                .thenComparing(f -> f.rule));
        r.findings = out.list;
        return r;
    }

    private static int lineOf(String error) {
        if (!error.startsWith("line ")) return 0;
        int colon = error.indexOf(':');
        try {
            return Integer.parseInt(error.substring(5, colon < 0 ? error.length() : colon).strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Folders with sources but neither a documented package-info.java nor a package.html. */
    private static void packageDocs(List<SourceFile> files, Findings out) {
        Map<String, SourceFile> firstInDir = new LinkedHashMap<>();
        Set<String> documented = new HashSet<>();
        for (SourceFile f : files) {
            if (f.readError != null) continue;
            String dir = f.dir();
            if (f.packageInfo) {
                for (Decl d : f.decls) {
                    if (d.kind == Decl.Kind.PACKAGE && d.doc != null && !d.doc.isEmpty()) documented.add(dir);
                }
                if (!documented.contains(dir)) firstInDir.putIfAbsent(dir, f);
            } else if (!f.generated && !f.decls.isEmpty()) {
                firstInDir.putIfAbsent(dir, f);
            }
        }
        for (Map.Entry<String, SourceFile> e : firstInDir.entrySet()) {
            String dir = e.getKey();
            SourceFile f = e.getValue();
            if (documented.contains(dir) || f.generated) continue;
            if (Files.exists(f.path.resolveSibling("package.html"))) continue;
            String pkg = f.pkg.isEmpty() ? "(default package)" : f.pkg;
            out.add(new Finding(Rule.MISSING_PACKAGE_DOC, dir.isEmpty() ? "./" : dir, f.pkg,
                    "Package " + pkg + " has no package-info.java"));
        }
    }
}
