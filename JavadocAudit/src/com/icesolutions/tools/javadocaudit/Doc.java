package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;

/** What the audit needs from one javadoc comment, taken from javac's doc comment tree. */
final class Doc {
    /** A block tag such as @param. For @param the arg is the name, for @throws the exception's simple name. */
    record Tag(String name, String arg, boolean typeParam, String text, int line) {}

    /** An HTML start or end tag. Section 0 is the description, 1.. the block tags. */
    record Html(int section, boolean end, String name, boolean selfClosing, int line) {}

    /** Something javac couldn't parse: its message, the text, and the line. */
    record Problem(String message, String text, int line) {}

    /** A reference in {@link}, {@linkplain}, {@value} or @see. */
    record Ref(String tag, String signature, int line) {}

    /** A tag javac doesn't know. */
    record Unknown(String name, boolean inline, int line) {}

    int line;
    /** The description as plain text: first sentence, then the rest, whitespace collapsed. */
    String text = "";
    String firstSentence = "";
    String rest = "";
    /** The text after the first sentence starts with a lower-case letter. */
    boolean restStartsLowercase;
    final List<Tag> tags = new ArrayList<>();
    boolean inlineReturn;
    boolean inheritDoc;
    final List<Ref> refs = new ArrayList<>();
    final List<Html> html = new ArrayList<>();
    final List<Problem> problems = new ArrayList<>();
    final List<Unknown> unknown = new ArrayList<>();

    List<Tag> tags(String... names) {
        List<Tag> out = new ArrayList<>();
        for (Tag t : tags) {
            for (String n : names) {
                if (t.name.equals(n)) out.add(t);
            }
        }
        return out;
    }

    /** No text at all: no description, no tag with text, nothing inherited. */
    boolean isEmpty() {
        if (!text.isBlank() || inheritDoc || inlineReturn || !unknown.isEmpty() || !problems.isEmpty()) return false;
        for (Tag t : tags) {
            if (!t.text.isBlank() || t.name.equals("see")) return false;
        }
        return true;
    }
}
