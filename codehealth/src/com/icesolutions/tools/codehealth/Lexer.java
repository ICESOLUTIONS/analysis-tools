package com.icesolutions.tools.codehealth;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;

/**
 * A tolerant tokenizer for Java and JavaScript. It never throws on malformed input; it only needs to be
 * accurate enough to separate code from comments and strings and to recognise keywords, braces and operators.
 */
final class Lexer {

    private static final String[] JS_PUNCT = {
        ">>>=", "...", "===", "!==", "**=", "<<=", ">>=", ">>>", "&&=", "||=", "??=",
        "=>", "==", "!=", "<=", ">=", "&&", "||", "??", "?.", "++", "--", "+=", "-=", "*=", "/=",
        "%=", "&=", "|=", "^=", "<<", ">>", "**"
    };
    private static final String[] JAVA_PUNCT = {
        ">>>=", "...", "<<=", ">>=", ">>>", "->", "::", "==", "!=", "<=", ">=", "&&", "||",
        "++", "--", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<", ">>"
    };
    /** After these keywords a '/' starts a regular expression literal rather than a division. */
    private static final Set<String> REGEX_PRECEDING_KEYWORDS = Set.of(
        "return", "typeof", "instanceof", "in", "of", "new", "delete", "void", "throw",
        "case", "do", "else", "yield", "await");

    private final String src;
    private final Language lang;
    private final int len;
    private int pos;
    private int line = 1;
    private final List<Token> tokens = new ArrayList<>();
    private final BitSet commentLines = new BitSet();

    private Lexer(String src, Language lang) {
        this.src = src;
        this.lang = lang;
        this.len = src.length();
    }

    static SourceFile lex(String src, Language lang) {
        Lexer lexer = new Lexer(src, lang);
        lexer.run();
        BitSet code = new BitSet();
        for (Token t : lexer.tokens) {
            code.set(t.line(), t.endLine() + 1);
        }
        return new SourceFile(lang, lexer.tokens, code, lexer.commentLines, lineLengths(src));
    }

