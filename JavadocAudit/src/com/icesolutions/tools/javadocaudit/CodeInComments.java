package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Recognises commented-out Java code. */
final class CodeInComments {
    private CodeInComments() {}

    private static final Pattern BRACES = Pattern.compile("^[{}()\\[\\];,\\s]+$");
    private static final Pattern KEYWORD_START = Pattern.compile(
            "^(if|for|while|switch|catch|try|else|do|synchronized|return|throw|break|continue|case|default|import|package"
                    + "|new|this|super)\\b.*");
    private static final Pattern DECLARATION = Pattern.compile(
            "^(public|private|protected|static|final|abstract)\\s.*[(=;{]\\s*.*");
    private static final Pattern ANNOTATION = Pattern.compile("^@[A-Z]\\w*(\\(.*\\))?$");
    private static final Pattern CODE_CHARS = Pattern.compile("[(=\\[.]|\\+\\+|--|->|::");
    private static final Pattern PROSE = Pattern.compile("[A-Za-z]{2,}\\s+[A-Za-z]{2,}\\s+[A-Za-z]{2,}\\s+[A-Za-z]{2,}");

    /** One line of a comment, already without // or stars, looks like Java code. */
    static boolean isCode(String line) {
        String t = line.strip();
        if (t.isEmpty() || t.startsWith("http://") || t.startsWith("https://")) return false;
        if (t.length() <= 3 && BRACES.matcher(t).matches()) return true;
        if (ANNOTATION.matcher(t).matches()) return true;
        boolean ends = t.endsWith(";") || t.endsWith("{") || t.endsWith("}") || t.endsWith("};") || t.endsWith(");");
        boolean codeChars = CODE_CHARS.matcher(t).find();
        if (ends && (codeChars || KEYWORD_START.matcher(t).matches() || BRACES.matcher(t).matches())) {
            // "see the docs; then call it." is prose that happens to end in ;
            return !PROSE.matcher(t.replaceAll("\"[^\"]*\"", "")).find() || t.contains("(") && t.contains(")");
        }
        if (KEYWORD_START.matcher(t).matches() && t.contains("(") && t.endsWith(")")) return true;
        return DECLARATION.matcher(t).matches() && (t.contains("(") || t.endsWith(";"));
    }

    static int codeLines(List<String> lines) {
        int n = 0;
        for (String l : lines) {
            if (isCode(l)) n++;
        }
        return n;
    }

    /** Commented-out code in a group of comments: the code lines when at least half of the lines are code. */
    static List<String> code(List<String> lines) {
        List<String> code = new ArrayList<>();
        int nonBlank = 0;
        boolean strong = false;
        for (String l : lines) {
            if (l.isBlank()) continue;
            nonBlank++;
            if (isCode(l)) {
                code.add(l);
                String t = l.strip();
                if (t.endsWith(";") || t.endsWith("{") || t.endsWith("}")) strong = true;
            }
        }
        if (code.isEmpty() || !strong || code.size() * 2 < nonBlank) return List.of();
        return code;
    }
}
