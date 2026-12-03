package com.icesolutions.tools.codehealth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class FileAnalyzerTest {

    private static FileReport java(String src) {
        return FileAnalyzer.analyze("T.java", src, Language.JAVA, new Thresholds());
    }

    private static FileReport js(String src) {
        return FileAnalyzer.analyze("t.js", src, Language.JAVASCRIPT, new Thresholds());
    }

    private static Map<String, FunctionMetrics> byName(FileReport r) {
        return r.functions.stream().collect(Collectors.toMap(f -> f.name, Function.identity(), (a, b) -> a));
    }

    @Test
    void javaMethodsConstructorsAndExclusions() {
        FileReport r = java("""
            @SuppressWarnings("x")
            public class T<E> extends Base implements Runnable {
                record Point(int x, int y) { }
                static { init(); }
                public T(int a, Map<String, List<Integer>> b) throws IOException, SQLException { super(a); }
                public void run() {
                    Runnable r = new Runnable() { public void run() { } };
                    if (a) { synchronized (this) { } }
                    try (var in = open()) { } catch (IOException | RuntimeException e) { }
                }
                <T extends Comparable<? super T>> T max(List<? extends T> list) { return null; }
            }
            """);
        List<String> names = r.functions.stream().map(f -> f.name).toList();
        assertEquals(List.of("T", "run", "run", "max"), names);
        Map<String, FunctionMetrics> fns = byName(r);
        assertEquals(2, fns.get("T").parameters);
        assertEquals(1, fns.get("max").complexity, "generic wildcards are not ternaries");
    }

    @Test
    void cyclomaticComplexityJava() {
        FileReport r = java("""
            class C {
                int f(int a, boolean b) {
                    if (a > 0 && b) { return 1; } else if (a < 0 || !b) { return 2; }
                    for (int i = 0; i < a; i++) { }
                    while (b) { }
                    switch (a) { case 1: break; case 2: break; default: break; }
                    try { } catch (Exception e) { }
                    return b ? 1 : 0;
                }
            }
            """);
        // 1 + if + && + if + || + for + while + 2 case + catch + ternary = 11
        assertEquals(11, r.functions.get(0).complexity);
    }

    @Test
    void lambdasCountTowardsEnclosingMethod() {
        FileReport r = java("""
            class C {
                void f() {
                    list.forEach(x -> { if (x) { } });
                    run(() -> { while (y) { } });
                }
            }
            """);
        assertEquals(1, r.functions.size());
        assertEquals(3, r.functions.get(0).complexity);
    }

    @Test
    void nestingAndBumps() {
        FileReport r = java("""
            class C {
                void f() {
                    if (a) { if (b) { } }
                    for (;;) { while (c) { } }
                    if (d) {
                        for (;;) {
                            if (e) { if (f) { } }
                        }
                    }
                    Object o = new Object() { };
                }
            }
            """);
        FunctionMetrics f = r.functions.get(0);
        assertEquals(4, f.maxNesting);
        assertEquals(3, f.bumps);
    }

    @Test
    void javaScriptFunctionForms() {
        FileReport r = js("""
            function plain(a, b = f(1, 2), {c, d}, ...rest) { }
            const arrow = async (x) => { };
            const single = x => { };
            obj.method = function () { };
            const gen = function* () { };
            class K extends mix(A, B) {
              constructor(a) { super(a); }
              static create() { }
              get size() { }
              [Symbol.iterator]() { }
              handle = (e) => { };
            }
            const o = { key: function (a) { }, 'quoted': () => { }, short(a, b,) { } };
            promise.then(() => { }).catch((e) => { });
            if (x) { } else { }
            """);
        List<String> names = r.functions.stream().map(f -> f.name).toList();
        assertEquals(List.of("plain", "arrow", "single", "obj.method", "gen", "constructor", "create", "size",
            "<computed>", "handle", "key", "quoted", "short", "<anonymous>", "<anonymous>"), names);
        assertEquals(4, byName(r).get("plain").parameters);
        assertEquals(2, byName(r).get("short").parameters);
    }

    @Test
    void javaScriptLexicalTraps() {
        FileReport r = js("""
            function f(s) {
              const re = /if \\(x\\) { [/]while/g;
              const t = `if ${ s ? `nested ${s}` : '}' } while {`;
              // if (a) { }
              /* while (b) { } */
              const half = total / 2 / count;
              return s?.length ?? 0;
            }
            """);
        assertEquals(1, r.functions.size());
        assertEquals(2, r.functions.get(0).complexity, "only the ?? counts");
        assertEquals(6, r.functions.get(0).linesOfCode);
        assertEquals(2, r.commentLines);
    }

    @Test
    void namedNestedFunctionsAreSeparate() {
        FileReport r = js("""
            function outer() {
              if (a) { }
              function inner() { if (b) { } if (c) { } }
              items.map(function (x) { if (x) { } });
            }
            """);
        Map<String, FunctionMetrics> fns = byName(r);
        assertEquals(3, fns.get("outer").complexity);
        assertEquals(3, fns.get("inner").complexity);
        assertEquals(2, r.functions.size());
    }

    @Test
    void propertyNamesThatLookLikeKeywords() {
        FileReport r = js("""
            function f() {
              p.catch(handle);
              const o = { if: 1, for: 2, while: 3 };
              return o.if;
            }
            """);
        assertEquals(1, r.functions.get(0).complexity);
    }

    @Test
    void lineCounts() {
        FileReport r = java("""
            // header

            class C {
                /* a
                   b */
                int x; // trailing
            }
            """);
        assertEquals(7, r.totalLines);
        assertEquals(3, r.codeLines);
        assertEquals(3, r.commentLines);
        assertEquals(1, r.blankLines);
    }

    @Test
    void textBlocksAreStrings() {
        FileReport r = java("""
            class C {
                String f() {
                    return \"""
                        if (a) { while (b) { } }
                        \""";
                }
            }
            """);
        assertEquals(1, r.functions.get(0).complexity);
        assertEquals(0, r.functions.get(0).maxNesting);
    }

    @Test
    void windowsLineEndingsGiveSameResultsAsUnix() {
        String unix = """
            package a.b;
            import a.c.D;
            // comment
            class C {
                int f(int a) {
                    if (a > 0 && a < 9) { return 1; }
                    return 0;
                }
            }
            """;
        FileReport lf = java(unix);
        FileReport crlf = java(unix.replace("\n", "\r\n"));
        assertEquals(lf.totalLines, crlf.totalLines);
        assertEquals(lf.codeLines, crlf.codeLines);
        assertEquals(lf.commentLines, crlf.commentLines);
        assertEquals(lf.functions.get(0).complexity, crlf.functions.get(0).complexity);
        assertEquals(lf.functions.get(0).linesOfCode, crlf.functions.get(0).linesOfCode);
        assertEquals("a.b", crlf.packageName);
        assertEquals(0, crlf.longLines);
        FileReport js = js("const re = /x/;\r\nfunction f() {\r\n  return `a\r\nb`;\r\n}\r\n");
        assertEquals(5, js.totalLines);
        assertEquals(1, js.functions.size());
    }

    @Test
    void malformedInputDoesNotThrow() {
        java("class { void f( { if (");
        js("function (` ${ /* ");
        js("}}})))]]] {{ ((");
        assertTrue(true);
    }
}
