package com.icesolutions.tools.javadocaudit;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One .java file: its comments and declarations, without the source text itself. */
final class SourceFile {
    final Path path;
    /** Path relative to the scanned folder, with / separators. */
    final String rel;
    String pkg = "";
    boolean packageInfo;
    /** Generated code (a "DO NOT EDIT" header, @Generated): skipped unless --include-generated. */
    boolean generated;
    boolean notUtf8;
    String readError;
    List<Comment> comments = new ArrayList<>();
    List<Decl> decls = new ArrayList<>();
    final List<String> parseErrors = new ArrayList<>();
    /** Lines: all, with code, with only comments, empty, and with javadoc (a line with code and a comment is code). */
    int lines, codeLines, commentLines, blankLines, javadocLines;
    /** Simple name to qualified name: single-type imports, and supertypes written with their package. */
    final Map<String, String> imports = new HashMap<>();

    SourceFile(Path path, String rel) {
        this.path = path;
        this.rel = rel;
    }

    /** The folder of the file, relative, with a trailing slash ("" at the top). */
    String dir() {
        int i = rel.lastIndexOf('/');
        return i < 0 ? "" : rel.substring(0, i + 1);
    }
}
