package com.icesolutions.tools.codehealth;

/** A lexical token. {@code line} is where the token starts, {@code endLine} where it ends (multi-line strings). */
record Token(Token.Type type, String text, int line, int endLine) {

    enum Type { IDENT, NUMBER, STRING, TEMPLATE, REGEX, CHAR, PUNCT }

    /** True if this is an identifier/keyword or punctuation token with exactly the given text. */
    boolean is(String s) {
        return (type == Type.IDENT || type == Type.PUNCT) && text.equals(s);
    }

    boolean isIdent() {
        return type == Type.IDENT;
    }

    boolean isPunct() {
        return type == Type.PUNCT;
    }
}
