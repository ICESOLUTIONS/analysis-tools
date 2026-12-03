package com.icesolutions.tools.javadocaudit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Plain-Java tests, no libraries. {@code mvn test} runs {@link #testAll()} (Surefire runs the public test methods of
 * plain classes); test.sh / test.bat run {@link #main}. Both run from the project folder, where the sample is.
 */
public final class JavadocAuditTest {
    private static int failed, passed;

    /** An empty "current folder", so that a settings file where the tests run doesn't count. */
    private static Path noConf;

    public static void main(String[] args) throws Exception {
        if (run() > 0) System.exit(1);
    }

    /** For Maven. */
    public void testAll() throws Exception {
        int f = run();
        if (f > 0) throw new AssertionError(f + " checks failed, see the FAILED lines above");
    }

    /** Runs every check, prints the result and returns the number of failed checks. */
    static int run() throws Exception {
        failed = 0;
        passed = 0;
        Path tmp = Files.createTempDirectory("javadoc-audit-test");
        noConf = Files.createDirectories(tmp.resolve("cwd"));
        try {
            lexer();
            words();
            excludes();
            settings();
            settingsFile(tmp);
            projectName(tmp);
            lineCounts();
            statistics(tmp);
            jsonIsSafeInScript();
            sample();
            sampleReport(tmp);
            encodings(tmp);
            visibilityAndOverrides(tmp);
            noFalseAlarms(tmp);
            copiedDescriptions(tmp);
            wrongDescriptions(tmp);
        } finally {
            try (Stream<Path> w = Files.walk(tmp)) {
                w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        System.out.println(passed + " checks passed, " + failed + " failed");
        return failed;
    }

    static void check(boolean ok, String what) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAILED: " + what);
        }
    }

    // ---- helpers ----

    static Settings parse(String[] args) {
        return Settings.parse(args, noConf);
    }

    static Settings parse(String[] args, Path currentFolder) {
        return Settings.parse(args, currentFolder);
    }

    static Auditor.Result audit(String... args) throws IOException, InterruptedException {
        Settings s = parse(args);
        s.threads = 2;
        List<SourceFile> files = new Extractor(s).extract(Main.find(s), n -> {});
        return new Auditor(s).run(files);
    }

    static void write(Path dir, String rel, String content) throws IOException {
        Path f = dir.resolve(rel);
        Files.createDirectories(f.getParent());
        Files.writeString(f, content, StandardCharsets.UTF_8);
    }

    /** Findings of a rule whose member label starts with the given text ("" for any). */
    static List<Finding> find(Auditor.Result r, Rule rule, String member) {
        List<Finding> out = new ArrayList<>();
        for (Finding f : r.findings) {
            if (f.rule == rule && f.member().startsWith(member)) out.add(f);
        }
        return out;
    }

    static boolean has(Auditor.Result r, Rule rule, String member) {
        return !find(r, rule, member).isEmpty();
    }

    static String dump(Auditor.Result r) {
        StringBuilder sb = new StringBuilder();
        for (Finding f : r.findings) sb.append("\n    ").append(f.path).append(':').append(f.line).append(' ').append(f.rule)
                .append(" [").append(f.member()).append("] ").append(f.message);
        return sb.toString();
    }

    // ---- units ----

    static void lexer() {
        String src = """
                class A {
                    String s = "not /* a comment */ // either";
                    char c = '"';
                    String t = \"""
                        /* inside a text block */
                        \""";
                    /**/ int empty;
                    // line one
                    /** doc */ void m() {}
                }
                """;
        List<Comment> cs = CommentLexer.lex(new SourceText(src, false));
        check(cs.size() == 3, "lexer finds 3 comments, not those in literals: " + cs.size());
        if (cs.size() == 3) {
            check(cs.get(0).kind == Comment.Kind.BLOCK, "/**/ is a block comment, not javadoc");
            check(cs.get(1).kind == Comment.Kind.LINE && cs.get(1).cleaned().equals("line one"), "line comment text");
            check(cs.get(2).kind == Comment.Kind.JAVADOC && cs.get(2).cleaned().equals("doc"), "javadoc text");
            check(cs.get(2).line == 9 && cs.get(2).ownLine, "javadoc line and own line");
        }
        SourceText bom = new SourceText("﻿class B {}", false);
        check(bom.content.startsWith("class"), "byte order mark is dropped");
    }

    static void words() {
        check(Words.split("getHTTPHeader").equals(List.of("get", "http", "header")), "split getHTTPHeader");
        check(Words.split("CUSTOMER_NAME").equals(List.of("customer", "name")), "split CUSTOMER_NAME");
        check(Words.split("utf8Reader").equals(List.of("utf", "8", "reader")), "split utf8Reader");
        check(Words.split("m_count").equals(List.of("m", "count")), "split m_count");
        check(Words.distance("praam", "param") == 1, "a swap of two letters is one edit");
        check(Words.distance("kitten", "sitting") == 3, "edit distance");
        check("lastName".equals(Words.closest("name", List.of("lastName", "id"))), "a shortened parameter name is found");
        check(Words.closest("foo", List.of("bar", "baz")) == null, "no guess for unrelated names");
        check(Words.abbreviates("ctl", "control") && !Words.abbreviates("ctl", "cable"), "abbreviations");
        check(DocChecks.endsWithAbbreviation("Closes it, i.e.") && !DocChecks.endsWithAbbreviation("Closes it."),
                "abbreviation at the end of a summary");
    }

    static void excludes() {
        Settings s = parse(new String[] {"x", "--exclude", "**/test/**", "--exclude", "gen/*.java"});
        check(Main.excluded(s, "src/test/Foo.java"), "**/test/** excludes a nested test folder");
        check(Main.excluded(s, "test/Foo.java"), "**/test/** excludes a test folder at the top");
        check(Main.excluded(s, "src/test/"), "a folder is excluded when the glob matches its content");
        check(!Main.excluded(s, "src/main/Foo.java"), "other files stay");
        check(Main.excluded(s, "gen/Bar.java") && !Main.excluded(s, "gen/sub/Bar.java"), "a single star stays in one folder");
    }

    static void settings() {
        Settings s = parse(new String[] {"a", "b", "--disable", "todo,mojibake", "--tags", "@ejb.bean,custom",
                "--visibility", "public", "--threads", "3", "--link", "vscode"});
        check(s.inputs.size() == 2, "two inputs");
        check(s.disabled.contains(Rule.TODO) && s.disabled.contains(Rule.MOJIBAKE), "--disable is case-insensitive");
        check(s.tags.contains("ejb.bean") && s.tags.contains("custom"), "--tags drops the @");
        Settings w = parse(new String[] {"x", "--tags", "ice.*"});
        check(w.allowsTag("ice.owner") && w.allowsTag("ice.since.release") && !w.allowsTag("ic") && !w.allowsTag("iceberg"),
                "a tag ending in * allows every tag that starts so");
        check(!w.allowsTag("ejb.bean") && !w.allowsTag("ice"), "only those");
        check(s.visibility == Decl.Visibility.PUBLIC && s.threads == 3, "--visibility and --threads");
        check(s.linkTemplate().equals("vscode://file/{path}:{line}"), "--link vscode");
        boolean threw = false;
        try {
            parse(new String[] {"a", "--disable", "NO_SUCH_RULE"});
        } catch (IllegalArgumentException e) {
            threw = e.getMessage().contains("NO_SUCH_RULE");
        }
        check(threw, "an unknown rule is an error");
        threw = false;
        try {
            parse(new String[] {});
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "no folder is an error");
    }

    static void settingsFile(Path tmp) throws Exception {
        Path dir = tmp.resolve("conf");
        write(dir, "p/A.java", "package p;\n\n/** A thing. */\npublic class A {\n    /**\n     * @param x the x\n     */\n"
                + "    public void m(int x) {}\n}\n");
        write(dir, "skip/B.java", "package skip;\n\npublic class B {}\n");
        write(dir, Settings.SETTINGS_FILE, """
                # allowed for now
                disable NO_DESCRIPTION

                disable = Tags without text, missing package doc
                --exclude **/skip/**
                visibility: public
                """);
        Settings s = parse(new String[] {dir.toString()});
        check(s.settingsFile != null && s.settingsFile.endsWith(Settings.SETTINGS_FILE), "the settings file in the folder is read");
        check(s.disabled.equals(java.util.EnumSet.of(Rule.NO_DESCRIPTION, Rule.EMPTY_TAG, Rule.MISSING_PACKAGE_DOC)),
                "rules are turned off by name, title or name with spaces: " + s.disabled);
        check(s.visibility == Decl.Visibility.PUBLIC && s.excludeGlobs.equals(List.of("**/skip/**")), "other options in the file");
        Auditor.Result r = audit(dir.toString());
        check(r.findings.isEmpty(), "the turned-off rules and excluded files give no findings:" + dump(r));

        Settings on = parse(new String[] {dir.toString(), "--enable", "No_Description", "--visibility", "private"});
        check(!on.disabled.contains(Rule.NO_DESCRIPTION) && on.disabled.contains(Rule.EMPTY_TAG), "--enable turns one back on");
        check(on.visibility == Decl.Visibility.PRIVATE, "the command line wins over the file");
        check(has(audit(dir.toString(), "--enable", "NO_DESCRIPTION"), Rule.NO_DESCRIPTION, "A"), "a rule turned back on finds again");

        Settings none = parse(new String[] {dir.toString(), "--no-config"});
        check(none.settingsFile == null && none.disabled.isEmpty(), "--no-config ignores the file");

        Path other = tmp.resolve("other.conf");
        Files.writeString(other, "disable TODO\n");
        Settings explicit = parse(new String[] {dir.toString(), "--config", other.toString()});
        check(explicit.disabled.equals(java.util.EnumSet.of(Rule.TODO)), "--config reads that file instead");

        Settings here = parse(new String[] {"src"}, dir);
        check(here.settingsFile != null, "a settings file in the current folder is read");

        Settings title = parse(new String[] {"x", "--no-config", "--disable", "\"Tags but no description\",todo"});
        check(title.disabled.equals(java.util.EnumSet.of(Rule.NO_DESCRIPTION, Rule.TODO)), "--disable takes a quoted title");

        Files.writeString(other, "disable TODO\nfrobnicate yes\n");
        String msg = "";
        try {
            parse(new String[] {dir.toString(), "--config", other.toString()});
        } catch (IllegalArgumentException e) {
            msg = e.getMessage();
        }
        check(msg.contains("line 2") && msg.contains("frobnicate"), "a bad line is reported with its number: " + msg);
        Files.writeString(other, "disable NO_SUCH_RULE\n");
        msg = "";
        try {
            parse(new String[] {dir.toString(), "--config", other.toString()});
        } catch (IllegalArgumentException e) {
            msg = e.getMessage();
        }
        check(msg.contains("line 1") && msg.contains("NO_SUCH_RULE"), "an unknown rule in the file is reported: " + msg);
        Files.writeString(other, "src/main\n");
        msg = "";
        try {
            parse(new String[] {dir.toString(), "--config", other.toString()});
        } catch (IllegalArgumentException e) {
            msg = e.getMessage();
        }
        check(msg.contains("command line"), "folders belong on the command line: " + msg);

        Map<String, Object> data = Report.data(r, s);
        boolean off = false;
        for (Object o : (List<?>) data.get("rules")) {
            List<?> rule = (List<?>) o;
            if (rule.get(0).equals("NO_DESCRIPTION")) off = Boolean.TRUE.equals(rule.get(6));
        }
        check(off, "the report marks the rule as off");
        check(data.get("notes").equals(s.describe()), "the report says what the settings change");
        check(s.describe().equals(List.of("Turned off: Tags without text, Tags but no description and No package documentation",
                "Left out: **/skip/**", "Javadoc required on public members only")), "the settings in words: " + s.describe());
        check(parse(new String[] {"x", "--no-config"}).describe().isEmpty(), "default settings need no words");
    }

    static void projectName(Path tmp) throws Exception {
        check(Settings.projectName(Path.of("/work/shop/src/main/java")).equals("shop"), "src/main/java is skipped");
        check(Settings.projectName(Path.of("/svn/shop/trunk")).equals("shop"), "trunk is skipped");
        check(Settings.projectName(Path.of("/svn/shop/branches/release-2")).equals("shop-release-2"), "a branch keeps its project");
        check(Settings.projectName(Path.of("samples/legacy-shop")).equals("legacy-shop"), "a plain folder is the project");
        Settings one = parse(new String[] {"/work/shop/src", "--no-config"});
        check(one.report().equals(Path.of("/work/shop/src/shop-javadoc-audit.html")),
                "the report is named after the project and goes in the folder that is checked: " + one.report());
        Settings two = parse(new String[] {"/work/shop/src", "/work/billing", "--no-config"});
        check(two.projectName().equals("shop + billing") && two.report().equals(Path.of("/work/shop/src/shop-billing-javadoc-audit.html")),
                "two projects: " + two.projectName() + ", " + two.report());
        Settings named = parse(new String[] {"/work/shop/src", "--name", "Shop <v2>", "-o", tmp.resolve("n.html").toString()});
        check(named.projectName().equals("Shop <v2>") && Settings.fileName(named.projectName()).equals("Shop-v2"), "--name");
        Settings fs = parse(new String[] {"samples/legacy-shop"});
        List<SourceFile> files = new Extractor(fs).extract(Main.find(fs), n -> {});
        Report.write(new Auditor(fs).run(files), named, named.report());
        String html = Files.readString(named.report());
        check(html.contains("<title>Shop &lt;v2&gt; · Javadoc audit</title>"), "the browser title leads with the project");
        check(html.contains("<h1>Shop &lt;v2&gt; "), "the page heading is the project");
    }

    static void lineCounts() {
        SourceFile f = new SourceFile(Path.of("A.java"), "A.java");
        String src = "class A {\n// note\n\n/** doc\n * more */ int x; // and code\n  /* end */  \n}";
        Extractor.countLines(f, src, CommentLexer.lex(new SourceText(src, false)));
        check(f.lines == 7 && f.codeLines == 3 && f.commentLines == 3 && f.blankLines == 1 && f.javadocLines == 2,
                "code, comment, blank and javadoc lines: " + f.lines + " " + f.codeLines + " " + f.commentLines + " "
                        + f.blankLines + " " + f.javadocLines);
        String crlf = "class B {\r\n}\r\n";
        Extractor.countLines(f, crlf, CommentLexer.lex(new SourceText(crlf, false)));
        check(f.lines == 2 && f.codeLines == 2, "CRLF, and the line break at the end is no extra line");
        Extractor.countLines(f, "", List.of());
        check(f.lines == 0, "an empty file has no lines");
    }

    static void statistics(Path tmp) throws Exception {
        Path dir = tmp.resolve("stats");
        write(dir, "p/A.java", """
                package p;

                /** A. */
                public class A {
                    /** X. */
                    public int x, y;

                    /** Makes one. */
                    public A() {}

                    /** Runs. */
                    public void run() {
                        Runnable r = new Runnable() {
                            public void run() {}
                        };
                    }

                    /** Inner. */
                    public interface I {
                        /** Does. */
                        void m();
                    }

                    /** Kinds. */
                    public enum E { ONE, TWO }

                    /** Point. */
                    public record R(int a) {}
                }
                """);
        write(dir, "q/Gen.java", "// DO NOT EDIT: generated\npackage q;\npublic class Gen { void a() {} }\n");
        Auditor.Result r = audit(dir.toString(), "--no-config");
        check(r.count(Decl.Kind.CLASS) == 1 && r.count(Decl.Kind.INTERFACE) == 1 && r.count(Decl.Kind.ENUM) == 1
                && r.count(Decl.Kind.RECORD) == 1, "types are counted, the anonymous class and generated code aren't");
        check(r.count(Decl.Kind.METHOD) == 3 && r.count(Decl.Kind.CONSTRUCTOR) == 1 && r.count(Decl.Kind.FIELD) == 2
                && r.count(Decl.Kind.ENUM_CONSTANT) == 2, "methods (the anonymous class's too), constructors, fields, constants: "
                + r.count(Decl.Kind.METHOD) + " " + r.count(Decl.Kind.CONSTRUCTOR) + " " + r.count(Decl.Kind.FIELD));
        check(r.lines == 29 && r.codeLines + r.commentLines + r.blankLines == r.lines && r.packages.size() == 1,
                "lines of the checked files only: " + r.lines);
        Map<String, Object> data = Report.data(r, parse(new String[] {dir.toString(), "--no-config"}));
        check(((Map<?, ?>) data.get("stats")).get("codeLines").equals(r.codeLines), "the report has the line counts");
    }

    static void jsonIsSafeInScript() {
        String j = Json.write(Map.of("t", "</script><!-- &   \"q\""));
        check(!j.contains("</") && !j.contains("<!--") && !j.contains("&"), "JSON can't close the script element: " + j);
        check(j.contains("\\\"q\\\""), "quotes are escaped");
    }

    // ---- the sample code base ----

    static void sample() throws Exception {
        Auditor.Result r = audit("samples/legacy-shop");
        String[][] expected = {
                {"PLACEHOLDER", "Customer"}, {"VCS_KEYWORD", "Customer"},
                {"DESCRIBES_OTHER", "Customer.getLastName()"}, {"CONTRADICTS", "Customer.setLastName(String)"},
                {"PARAM_UNKNOWN", "Customer.setLastName(String)"}, {"MISSING_JAVADOC", "Customer.getEmail()"},
                {"NOT_JAVADOC", "Customer.setEmail(String)"}, {"SUMMARY_CUT", "Customer.getFullName()"},
                {"DUPLICATE_TAG", "Customer.getFullName()"}, {"JAVADOC_IGNORED", "Customer.equals(Object)"},
                {"NAMES_OTHER_CLASS", "CustomerService"}, {"COPIED_DESCRIPTION", "CustomerService"},
                {"NAMES_OTHER_CLASS", "CustomerService.CustomerService()"}, {"PLACEHOLDER", "CustomerService.find(int)"},
                {"PLACEHOLDER", "CustomerService.save(Customer)"}, {"MALFORMED", "CustomerService.store(Customer)"},
                {"HTML_OUTDATED", "CustomerService.store(Customer)"}, {"TAG_TYPO", "CustomerService.store(Customer)"},
                {"HTML_UNBALANCED", "CustomerService.delete(Customer)"}, {"DEPRECATION", "CustomerService.delete(Customer)"},
                {"EMPTY_JAVADOC", "Item"}, {"INHERITDOC_MISUSE", "Item.Item(String)"},
                {"DESCRIBES_OTHER", "Item.getName()"}, {"COPIED_DESCRIPTION", "Item.getName()"},
                {"RETURN_ON_VOID", "Item.setName(String)"}, {"CONTRADICTS", "Item.applyDiscount(int)"},
                {"MISSING_PARAM", "Item.applyDiscount(int)"}, {"MOJIBAKE", "Item.setPrice(BigDecimal)"},
                {"NO_DESCRIPTION", "Item.priceWithVat(BigDecimal)"}, {"TODO", "Item.find(String)"},
                {"TRIVIAL", "JdbcRepository"}, {"THROWS_NOT_DECLARED", "JdbcRepository.connect()"},
                {"PARAMS_STALE", "OrderService.placeOrder("}, {"THROWS_NOT_DECLARED", "OrderService.placeOrder("},
                {"RETURN_ON_VOID", "OrderService.cancel(long)"}, {"TRIVIAL", "OrderService.processOrder(long)"},
                {"BROKEN_LINK", "OrderService.getTotal(long)"}, {"MISSING_THROWS", "OrderService.copyOrderFile("},
                {"DESCRIBES_OTHER", "OrderService.copyOrderFile("}, {"UNKNOWN_TAG", "Repository"},
                {"SUMMARY_CUT", "Repository.loadAll()"}, {"TAG_TYPO", "Repository.save(T)"},
                {"UNKNOWN_TAG", "Repository.save(T)"}, {"MALFORMED", "Repository.delete(T)"},
                {"TRIVIAL", "Repository.delete(T)"}, {"SUMMARY_CUT", "Shop.close()"},
        };
        for (String[] e : expected) {
            check(has(r, Rule.valueOf(e[0]), e[1]), "sample: " + e[0] + " on " + e[1]);
        }
        String[][] inFile = {
                {"Shop.java", "STRAY_JAVADOC"}, {"Shop.java", "VCS_KEYWORD"}, {"Shop.java", "CHANGE_LOG"},
                {"Shop.java", "JAVADOC_IGNORED"}, {"Shop.java", "COMMENTED_OUT_CODE"},
                {"CustomerService.java", "COMMENTED_OUT_CODE"}, {"CustomerService.java", "PLACEHOLDER"},
                {"Repository.java", "PLACEHOLDER"}, {"LegacyUtil.java", "NOT_UTF8"}, {"LegacyUtil.java", "PARSE_ERROR"},
        };
        for (String[] e : inFile) {
            boolean found = false;
            for (Finding f : r.findings) {
                if (f.path.endsWith("/" + e[0]) && f.rule == Rule.valueOf(e[1])) found = true;
            }
            check(found, "sample: " + e[1] + " in " + e[0]);
        }
        check(has(r, Rule.MISSING_PACKAGE_DOC, ""), "sample: package without package-info");

        // the original of a copied description isn't blamed
        check(!has(r, Rule.COPIED_DESCRIPTION, "OrderService"), "sample: the original OrderService isn't reported");
        check(!has(r, Rule.COPIED_DESCRIPTION, "Item.getPrice()"), "sample: the original getPrice isn't reported");

        // well documented code is clean, generated code is skipped
        List<String> util = new ArrayList<>(), generated = new ArrayList<>();
        for (Finding f : r.findings) {
            if (f.path.contains("/util/")) util.add(f.rule + " " + f.member() + " " + f.message);
            if (f.path.contains("/generated/")) generated.add(f.rule + " " + f.member());
        }
        check(util.isEmpty(), "sample: no findings in the clean util package: " + util);
        check(generated.isEmpty(), "sample: generated code is skipped: " + generated);
        check(r.generated == 1, "sample: one generated file");

        Auditor.Result all = audit("samples/legacy-shop", "--include-generated");
        check(all.generated == 0 && all.api > r.api, "--include-generated checks generated code too");

        Auditor.Result off = audit("samples/legacy-shop", "--disable", "MISSING_JAVADOC,TODO");
        check(!has(off, Rule.MISSING_JAVADOC, "") && !has(off, Rule.TODO, ""), "--disable leaves the rules out");
        check(off.findings.size() < r.findings.size(), "fewer findings with rules off");
    }

    static void sampleReport(Path tmp) throws Exception {
        Settings s = parse(new String[] {"samples/legacy-shop"});
        List<SourceFile> files = new Extractor(s).extract(Main.find(s), n -> {});
        Auditor.Result r = new Auditor(s).run(files);
        Path out = tmp.resolve("report.html");
        Report.write(r, s, out);
        String html = Files.readString(out);
        check(html.startsWith("<!DOCTYPE html>") || html.startsWith("<!doctype html>"), "report is an HTML page");
        int data = html.indexOf("type=\"application/json\"");
        check(data > 0, "report embeds its data");
        int end = html.indexOf("</script>", data);
        check(end > 0 && !html.substring(data, end).contains("</"), "embedded data can't break out of its script element");
        check(!html.contains("src=\"http") && !html.contains("href=\"http"), "report is self-contained");
        check(html.contains("DESCRIBES_OTHER") && html.contains("getLastName"), "report lists the findings");
    }

    // ---- small code bases ----

    static void encodings(Path tmp) throws Exception {
        Path dir = tmp.resolve("enc");
        Files.createDirectories(dir.resolve("p"));
        String java = "package p;\n/** Præsenterer øl og ål. */\npublic class Danish {}\n";
        Files.write(dir.resolve("p/Danish.java"), java.getBytes(SourceText.WINDOWS_1252));
        Files.write(dir.resolve("p/Bom.java"), ("﻿" + java.replace("Danish", "Bom")).getBytes(StandardCharsets.UTF_8));
        Auditor.Result r = audit(dir.toString());
        check(has(r, Rule.NOT_UTF8, "") && find(r, Rule.NOT_UTF8, "").size() == 1, "a windows-1252 file is reported once");
        check(!has(r, Rule.MOJIBAKE, ""), "windows-1252 letters are read correctly, not as garbage");
        check(!has(r, Rule.PARSE_ERROR, ""), "a BOM is no syntax error");
        Auditor.Result forced = audit(dir.toString(), "--encoding", "windows-1252", "--disable", "PARSE_ERROR");
        check(!has(forced, Rule.NOT_UTF8, ""), "--encoding reads every file in that encoding");
    }

    static void visibilityAndOverrides(Path tmp) throws Exception {
        Path dir = tmp.resolve("vis");
        write(dir, "p/package-info.java", "/** Things. */\npackage p;\n");
        write(dir, "p/Base.java", """
                package p;

                /** The base. */
                public abstract class Base implements Runnable {
                    /**
                     * Does the work.
                     *
                     * @param n how much
                     */
                    public abstract void work(int n);
                }
                """);
        write(dir, "p/Impl.java", """
                package p;

                import javax.transaction.Transaction;

                /** An implementation. */
                public class Impl extends Base {
                    public void work(int n) {}
                    public void run() {}
                    public String toString() { return ""; }
                    public void undocumented() {}
                    void packagePrivate() {}
                    private void hidden() {}

                    /** Adapts a transaction of the container. */
                    public class Adapter implements Transaction {
                        /** {@inheritDoc} */
                        public void commit() {}
                    }
                }
                """);
        // a class of the code base with the same simple name as the imported one
        write(dir, "p/Transaction.java", "package p;\n\n/** Ours. */\npublic interface Transaction {\n"
                + "    /** Begins it. */\n    void begin();\n}\n");
        Auditor.Result r = audit(dir.toString());
        check(!has(r, Rule.MISSING_JAVADOC, "Impl.work(int)"), "a method overriding one in the code base needs no javadoc");
        check(!has(r, Rule.MISSING_JAVADOC, "Impl.run()"), "a method of a well-known interface needs no javadoc");
        check(!has(r, Rule.MISSING_JAVADOC, "Impl.toString()"), "an Object method needs no javadoc");
        check(has(r, Rule.MISSING_JAVADOC, "Impl.undocumented()"), "a new public method needs javadoc");
        check(!has(r, Rule.MISSING_JAVADOC, "Impl.packagePrivate()"), "package-private is out of scope by default");
        check(!has(r, Rule.INHERITDOC_MISUSE, "Impl.Adapter.commit()"),
                "an imported interface isn't mixed up with a code base type of the same name");
        check(!has(r, Rule.MISSING_PACKAGE_DOC, ""), "package-info.java documents the package");
        Auditor.Result all = audit(dir.toString(), "--visibility", "private");
        check(has(all, Rule.MISSING_JAVADOC, "Impl.packagePrivate()") && has(all, Rule.MISSING_JAVADOC, "Impl.hidden()"),
                "--visibility private checks every member");
    }

    /** Good comments that look suspicious to a naive check. */
    static void noFalseAlarms(Path tmp) throws Exception {
        Path dir = tmp.resolve("fine");
        write(dir, "p/package-info.java", "/** Shapes. */\npackage p;\n");
        write(dir, "p/Shape.java", """
                package p;

                import java.io.IOException;
                import java.util.List;

                /**
                 * A rounded rectangle, i.e.&nbsp;a box with round corners.
                 *
                 * @see List
                 * @ice.owner Team Shapes
                 * @ice.since.release 4.2
                 * @company internal
                 */
                public class Shape {
                    /** The width of the shape. */
                    private int width;
                    /** The width of the arc that rounds off the corners. */
                    private int arcWidth;
                    /** The time-to-live of the cached outline. */
                    private int timeToLive;
                    /** Table initialization and resizing control. */
                    private int sizeCtl;
                    /** Value of the MODE field for drawn shapes. */
                    public static final int MODE_DRAW = 1;
                    /** Value of the MODE field for drawn shapes, and more. */
                    public static final int MODE_FILL = 2;

                    /**
                     * Returns the width of the arc.
                     *
                     * @return the arc width
                     */
                    public int getArcWidth() {
                        return arcWidth;
                    }

                    /**
                     * Returns the time-to-live.
                     *
                     * @return the TTL in seconds
                     */
                    public int getTTL() {
                        return timeToLive;
                    }

                    /**
                     * Returns the stream pointer to its previous position.
                     */
                    public void rewind() {}

                    /**
                     * Gets called when the shape changes.
                     *
                     * @param width the new width
                     */
                    public void setWidth(int width) {
                        this.width = width;
                    }

                    /**
                     * Returns the width.
                     *
                     * @return the width
                     */
                    public int getWidth() {
                        return width;
                    }

                    /**
                     * Returns a shape whose size is {@code (this + other)}.
                     *
                     * @param other the shape to add
                     * @return the sum
                     */
                    public Shape add(Shape other) {
                        return this;
                    }

                    /**
                     * Returns a shape whose size is {@code (this - other)}.
                     *
                     * @param other the shape to subtract
                     * @return the difference
                     */
                    public Shape subtract(Shape other) {
                        return this;
                    }

                    /**
                     * Writes the outline. See {@link #getWidth()} and {@link #add(Shape)}.
                     *
                     * @param out where to write
                     * @throws IOException if writing fails
                     * @throws IllegalStateException if there is no outline
                     */
                    public void write(Appendable out) throws IOException {
                        out.append("x");
                    }

                    /**
                     * Moves the shape.
                     *
                     * @param listener the Runnable whose run() method is called afterwards
                     * @param runnable another task
                     */
                    public void move(Runnable listener, Runnable runnable) {}
                }
                """);
        write(dir, "p/ShapeImpl.java", """
                package p;

                /** Shape implementation for the outline renderer. */
                public class ShapeImpl extends Shape {
                    /** Creates a new ShapeImpl. */
                    public ShapeImpl() {}
                }
                """);
        // the context says what the words refer to: the class name, the type, the method
        write(dir, "p/FilterParser.java", """
                package p;

                import java.util.List;
                import java.util.Map;

                /** Parses filters. */
                public class FilterParser {
                    /** The filters found so far. */
                    private List<String> m_filters;
                    /** The conditions of each prefix. */
                    private List<String> m_conditions;
                    /** The filter descriptor value. */
                    private String m_target;
                    /** The conditions per prefix. */
                    private Map<String, List<Condition>> m_lookup;

                    /**
                     * Makes the parser of a command.
                     *
                     * @param command the command name
                     * @param node the command XML DOM
                     * @return the command parser
                     */
                    public CommandParser getParser(String command, Object node) {
                        return null;
                    }

                    /** What a filter must meet. */
                    public interface Condition {
                    }

                    /** Parses a command. */
                    public interface CommandParser {
                    }
                }
                """);
        Auditor.Result r = audit(dir.toString(), "--tags", "ice.*,company");
        check(r.findings.isEmpty(), "good comments give no findings:" + dump(r));
    }

    static void copiedDescriptions(Path tmp) throws Exception {
        Path dir = tmp.resolve("copy");
        write(dir, "p/package-info.java", "/** Points. */\npackage p;\n");
        write(dir, "p/Point.java", """
                package p;

                /** A point. */
                public class Point {
                    /**
                     * Returns the x coordinate of the point.
                     *
                     * @return x
                     */
                    public int getX() {
                        return 0;
                    }

                    /**
                     * Returns the x coordinate of the point.
                     *
                     * @return y
                     */
                    public int getY() {
                        return 0;
                    }

                    /**
                     * Sets the x coordinate of the point.
                     *
                     * @param x the new x
                     */
                    public void setX(int x) {}

                    /**
                     * Moves the point by the given distance in both directions.
                     *
                     * @param d the distance
                     */
                    public void move(int d) {}

                    /**
                     * Moves the point by the given distance in both directions.
                     *
                     * @param d the distance
                     */
                    public void move(long d) {}
                }
                """);
        // parallel classes: the same job in different contexts, several descriptions shared on purpose
        write(dir, "p/ReportFile.java", """
                package p;

                /** Writes reports to a file. */
                public class ReportFile {
                    /** The name appended to the report file. */
                    protected String m_title;
                    /** The date format appended to the report file. */
                    protected String m_rollover;
                    /** The folder used for the files. */
                    protected String m_dir;
                }
                """);
        write(dir, "p/ReportMail.java", """
                package p;

                /** Sends reports by mail. */
                public class ReportMail {
                    /** The name appended to the report file. */
                    protected String m_reportTitle;
                    /** The date format appended to the report file. */
                    protected String m_reportDateFormat;
                    /** The folder used for the files. */
                    protected String m_spoolDir;
                }
                """);
        // a lone copy from another class, where it fits that class's member only
        write(dir, "p/Order.java", """
                package p;

                /** An order. */
                public class Order {
                    /** The delivery address of the customer who ordered. */
                    protected String m_deliveryAddress;
                }
                """);
        write(dir, "p/Invoice.java", """
                package p;

                /** An invoice. */
                public class Invoice {
                    /** The delivery address of the customer who ordered. */
                    protected String m_dueDate;
                }
                """);
        Auditor.Result r = audit(dir.toString());
        List<Finding> copied = find(r, Rule.COPIED_DESCRIPTION, "");
        check(copied.size() == 2 && copied.get(0).member().equals("Invoice.m_dueDate") && copied.get(1).member().equals("Point.getY()"),
                "the copy that doesn't fit its name is reported, in one class and across files, not in parallel classes:" + dump(r));
        check(copied.size() == 2 && copied.get(1).message.contains("getX") && copied.get(0).message.contains("Order.m_deliveryAddress"),
                "the message names the original");
        check(Words.baseName("m_reportTitle").equals("reportTitle") && Words.baseName("fName").equals("name")
                && Words.baseName("_count").equals("count") && Words.baseName("mode").equals("mode")
                && Words.baseName("MAX_SIZE").equals("MAX_SIZE") && Words.baseName("sum").equals("sum"),
                "naming prefixes are dropped");
    }

    static void wrongDescriptions(Path tmp) throws Exception {
        Path dir = tmp.resolve("wrong");
        write(dir, "p/package-info.java", "/** Orders. */\npackage p;\n");
        write(dir, "p/Order.java", """
                package p;

                import java.io.IOException;

                /** An order. */
                public class Order {
                    private String customerName;
                    private String productName;

                    /**
                     * Returns the product name that was ordered.
                     *
                     * @return the name
                     */
                    public String getCustomerName() {
                        return customerName;
                    }

                    /**
                     * Returns the product name that was ordered.
                     *
                     * @return the name
                     */
                    public String getProductName() {
                        return productName;
                    }

                    /**
                     * Copies the order.
                     *
                     * @param source the target file
                     * @param target where to
                     * @parma extra nothing
                     * @return nothing
                     * @throws IOException never
                     */
                    public void copy(String source, String target) {}

                    /**
                     * Sets the total, see {@link #total()} and {@link #getTotl()}.
                     *
                     * @param total the total
                     * @param currency the currency
                     */
                    public void setTotal(int total) {}

                    /**
                     * Returns the total.
                     *
                     * @return the total
                     */
                    public int total() {
                        return 0;
                    }
                }
                """);
        write(dir, "p/Invoice.java", """
                package p;

                /** Creates a new Order. */
                public class Invoice {
                    /** Constructs an Order for printing. */
                    public Invoice() {}
                }
                """);
        Auditor.Result r = audit(dir.toString());
        check(has(r, Rule.DESCRIBES_OTHER, "Order.getCustomerName()"), "getter described as another property");
        check(has(r, Rule.COPIED_DESCRIPTION, "Order.getCustomerName()"), "copied getter description");
        check(!has(r, Rule.COPIED_DESCRIPTION, "Order.getProductName()"), "the original getter isn't blamed");
        check(has(r, Rule.DESCRIBES_OTHER, "Order.copy("), "@param source described as the other parameter");
        check(has(r, Rule.TAG_TYPO, "Order.copy("), "@parma is a typo of @param");
        check(has(r, Rule.RETURN_ON_VOID, "Order.copy("), "@return on a void method");
        check(has(r, Rule.THROWS_NOT_DECLARED, "Order.copy("), "@throws a checked exception the method doesn't declare");
        check(has(r, Rule.PARAM_UNKNOWN, "Order.setTotal(int)"), "@param for a parameter that isn't there");
        check(has(r, Rule.BROKEN_LINK, "Order.setTotal(int)"), "{@link} to a member that isn't there");
        check(find(r, Rule.BROKEN_LINK, "Order.setTotal(int)").size() == 1, "{@link} to an existing member is fine");
        check(has(r, Rule.NAMES_OTHER_CLASS, "Invoice"), "class described as another class");
        check(has(r, Rule.NAMES_OTHER_CLASS, "Invoice.Invoice()"), "constructor described as another class's");
    }
}