    /** Length of each physical line (index 0 = line 1), excluding line terminators. */
    static int[] lineLengths(String src) {
        if (src.isEmpty()) {
            return new int[0];
        }
        String[] parts = src.split("\n", -1);
        int count = src.endsWith("\n") ? parts.length - 1 : parts.length;
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            String p = parts[i];
            int l = p.length();
            if (l > 0 && p.charAt(l - 1) == '\r') {
                l--;
            }
            result[i] = l;
        }
        return result;
    }

    private void run() {
        if (lang == Language.JAVASCRIPT && src.startsWith("#!")) {
            skipLineComment(true);
        }
        while (pos < len) {
            char c = src.charAt(pos);
            char next = peek(1);
            if (c == '\n') {
                line++;
                pos++;
            } else if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF') {
                pos++;
            } else if (c == '/' && next == '/') {
                skipLineComment(true);
            } else if (c == '/' && next == '*') {
                skipBlockComment(true);
            } else if (c == '"' || c == '\'') {
                quoted(c);
            } else if (c == '`' && lang == Language.JAVASCRIPT) {
                int start = pos;
                int startLine = line;
                skipTemplate();
                add(Token.Type.TEMPLATE, start, startLine);
            } else if (isDigit(c) || (c == '.' && isDigit(next))) {
                number();
            } else if (Character.isJavaIdentifierStart(c)
                    || (c == '#' && lang == Language.JAVASCRIPT && Character.isJavaIdentifierStart(next))) {
                identifier();
            } else if (!(c == '/' && lang == Language.JAVASCRIPT && regexAllowed() && regex())) {
                punct();
            }
        }
    }

    private char peek(int offset) {
        int p = pos + offset;
        return p < len ? src.charAt(p) : '\0';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private void add(Token.Type type, int start, int startLine) {
        pos = Math.min(pos, len);
        tokens.add(new Token(type, src.substring(start, pos), startLine, line));
    }

    private void skipLineComment(boolean mark) {
        if (mark) {
            commentLines.set(line);
        }
        while (pos < len && src.charAt(pos) != '\n') {
            pos++;
        }
    }

    private void skipBlockComment(boolean mark) {
        int startLine = line;
        pos += 2;
        while (pos < len && !(src.charAt(pos) == '*' && peek(1) == '/')) {
            if (src.charAt(pos) == '\n') {
                line++;
            }
            pos++;
        }
        pos = Math.min(len, pos + 2);
        if (mark) {
            commentLines.set(startLine, line + 1);
        }
    }

    private void quoted(char quote) {
        int start = pos;
        int startLine = line;
        if (lang == Language.JAVA && quote == '"' && src.startsWith("\"\"\"", pos)) {
            // Java text block
            pos += 3;
            while (pos < len && !src.startsWith("\"\"\"", pos)) {
                char ch = src.charAt(pos);
                if (ch == '\\') {
                    if (peek(1) == '\n') {
                        line++;
                    }
                    pos += 2;
                    continue;
                }
                if (ch == '\n') {
                    line++;
                }
                pos++;
            }
            pos = Math.min(len, pos + 3);
            add(Token.Type.STRING, start, startLine);
            return;
        }
        skipQuoted(quote);
        add(lang == Language.JAVA && quote == '\'' ? Token.Type.CHAR : Token.Type.STRING, start, startLine);
    }

    private void skipQuoted(char quote) {
        pos++;
        while (pos < len) {
            char ch = src.charAt(pos);
            if (ch == '\\') {
                if (peek(1) == '\n') {
                    line++; // JS line continuation
                }
                pos += 2;
                continue;
            }
            if (ch == quote) {
                pos++;
                return;
            }
            if (ch == '\n') {
                return; // unterminated literal: stop at end of line
            }
            pos++;
        }
    }

    private void skipTemplate() {
        pos++;
        while (pos < len) {
            char ch = src.charAt(pos);
            if (ch == '\\') {
                if (peek(1) == '\n') {
                    line++;
                }
                pos += 2;
                continue;
            }
            if (ch == '`') {
                pos++;
                return;
            }
            if (ch == '$' && peek(1) == '{') {
                pos += 2;
                skipTemplateExpression();
                continue;
            }
            if (ch == '\n') {
                line++;
            }
            pos++;
        }
    }

    private void skipTemplateExpression() {
        int depth = 1;
        while (pos < len) {
            char ch = src.charAt(pos);
            switch (ch) {
                case '\n' -> {
                    line++;
                    pos++;
                }
                case '{' -> {
                    depth++;
                    pos++;
                }
                case '}' -> {
                    pos++;
                    if (--depth == 0) {
                        return;
                    }
                }
                case '"', '\'' -> skipQuoted(ch);
                case '`' -> skipTemplate();
                case '/' -> {
                    if (peek(1) == '/') {
                        skipLineComment(false);
                    } else if (peek(1) == '*') {
                        skipBlockComment(false);
                    } else {
                        pos++;
                    }
                }
                default -> pos++;
            }
        }
    }

    private void number() {
        int start = pos;
        boolean hex = src.charAt(pos) == '0' && (peek(1) == 'x' || peek(1) == 'X');
        while (pos < len) {
            char ch = src.charAt(pos);
            if (Character.isLetterOrDigit(ch) || ch == '_') {
                pos++;
            } else if (ch == '.' && pos + 1 < len && isDigit(src.charAt(pos + 1))) {
                pos++;
            } else if ((ch == '+' || ch == '-') && !hex && pos > start
                    && (src.charAt(pos - 1) == 'e' || src.charAt(pos - 1) == 'E')) {
                pos++;
            } else {
                break;
            }
        }
        add(Token.Type.NUMBER, start, line);
    }

    private void identifier() {
        int start = pos;
        pos++;
        while (pos < len && Character.isJavaIdentifierPart(src.charAt(pos))) {
            pos++;
        }
        add(Token.Type.IDENT, start, line);
    }

    private boolean regexAllowed() {
        if (tokens.isEmpty()) {
            return true;
        }
        Token prev = tokens.get(tokens.size() - 1);
        return switch (prev.type()) {
            case PUNCT -> !(prev.is(")") || prev.is("]") || prev.is("}") || prev.is("++") || prev.is("--"));
            case IDENT -> REGEX_PRECEDING_KEYWORDS.contains(prev.text());
            default -> false;
        };
    }

    /** Tries to read a regex literal at the current position; returns false (consuming nothing) if it isn't one. */
    private boolean regex() {
        int p = pos + 1;
        boolean inClass = false;
        while (p < len) {
            char ch = src.charAt(p);
            if (ch == '\n' || ch == '\r') {
                return false;
            }
            if (ch == '\\') {
                p += 2;
                continue;
            }
            if (inClass) {
                if (ch == ']') {
                    inClass = false;
                }
            } else if (ch == '[') {
                inClass = true;
            } else if (ch == '/') {
                break;
            }
            p++;
        }
        if (p >= len) {
            return false;
        }
        p++;
        while (p < len && Character.isJavaIdentifierPart(src.charAt(p))) {
            p++; // flags
        }
        int start = pos;
        pos = p;
        add(Token.Type.REGEX, start, line);
        return true;
    }

    private void punct() {
        String[] ops = lang == Language.JAVASCRIPT ? JS_PUNCT : JAVA_PUNCT;
        int start = pos;
        for (String op : ops) {
            if (src.startsWith(op, pos)) {
                if (op.equals("?.") && isDigit(peek(2))) {
                    continue; // "cond ?.5 : x" is a ternary, not optional chaining
                }
                pos += op.length();
                add(Token.Type.PUNCT, start, line);
                return;
            }
        }
        pos++;
        add(Token.Type.PUNCT, start, line);
    }
}
