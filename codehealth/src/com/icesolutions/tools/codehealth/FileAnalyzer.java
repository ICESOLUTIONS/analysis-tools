package com.icesolutions.tools.codehealth;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes per-file and per-function metrics from a token stream.
 *
 * <p>Functions are recognised structurally: {@code name(params) [throws ...] {}} (methods, constructors,
 * JS functions and object/class methods), {@code (params) => {}} / {@code x => {}} (JS arrow functions) and
 * {@code (params) -> {}} (Java lambdas). Anonymous functions and lambdas inside another function are treated
 * as part of that function, like CodeScene does; named nested functions are measured on their own.
 */
final class FileAnalyzer {

    private static final Set<String> NON_FUNCTION_NAMES = Set.of(
        "if", "for", "while", "switch", "catch", "synchronized", "try", "return", "with", "else", "do",
        "new", "throw", "typeof", "await", "yield", "case", "in", "of", "instanceof", "void", "delete",
        "assert", "super", "this");
    private static final Set<String> NON_FUNCTION_PREFIXES = Set.of(
        "new", "@", "record", "class", "interface", "enum", "extends", "implements", ".", "?.");
    private static final Set<String> BRANCH_KEYWORDS = Set.of("if", "for", "while", "case", "catch");
    private static final Set<String> PAREN_CONTROL_KEYWORDS =
        Set.of("if", "for", "while", "switch", "catch", "with", "synchronized", "try");
    private static final Set<String> BLOCK_CONTROL_KEYWORDS = Set.of("else", "do", "try", "finally");
    private static final Set<String> WILDCARD_FOLLOWERS = Set.of(">", ">>", ">>>", "extends", "super", ",");

    private record Candidate(String name, boolean anonymous, int headerIdx, int open, int close, int params) { }

    private final Language lang;
    private final List<Token> t;
    private final int n;
    private final int[] match;
    private final Thresholds th;
    private final Set<Integer> controlBraces = new HashSet<>();
    private final Map<Integer, Integer> conditionOperators = new HashMap<>();

    private FileAnalyzer(SourceFile src, Thresholds th) {
        this.lang = src.language();
        this.t = src.tokens();
        this.n = t.size();
        this.th = th;
        this.match = matchBrackets(t);
    }

    static FileReport analyze(String displayPath, String content, Language lang, Thresholds th) {
        SourceFile src = Lexer.lex(content, lang);
        FileReport report = new FileReport(displayPath, lang);
        report.totalLines = src.totalLines();
        report.codeLines = src.codeLineCount();
        report.commentLines = src.commentOnlyLineCount();
        report.blankLines = Math.max(0, report.totalLines - report.codeLines - report.commentLines);

        int[] lengths = src.lineLengths();
        for (int i = 0; i < lengths.length; i++) {
            if (lengths[i] > th.lineLength && src.codeLines().get(i + 1)) {
                if (report.longLines++ == 0) {
                    report.firstLongLine = i + 1;
                }
            }
        }

        FileAnalyzer analyzer = new FileAnalyzer(src, th);
        analyzer.findControlStructures();
        report.functions.addAll(analyzer.measureFunctions());
        report.dupLines = significantLines(src);
        if (lang == Language.JAVA) {
            analyzer.extractJavaStructure(report);
        } else {
            analyzer.extractJsImports(report);
        }
        return report;
    }

    // ---------------------------------------------------------------- token helpers

    private Token tok(int i) {
        return i >= 0 && i < n ? t.get(i) : null;
    }

    private boolean is(int i, String text) {
        Token tk = tok(i);
        return tk != null && tk.is(text);
    }

    private boolean isArrow(int i) {
        return is(i, lang == Language.JAVASCRIPT ? "=>" : "->");
    }

    /** An identifier used as a keyword, i.e. not a property access ({@code p.catch}) or an object key ({@code if:}). */
    private boolean isKeywordAt(int i, Set<String> keywords) {
        Token tk = tok(i);
        if (tk == null || !tk.isIdent() || !keywords.contains(tk.text())) {
            return false;
        }
        if (is(i - 1, ".") || is(i - 1, "?.")) {
            return false;
        }
        return !(lang == Language.JAVASCRIPT && is(i + 1, ":") && !tk.text().equals("default"));
    }

