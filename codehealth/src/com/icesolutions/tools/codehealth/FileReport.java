package com.icesolutions.tools.codehealth;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Everything measured about one file, and its resulting code health score. */
final class FileReport {

    /** A significant (non-trivial) source line used for duplicate detection. */
    record DupLine(int line, long hash, int tokens) { }

    /** A block of lines in this file that also occurs elsewhere. */
    record DuplicateBlock(int startLine, int endLine, int lines, String otherPath, int otherLine) { }

    /** A reference from this file to another package or module, used to build the package graph. */
    record Ref(String target, int line, Kind kind) {
        enum Kind { IMPORT, WILDCARD_IMPORT, STATIC_IMPORT, QUALIFIED_NAME, MODULE }
    }

    final String path;
    final Language language;
    /** Absolute location of the file and the directory it was found under (set by the CLI). */
    Path file;
    Path root;
    /** Java package declaration, or null (default package / JavaScript). */
    String packageName;
    final List<Ref> refs = new ArrayList<>();
    int typeCount;
    int abstractTypeCount;
    int totalLines;
    int codeLines;
    int commentLines;
    int blankLines;
    int longLines;
    int firstLongLine;
    final List<FunctionMetrics> functions = new ArrayList<>();
    List<DupLine> dupLines = List.of();
    final List<DuplicateBlock> duplicates = new ArrayList<>();
    int duplicatedLines;
    final List<Finding> findings = new ArrayList<>();
    double score = 10.0;
    String error;

    FileReport(String path, Language language) {
        this.path = path;
        this.language = language;
    }

    String status() {
        if (error != null) {
            return "Error";
        }
        if (score >= 9.0) {
            return "Healthy";
        }
        return score >= 4.0 ? "Warning" : "Alert";
    }
}
