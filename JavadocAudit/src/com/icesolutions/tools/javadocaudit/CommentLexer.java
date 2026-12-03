package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;

/** Finds every comment in a source file, skipping string and character literals and text blocks. */
final class CommentLexer {
    private CommentLexer() {}

    static List<Comment> lex(SourceText src) {
        String s = src.content;
        int n = s.length();
        List<Comment> out = new ArrayList<>();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int e = s.indexOf('\n', i);
                if (e < 0) e = n;
                int end = e > i && s.charAt(e - 1) == '\r' ? e - 1 : e;
                out.add(make(src, Comment.Kind.LINE, i, end));
                i = e;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int e = s.indexOf("*/", i + 2);
                int end = e < 0 ? n : e + 2;
                boolean javadoc = i + 2 < n && s.charAt(i + 2) == '*' && !(i + 3 < n && s.charAt(i + 3) == '/');
                out.add(make(src, javadoc ? Comment.Kind.JAVADOC : Comment.Kind.BLOCK, i, end));
                i = end;
            } else if (c == '"') {
                i = s.startsWith("\"\"\"", i) ? skipTextBlock(s, i) : skipLiteral(s, i, '"');
            } else if (c == '\'') {
                i = skipLiteral(s, i, '\'');
            } else {
                i++;
            }
        }
        return out;
    }

    private static Comment make(SourceText src, Comment.Kind kind, int start, int end) {
        String s = src.content;
        int ls = start;
        while (ls > 0 && s.charAt(ls - 1) != '\n' && s.charAt(ls - 1) != '\r') ls--;
        boolean ownLine = src.blank(ls, start);
        return new Comment(kind, start, end, src.line(start), src.line(Math.max(start, end - 1)),
                s.substring(start, end), ownLine);
    }

    private static int skipLiteral(String s, int i, char quote) {
        int j = i + 1;
        while (j < s.length()) {
            char ch = s.charAt(j);
            if (ch == '\\') {
                j += 2;
            } else if (ch == quote) {
                return j + 1;
            } else if (ch == '\n') {
                return j;
            } else {
                j++;
            }
        }
        return s.length();
    }

    private static int skipTextBlock(String s, int i) {
        int j = i + 3;
        while (j < s.length()) {
            if (s.charAt(j) == '\\') {
                j += 2;
            } else if (s.startsWith("\"\"\"", j)) {
                return j + 3;
            } else {
                j++;
            }
        }
        return s.length();
    }
}
