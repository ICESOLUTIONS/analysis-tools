package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;

/** One comment in a source file, as the comment lexer found it. */
final class Comment {
    enum Kind { LINE, BLOCK, JAVADOC }

    final Kind kind;
    /** Offsets in the file content; end is exclusive. */
    final int start, end;
    final int line, endLine;
    /** The comment as written, delimiters included. */
    final String text;
    /** Only whitespace precedes it on its line. */
    final boolean ownLine;

    /** The declaration this javadoc documents, or null. */
    Decl attachedTo;
    /** A javadoc between the annotations (or modifiers) and the name of this declaration. */
    Decl afterAnnotationsOf;
    /** Only whitespace between this comment and the next one, which is a javadoc comment. */
    boolean beforeJavadoc;
    /** Inside a method body, an initializer or a field initializer. */
    boolean inBody;
    /** Before the package statement, the imports and the first type. */
    boolean inHeader;

    private List<String> lines;

    Comment(Kind kind, int start, int end, int line, int endLine, String text, boolean ownLine) {
        this.kind = kind;
        this.start = start;
        this.end = end;
        this.line = line;
        this.endLine = endLine;
        this.text = text;
        this.ownLine = ownLine;
    }

    /** The text without delimiters and without the leading stars of each line, every line trimmed. */
    List<String> lines() {
        if (lines == null) {
            String body;
            if (kind == Kind.LINE) {
                body = text.substring(2);
                while (body.startsWith("/")) body = body.substring(1);
            } else {
                int from = kind == Kind.JAVADOC ? 3 : 2;
                int to = text.endsWith("*/") && text.length() >= from + 2 ? text.length() - 2 : text.length();
                body = from <= to ? text.substring(from, to) : "";
            }
            List<String> out = new ArrayList<>();
            for (String l : body.lines().toList()) {
                String t = l.strip();
                if (kind != Kind.LINE) {
                    int i = 0;
                    while (i < t.length() && t.charAt(i) == '*') i++;
                    t = t.substring(i).strip();
                }
                out.add(t);
            }
            while (!out.isEmpty() && out.get(0).isEmpty()) out.remove(0);
            while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
            lines = out;
        }
        return lines;
    }

    /** {@link #lines()} joined with newlines. */
    String cleaned() {
        return String.join("\n", lines());
    }
}
