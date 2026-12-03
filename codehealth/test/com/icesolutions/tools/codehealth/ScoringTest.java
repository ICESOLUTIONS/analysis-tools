package com.icesolutions.tools.codehealth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScoringTest {

    private static String complexMethod(String name, int branches) {
        StringBuilder sb = new StringBuilder("    int " + name + "(int a) {\n");
        for (int i = 0; i < branches; i++) {
            sb.append("        if (a == ").append(i).append(") { return ").append(i).append("; }\n");
        }
        return sb.append("        return -1;\n    }\n").toString();
    }

    @Test
    void cleanCodeScoresTen() {
        FileReport r = FileAnalyzer.analyze("C.java", "class C { int f() { return 1; } }", Language.JAVA, new Thresholds());
        Scorer.score(r, new Thresholds());
        assertEquals(10.0, r.score);
        assertEquals("Healthy", r.status());
    }

    @Test
    void complexityLowersScoreAndIsCapped() {
        Thresholds th = new Thresholds();
        StringBuilder src = new StringBuilder("class C {\n");
        for (int i = 0; i < 10; i++) {
            src.append(complexMethod("m" + i, 40));
        }
        FileReport r = FileAnalyzer.analyze("C.java", src.append("}\n").toString(), Language.JAVA, th);
        Scorer.score(r, th);
        double complexPenalty = r.findings.stream()
            .filter(f -> f.category == Finding.Category.COMPLEX_METHOD).mapToDouble(f -> f.penalty).sum();
        assertEquals(Finding.Category.COMPLEX_METHOD.cap, complexPenalty, 1e-9);
        assertTrue(r.score < 6.5 && r.score >= 1.0, "score " + r.score);
    }

    @Test
    void duplicatesAcrossFilesAreDetected() {
        Thresholds th = new Thresholds();
        String body = """
            class %s {
                void f(int a) {
                    int total = compute(a, 1) + compute(a, 2);
                    System.out.println("total is " + total);
                    total = total * factor(total, "x");
                    record(total, "first", a);
                    record(total, "second", a + 1);
                    notifyListeners(total, a, "done");
                }
            }
            """;
        FileReport a = FileAnalyzer.analyze("A.java", body.formatted("A"), Language.JAVA, th);
        FileReport b = FileAnalyzer.analyze("B.java", body.formatted("B"), Language.JAVA, th);
        DuplicationDetector.detect(List.of(a, b), th);
        assertEquals(1, a.duplicates.size());
        assertEquals("B.java", a.duplicates.get(0).otherPath());
        Scorer.score(a, th);
        assertTrue(a.score < 10.0);
    }

    @Test
    void cliRunsOnDirectoryAndEnforcesMinScore(@TempDir Path dir) throws IOException {
        StringBuilder src = new StringBuilder("class Bad {\n");
        for (int i = 0; i < 5; i++) {
            src.append(complexMethod("m" + i, 30));
        }
        Files.writeString(dir.resolve("Bad.java"), src.append("}\n"));
        Files.writeString(dir.resolve("good.js"), "export const add = (a, b) => a + b;\n");
        Files.createDirectories(dir.resolve("node_modules/x"));
        Files.writeString(dir.resolve("node_modules/x/ignored.js"), "function f() {}\n");

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buf, true, StandardCharsets.UTF_8);
        int code = CodeHealth.run(new String[] {"--format", "csv", "--min-score", "9", dir.toString()}, out, out);
        String csv = buf.toString(StandardCharsets.UTF_8);
        assertEquals(1, code);
        assertTrue(csv.contains("Bad.java,Java,"));
        assertTrue(csv.contains("good.js,JavaScript,10.0,Healthy"));
        assertTrue(!csv.contains("ignored.js"));
    }

    @Test
    void cliRejectsBadUsage() {
        PrintStream sink = new PrintStream(new ByteArrayOutputStream());
        assertEquals(2, CodeHealth.run(new String[] {}, sink, sink));
        assertEquals(2, CodeHealth.run(new String[] {"--format", "xml", "."}, sink, sink));
        assertEquals(2, CodeHealth.run(new String[] {"does/not/exist"}, sink, sink));
        assertEquals(0, CodeHealth.run(new String[] {"--help"}, sink, sink));
    }
}