    static int[] matchBrackets(List<Token> tokens) {
        int[] match = new int[tokens.size()];
        Arrays.fill(match, -1);
        Deque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token tk = tokens.get(i);
            if (!tk.isPunct()) {
                continue;
            }
            String s = tk.text();
            if (s.equals("(") || s.equals("[") || s.equals("{")) {
                stack.push(i);
            } else if (s.equals(")") || s.equals("]") || s.equals("}")) {
                String open = s.equals(")") ? "(" : s.equals("]") ? "[" : "{";
                // tolerate unbalanced input: unwind to the nearest matching opener, if any
                boolean found = false;
                for (int idx : stack) {
                    if (tokens.get(idx).text().equals(open)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    continue;
                }
                while (!stack.isEmpty()) {
                    int o = stack.pop();
                    if (tokens.get(o).text().equals(open)) {
                        match[o] = i;
                        match[i] = o;
                        break;
                    }
                }
            }
        }
        return match;
    }

    // ---------------------------------------------------------------- control structures

    /** Marks braces that open control-flow blocks and counts logical operators in if/while conditions. */
    private void findControlStructures() {
        for (int i = 0; i < n; i++) {
            if (isKeywordAt(i, PAREN_CONTROL_KEYWORDS)) {
                int paren = i + 1;
                if (is(paren, "await")) {
                    paren++; // for await (...)
                }
                if (is(paren, "(") && match[paren] > 0) {
                    int close = match[paren];
                    if (is(close + 1, "{")) {
                        controlBraces.add(close + 1);
                    }
                    String kw = t.get(i).text();
                    if (kw.equals("if") || kw.equals("while")) {
                        int ops = 0;
                        for (int k = paren + 1; k < close; k++) {
                            if (is(k, "&&") || is(k, "||")) {
                                ops++;
                            }
                        }
                        conditionOperators.put(i, ops);
                    }
                    continue;
                }
            }
            if (isKeywordAt(i, BLOCK_CONTROL_KEYWORDS) && is(i + 1, "{")) {
                controlBraces.add(i + 1);
            }
        }
    }

    // ---------------------------------------------------------------- function detection

