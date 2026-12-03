package com.icesolutions.tools.javadocaudit;

/** One problem the audit found. */
final class Finding {
    final Rule rule;
    /** The file, or null for a whole package. */
    final SourceFile file;
    /** Path shown in the report: the file's, or the package folder's. */
    final String path;
    final String pkg;
    final int line;
    /** The declaration it is about, or null. */
    final Decl decl;
    /** The comment it is about, or null. */
    final Comment comment;
    final String message;
    /** Text shown when the finding is opened; null means the comment and the declaration. */
    String snippet;
    /** Index of the copy-paste cluster, or -1. */
    int cluster = -1;

    Finding(Rule rule, SourceFile file, int line, Decl decl, Comment comment, String message) {
        this.rule = rule;
        this.file = file;
        this.path = file.rel;
        this.pkg = file.pkg;
        this.line = line;
        this.decl = decl;
        this.comment = comment;
        this.message = message;
    }

    /** A finding about a package folder. */
    Finding(Rule rule, String path, String pkg, String message) {
        this.rule = rule;
        this.file = null;
        this.path = path;
        this.pkg = pkg;
        this.line = 0;
        this.decl = null;
        this.comment = null;
        this.message = message;
    }

    String member() {
        return decl == null ? "" : decl.label();
    }
}
