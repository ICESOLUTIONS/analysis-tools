package com.icesolutions.tools.codehealth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageGraphTest {

    private static FileReport java(String path, String src) {
        return FileAnalyzer.analyze(path, src, Language.JAVA, new Thresholds());
    }

    @Test
    void extractsPackageImportsQualifiedNamesAndTypes() {
        FileReport r = java("A.java", """
            package dk.ice.glacier.web;

            import java.util.List;
            import dk.ice.glacier.service.*;
            import static dk.ice.glacier.util.Numbers.round2;

            public abstract class A implements dk.ice.glacier.api.Api {
                interface Inner { }
                record R(int x) { }
                Object o = dk.ice.glacier.domain.Order.class;
            }
            """);
        assertEquals("dk.ice.glacier.web", r.packageName);
        assertEquals(3, r.typeCount);
        assertEquals(2, r.abstractTypeCount);
        List<String> refs = r.refs.stream().map(x -> x.kind() + " " + x.target()).toList();
        assertTrue(refs.contains("IMPORT java.util.List"));
        assertTrue(refs.contains("WILDCARD_IMPORT dk.ice.glacier.service"));
        assertTrue(refs.contains("STATIC_IMPORT dk.ice.glacier.util.Numbers.round2"));
        assertTrue(refs.contains("QUALIFIED_NAME dk.ice.glacier.api.Api"));
        assertTrue(refs.contains("QUALIFIED_NAME dk.ice.glacier.domain.Order.class"));
    }

    @Test
    void resolvesReferencesToLongestInternalPackage() {
        Set<String> internal = Set.of("a.b", "a.b.c");
        assertEquals("a.b.c", PackageGraph.resolveJava(new FileReport.Ref("a.b.c.Foo", 1, FileReport.Ref.Kind.IMPORT), internal));
        assertEquals("a.b", PackageGraph.resolveJava(new FileReport.Ref("a.b.Outer.Inner", 1, FileReport.Ref.Kind.IMPORT), internal));
        assertEquals("a.b.c", PackageGraph.resolveJava(new FileReport.Ref("a.b.c", 1, FileReport.Ref.Kind.WILDCARD_IMPORT), internal));
        assertNull(PackageGraph.resolveJava(new FileReport.Ref("java.util.List", 1, FileReport.Ref.Kind.IMPORT), internal));
        // qualified names in code must continue with a type: a.b.c.helper() is a field/method chain, not a type
        assertNull(PackageGraph.resolveJava(new FileReport.Ref("a.b.c.helper", 1, FileReport.Ref.Kind.QUALIFIED_NAME), internal));
        assertEquals("a.b.c", PackageGraph.resolveJava(new FileReport.Ref("a.b.c.Helper.run", 1, FileReport.Ref.Kind.QUALIFIED_NAME), internal));
    }

    @Test
    void findsTwoWayDependenciesAndCycles() {
        List<FileReport> reports = new ArrayList<>(List.of(
            java("web/W.java", "package app.web; import app.service.S; class W { }"),
            java("service/S.java", "package app.service; import app.web.W; import app.repo.R; class S { }"),
            java("repo/R.java", "package app.repo; import app.domain.D; class R { }"),
            java("domain/D.java", "package app.domain; class D { app.service.S s; }"),
            java("util/U.java", "package app.util; class U { }"),
            java("x/X.java", "package app.x; import app.util.U; class X { }")));
        PackageGraph g = PackageGraph.build(reports).get(0);
        assertEquals(6, g.nodes.size());
        assertEquals(1, g.twoWay.size());
        assertEquals("app.service", g.twoWay.get(0).forward().from);
        assertEquals("app.web", g.twoWay.get(0).forward().to);
        assertEquals(1, g.cycles.size());
        assertEquals(List.of("app.domain", "app.repo", "app.service", "app.web"), g.cycles.get(0).packages());
        assertEquals(-1, g.nodes.get("app.util").cycleGroup);
        PackageGraph.Node util = g.nodes.get("app.util");
        assertEquals(1, util.afferent());
        assertEquals(0.0, util.instability());
        assertFalse(g.nodes.get("app.x").out.get("app.util").cyclic);
        assertTrue(g.nodes.get("app.repo").out.get("app.domain").cyclic);
    }

    @Test
    void suggestsCheapestDependenciesToBreakACycleGroup() {
        // same structure as samples/glacier: web<->service, domain<->service, service->api->domain, service->repo->domain
        List<FileReport> reports = List.of(
            java("api/A.java", "package g.api; import g.domain.Order; interface A { }"),
            java("domain/O.java", "package g.domain; import g.service.Price; class Order { }"),
            java("repo/R.java", "package g.repo; import g.domain.Order; class R { }"),
            java("service/S.java", "package g.service; import g.api.A; import g.domain.Order; import g.repo.R;"
                + " import g.web.Session; class S { }"),
            java("web/W.java", "package g.web; import g.domain.Order; import g.service.S; import g.service.Price; class W { }"));
        PackageGraph g = PackageGraph.build(reports).get(0);
        assertEquals(1, g.cycles.size());
        PackageGraph.Cycle cy = g.cycles.get(0);
        assertEquals(2, cy.twoWay().size());
        assertEquals(9, cy.internalEdges());
        List<String> cuts = cy.cuts().stream().map(e -> e.from + "->" + e.to).toList();
        assertEquals(List.of("g.domain->g.service", "g.service->g.web"), cuts);
        assertEquals(2, cy.cutReferences());
    }

    @Test
    void removingTheSuggestedCutsAlwaysLeavesNoCycles() {
        java.util.Random random = new java.util.Random(42);
        for (int round = 0; round < 60; round++) {
            int n = 3 + random.nextInt(12); // covers both the exact (<= 8) and the greedy (> 8) algorithm
            List<FileReport> reports = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                StringBuilder src = new StringBuilder("package p.n" + i + ";");
                for (int j = 0; j < n; j++) {
                    if (i != j && random.nextInt(100) < 35) {
                        int refs = 1 + random.nextInt(3);
                        for (int r = 0; r < refs; r++) {
                            src.append(" import p.n").append(j).append(".T").append(r).append(';');
                        }
                    }
                }
                reports.add(java("n" + i + "/T.java", src + " class T { }"));
            }
            List<PackageGraph> graphs = PackageGraph.build(reports);
            if (graphs.isEmpty()) {
                continue;
            }
            PackageGraph g = graphs.get(0);
            java.util.Set<String> cut = new java.util.HashSet<>();
            g.cycles.forEach(c -> c.cuts().forEach(e -> cut.add(e.from + ">" + e.to)));
            // rebuild without the cut dependencies: no cycles may remain
            List<PackageGraph> after = PackageGraph.build(withoutCuts(reports, cut, null));
            assertTrue(after.isEmpty() || after.get(0).cycles.isEmpty(), "round " + round + " still has cycles");
            // minimality: putting any single cut back re-creates a cycle, so no suggested removal is wasted
            for (String keep : cut) {
                List<PackageGraph> one = PackageGraph.build(withoutCuts(reports, cut, keep));
                assertTrue(!one.isEmpty() && !one.get(0).cycles.isEmpty(), "round " + round + ": cut " + keep + " is unnecessary");
            }
        }
    }

    /** Copies of the reports without the references behind the cut dependencies (except {@code keep}). */
    private static List<FileReport> withoutCuts(List<FileReport> reports, java.util.Set<String> cut, String keep) {
        List<FileReport> pruned = new ArrayList<>();
        for (FileReport r : reports) {
            FileReport copy = new FileReport(r.path, r.language);
            copy.packageName = r.packageName;
            for (FileReport.Ref ref : r.refs) {
                String dep = r.packageName + ">" + ref.target().substring(0, ref.target().lastIndexOf('.'));
                if (!cut.contains(dep) || dep.equals(keep)) {
                    copy.refs.add(ref);
                }
            }
            pruned.add(copy);
        }
        return pruned;
    }

    @Test
    void cleanLayeringHasNoCycles() {
        List<FileReport> reports = List.of(
            java("a/A.java", "package p.a; import p.b.B; class A { }"),
            java("b/B.java", "package p.b; import p.c.C; class B { }"),
            java("c/C.java", "package p.c; class C { }"));
        PackageGraph g = PackageGraph.build(reports).get(0);
        assertTrue(g.twoWay.isEmpty());
        assertTrue(g.cycles.isEmpty());
        assertEquals(2, g.edgeCount());
    }

    @Test
    void javaScriptDirectoriesViaRelativeImports(@TempDir Path dir) throws IOException {
        Files.createDirectories(dir.resolve("src/ui"));
        Files.createDirectories(dir.resolve("src/api"));
        Files.writeString(dir.resolve("src/ui/view.js"), "import { get } from '../api/client.js';\nimport React from 'react';\n");
        Files.writeString(dir.resolve("src/api/client.js"), "const ui = require('../ui/view');\nexport const get = () => 1;\n");
        Files.writeString(dir.resolve("src/main.js"), "import('./ui/view.js');\n");

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buf, true, StandardCharsets.UTF_8);
        int code = CodeHealth.run(new String[] {"--fail-on-cycles", "--no-color", dir.toString()}, out, out);
        String text = buf.toString(StandardCharsets.UTF_8);
        assertEquals(1, code, text);
        assertTrue(text.contains("JavaScript package dependencies"), text);
        assertTrue(text.contains("src/api  <->  src/ui"), text);
        assertTrue(text.contains("FAILED: 1 package cycle group(s), 1 two-way dependency"), text);
    }

    @Test
    void htmlReportOpensInBrowserUnlessDisabled(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("A.java"), "class A { }\n");
        Path html = dir.resolve("r.html");
        List<Path> opened = new ArrayList<>();
        BrowserOpener.Opener original = BrowserOpener.opener;
        BrowserOpener.opener = file -> {
            opened.add(file);
            return null;
        };
        try {
            PrintStream sink = new PrintStream(new ByteArrayOutputStream());
            CodeHealth.run(new String[] {"-f", "html", "-o", html.toString(), dir.toString()}, sink, sink);
            if (BrowserOpener.skipReason() == null) {
                assertEquals(List.of(html), opened);
            }
            opened.clear();
            CodeHealth.run(new String[] {"-f", "html", "--no-open", "-o", html.toString(), dir.toString()}, sink, sink);
            CodeHealth.run(new String[] {"-f", "json", "-o", dir.resolve("r.json").toString(), dir.toString()}, sink, sink);
            assertTrue(opened.isEmpty(), "--no-open and non-HTML formats must not open a browser");
        } finally {
            BrowserOpener.opener = original;
        }
    }

    @Test
    void htmlReportIsSelfContained(@TempDir Path dir) throws IOException {
        Files.createDirectories(dir.resolve("src/a"));
        Files.createDirectories(dir.resolve("src/b"));
        Files.writeString(dir.resolve("src/a/A.java"), "package x.a;\nimport x.b.B;\n/* </script><!-- */\nclass A { }\n");
        Files.writeString(dir.resolve("src/b/B.java"), "package x.b;\nimport x.a.A;\nclass B { }\n");
        Path html = dir.resolve("report.html");
        PrintStream sink = new PrintStream(new ByteArrayOutputStream());
        assertEquals(0, CodeHealth.run(new String[] {"-p", "-f", "html", "--no-open", "-o", html.toString(), dir.resolve("src").toString()}, sink, sink));
        String page = Files.readString(html);
        assertTrue(page.startsWith("<!doctype html>"));
        assertFalse(page.contains("__CODEHEALTH_DATA__"));
        assertTrue(page.contains("\"twoWay\": [{\"a\": \"x.a\", \"b\": \"x.b\""));
        assertFalse(page.contains("src=\"http"), "no external resources");
        assertEquals(1, page.split("</script>", -1).length - 1, "embedded data must not close the script tag");
    }
}