    private List<Candidate> findCandidates() {
        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Token tk = t.get(i);
            if (tk.is("(") && match[i] > i) {
                Candidate c = parenCandidate(i, match[i]);
                if (c != null) {
                    result.add(c);
                }
            } else if (tk.isIdent() && isArrow(i + 1) && is(i + 2, "{") && match[i + 2] > 0
                    && !is(i - 1, ".") && !NON_FUNCTION_NAMES.contains(tk.text())) {
                // x => { ... }   /   x -> { ... }
                String name = lang == Language.JAVASCRIPT ? assignedName(is(i - 1, "async") ? i - 2 : i - 1) : null;
                result.add(new Candidate(name, name == null, i, i + 2, match[i + 2], 1));
            }
        }
        result.sort(Comparator.comparingInt(Candidate::open));
        return result;
    }

    /** Examines "( ... )" ending at {@code close} and returns a function candidate if a body follows. */
    private Candidate parenCandidate(int open, int close) {
        int k = close + 1;
        if (lang == Language.JAVA && is(k, "throws")) {
            int limit = Math.min(n, k + 64);
            while (k < limit && !is(k, "{") && !is(k, ";") && !is(k, "=")) {
                k++;
            }
        }
        int params = countParameters(open, close);
        if (is(k, "{") && match[k] > k) {
            Token prev = tok(open - 1);
            if (prev == null) {
                return null;
            }
            if (prev.isIdent()) {
                if (lang == Language.JAVASCRIPT && prev.text().equals("function")) {
                    String name = assignedName(open - 2);
                    return new Candidate(name, name == null, open, k, match[k], params);
                }
                if (NON_FUNCTION_NAMES.contains(prev.text())) {
                    return null;
                }
                Token before = tok(open - 2);
                if (before != null && NON_FUNCTION_PREFIXES.contains(before.text())
                        && (before.isIdent() || before.isPunct())) {
                    return null;
                }
                return new Candidate(prev.text(), false, open - 1, k, match[k], params);
            }
            if (lang == Language.JAVASCRIPT && prev.is("*") && is(open - 2, "function")) {
                String name = assignedName(open - 3);
                return new Candidate(name, name == null, open, k, match[k], params);
            }
            if (lang == Language.JAVASCRIPT && prev.is("]") && match[open - 1] >= 0) {
                return new Candidate("<computed>", false, match[open - 1], k, match[k], params);
            }
            return null;
        }
        if (isArrow(k) && is(k + 1, "{") && match[k + 1] > k) {
            String name = null;
            if (lang == Language.JAVASCRIPT) {
                name = assignedName(is(open - 1, "async") ? open - 2 : open - 1);
            }
            return new Candidate(name, name == null, open, k + 1, match[k + 1], params);
        }
        return null;
    }

    /** For "name = function..." / "obj.name = ..." / "name: ..." returns the name, else null. */
    private String assignedName(int idx) {
        if (!(is(idx, "=") || is(idx, ":"))) {
            return null;
        }
        Token name = tok(idx - 1);
        if (name == null || !(name.isIdent() || name.type() == Token.Type.STRING)) {
            return null;
        }
        String result = name.type() == Token.Type.STRING
            ? name.text().substring(1, Math.max(1, name.text().length() - 1))
            : name.text();
        int j = idx - 2;
        while (is(j, ".") && tok(j - 1) != null && tok(j - 1).isIdent()) {
            result = tok(j - 1).text() + "." + result;
            j -= 2;
        }
        return result;
    }

    private int countParameters(int open, int close) {
        if (close == open + 1) {
            return 0;
        }
        int commas = 0;
        int depth = 0;
        int angle = 0;
        for (int i = open + 1; i < close; i++) {
            Token tk = t.get(i);
            if (!tk.isPunct()) {
                continue;
            }
            switch (tk.text()) {
                case "(", "[", "{" -> depth++;
                case ")", "]", "}" -> depth--;
                case "<" -> angle += lang == Language.JAVA ? 1 : 0;
                case ">" -> angle -= lang == Language.JAVA ? 1 : 0;
                case ">>" -> angle -= lang == Language.JAVA ? 2 : 0;
                case ">>>" -> angle -= lang == Language.JAVA ? 3 : 0;
                case "," -> {
                    if (depth == 0 && angle <= 0) {
                        commas++;
                    }
                }
                default -> { }
            }
        }
        if (is(close - 1, ",")) {
            commas--; // trailing comma
        }
        return commas + 1;
    }

    // ---------------------------------------------------------------- measurement

    private List<FunctionMetrics> measureFunctions() {
        List<Candidate> kept = new ArrayList<>();
        Deque<Candidate> active = new ArrayDeque<>();
        for (Candidate c : findCandidates()) {
            while (!active.isEmpty() && active.peek().close() < c.open()) {
                active.pop();
            }
            if (c.anonymous() && !active.isEmpty()) {
                continue; // inline callback/lambda: belongs to the enclosing function
            }
            kept.add(c);
            active.push(c);
        }

        Map<Integer, Integer> bodies = new HashMap<>();
        for (Candidate c : kept) {
            bodies.put(c.open(), c.close());
        }
        List<FunctionMetrics> result = new ArrayList<>();
        for (Candidate c : kept) {
            result.add(measure(c, bodies));
        }
        return result;
    }

    private FunctionMetrics measure(Candidate c, Map<Integer, Integer> bodies) {
        int startLine = t.get(c.headerIdx()).line();
        String name = c.name() != null ? c.name() : "<anonymous>";
        FunctionMetrics f = new FunctionMetrics(name, startLine, t.get(c.close()).line(), c.params());

        BitSet lines = new BitSet();
        lines.set(startLine);
        Deque<Boolean> braces = new ArrayDeque<>();
        int depth = 0;
        boolean bumpHasNesting = false;

        int i = c.open();
        while (i <= c.close()) {
            if (i != c.open() && bodies.containsKey(i)) {
                i = bodies.get(i) + 1; // skip nested named function; it is measured separately
                continue;
            }
            Token tk = t.get(i);
            lines.set(tk.line(), tk.endLine() + 1);
            if (tk.isIdent()) {
                if (isKeywordAt(i, BRANCH_KEYWORDS)) {
                    f.complexity++;
                }
                Integer ops = conditionOperators.get(i);
                if (ops != null && ops >= th.conditionOperators) {
                    f.complexConditions.add(new FunctionMetrics.ComplexCondition(tk.line(), ops));
                }
            } else if (tk.isPunct()) {
                switch (tk.text()) {
                    case "{" -> {
                        boolean control = controlBraces.contains(i);
                        braces.push(control);
                        if (control) {
                            depth++;
                            f.maxNesting = Math.max(f.maxNesting, depth);
                            if (depth == 1) {
                                bumpHasNesting = false;
                            } else {
                                bumpHasNesting = true;
                            }
                        }
                    }
                    case "}" -> {
                        if (!braces.isEmpty() && braces.pop()) {
                            if (depth == 1 && bumpHasNesting) {
                                f.bumps++;
                                bumpHasNesting = false;
                            }
                            depth--;
                        }
                    }
                    case "&&", "||" -> f.complexity++;
                    case "??" -> f.complexity++;
                    case "?" -> {
                        if (!isJavaWildcard(i)) {
                            f.complexity++;
                        }
                    }
                    default -> { }
                }
            }
            i++;
        }
        f.linesOfCode = lines.cardinality();
        return f;
    }

    private boolean isJavaWildcard(int i) {
        if (lang != Language.JAVA) {
            return false;
        }
        Token next = tok(i + 1);
        return (is(i - 1, "<") || is(i - 1, ",")) && next != null && WILDCARD_FOLLOWERS.contains(next.text());
    }

    // ---------------------------------------------------------------- package structure

    private static final Set<String> TYPE_KEYWORDS = Set.of("class", "interface", "enum");

    /** Collects the package declaration, imports, fully qualified names and type declarations. */
    private void extractJavaStructure(FileReport r) {
        for (int i = 0; i < n; i++) {
            Token tk = t.get(i);
            if (!tk.isIdent()) {
                continue;
            }
            boolean statementStart = i == 0 || is(i - 1, ";") || is(i - 1, "}") || is(i - 1, "{")
                || (tok(i - 1).isIdent() && r.packageName == null && r.refs.isEmpty())
                || is(i - 1, ")");
            if (tk.text().equals("package") && r.packageName == null && statementStart && tok(i + 1) != null
                    && tok(i + 1).isIdent()) {
                int end = dottedNameEnd(i + 1);
                r.packageName = joined(i + 1, end);
                i = end;
            } else if (tk.text().equals("import") && statementStart && tok(i + 1) != null && tok(i + 1).isIdent()) {
                boolean isStatic = is(i + 1, "static") && tok(i + 2) != null && tok(i + 2).isIdent();
                int start = isStatic ? i + 2 : i + 1;
                int end = dottedNameEnd(start);
                String name = joined(start, end);
                FileReport.Ref.Kind kind = isStatic ? FileReport.Ref.Kind.STATIC_IMPORT : FileReport.Ref.Kind.IMPORT;
                if (is(end + 1, ".") && is(end + 2, "*")) {
                    kind = isStatic ? FileReport.Ref.Kind.STATIC_IMPORT : FileReport.Ref.Kind.WILDCARD_IMPORT;
                    end += 2;
                }
                r.refs.add(new FileReport.Ref(name, tk.line(), kind));
                i = end;
            } else if (TYPE_KEYWORDS.contains(tk.text()) && !is(i - 1, ".") && !is(i - 1, "::")
                    && tok(i + 1) != null && tok(i + 1).isIdent()) {
                r.typeCount++;
                if (tk.text().equals("interface") || hasAbstractModifier(i)) {
                    r.abstractTypeCount++;
                }
            } else if (tk.text().equals("record") && tok(i + 1) != null && tok(i + 1).isIdent()
                    && (is(i + 2, "(") || is(i + 2, "<")) && !is(i - 1, ".")) {
                r.typeCount++;
            } else if (Character.isLowerCase(tk.text().charAt(0)) && !is(i - 1, ".") && !is(i - 1, "::")) {
                int end = dottedNameEnd(i);
                if ((end - i) / 2 + 1 >= 3) {
                    r.refs.add(new FileReport.Ref(joined(i, end), tk.line(), FileReport.Ref.Kind.QUALIFIED_NAME));
                }
                i = end;
            }
        }
    }

    /** Index of the last identifier in "a.b.c" starting at {@code start}. */
    private int dottedNameEnd(int start) {
        int end = start;
        while (is(end + 1, ".") && tok(end + 2) != null && tok(end + 2).isIdent()) {
            end += 2;
        }
        return end;
    }

    private String joined(int start, int end) {
        StringBuilder sb = new StringBuilder();
        for (int k = start; k <= end; k += 2) {
            if (sb.length() > 0) {
                sb.append('.');
            }
            sb.append(t.get(k).text());
        }
        return sb.toString();
    }

    private boolean hasAbstractModifier(int typeKeyword) {
        if (is(typeKeyword - 1, "@")) {
            return true; // @interface
        }
        for (int k = typeKeyword - 1; k >= 0 && k > typeKeyword - 16; k--) {
            Token tk = t.get(k);
            if (tk.is(";") || tk.is("{") || tk.is("}")) {
                return false;
            }
            if (tk.is("abstract")) {
                return true;
            }
        }
        return false;
    }

    /** Collects module specifiers from import / export-from / require() / import(). */
    private void extractJsImports(FileReport r) {
        for (int i = 0; i < n; i++) {
            Token tk = t.get(i);
            boolean literal = tk.type() == Token.Type.STRING
                || (tk.type() == Token.Type.TEMPLATE && !tk.text().contains("${"));
            if (!literal || tk.text().length() < 2) {
                continue;
            }
            boolean isImport = is(i - 1, "from") || (is(i - 1, "import") && !is(i - 2, "."))
                || (is(i - 1, "(") && is(i + 1, ")") && (is(i - 2, "require") || is(i - 2, "import")
                    || (is(i - 2, "resolve") && is(i - 3, ".") && is(i - 4, "require"))));
            if (isImport) {
                String spec = tk.text().substring(1, tk.text().length() - 1);
                r.refs.add(new FileReport.Ref(spec, tk.line(), FileReport.Ref.Kind.MODULE));
            }
        }
    }

    // ---------------------------------------------------------------- duplication input

    /** Normalised, non-trivial lines (comments/whitespace removed; imports and pure punctuation skipped). */
    static List<FileReport.DupLine> significantLines(SourceFile src) {
        List<FileReport.DupLine> result = new ArrayList<>();
        List<Token> tokens = src.tokens();
        int i = 0;
        while (i < tokens.size()) {
            int line = tokens.get(i).line();
            int j = i;
            boolean allPunct = true;
            StringBuilder sb = new StringBuilder();
            while (j < tokens.size() && tokens.get(j).line() == line) {
                Token tk = tokens.get(j);
                allPunct &= tk.isPunct();
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(tk.text());
                j++;
            }
            Token first = tokens.get(i);
            boolean skip = allPunct || first.is("import") || first.is("package")
                || (first.is("export") && sb.indexOf(" from ") >= 0);
            if (!skip) {
                result.add(new FileReport.DupLine(line, fnv64(sb), j - i));
            }
            i = j;
        }
        return result;
    }

    static long fnv64(CharSequence s) {
        long h = 0xcbf29ce484222325L;
        for (int k = 0; k < s.length(); k++) {
            h ^= s.charAt(k);
            h *= 0x100000001b3L;
        }
        return h;
    }
}
