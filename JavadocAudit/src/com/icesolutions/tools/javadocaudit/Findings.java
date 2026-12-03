package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Collects findings, leaving out the rules the user turned off. */
final class Findings {
    final List<Finding> list = new ArrayList<>();
    private final Set<Rule> disabled;

    Findings(Set<Rule> disabled) {
        this.disabled = disabled;
    }

    /** A finding about a declaration; null when the rule is off. */
    Finding add(Rule rule, Decl d, int line, String message) {
        return add(new Finding(rule, d.file, line, d, d.docComment, message));
    }

    /** A finding about a comment that belongs to no declaration. */
    Finding add(Rule rule, SourceFile f, Comment c, String message) {
        return add(new Finding(rule, f, c.line, c.attachedTo, c, message));
    }

    Finding add(Finding f) {
        if (disabled.contains(f.rule)) return null;
        list.add(f);
        return f;
    }
}
