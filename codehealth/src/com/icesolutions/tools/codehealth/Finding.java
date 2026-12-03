package com.icesolutions.tools.codehealth;

/** A code health issue found in a file, with the score penalty it causes. */
final class Finding {

    enum Severity { INFO, WARNING, CRITICAL }

    enum Category {
        COMPLEX_METHOD("Complex Method", 4.0),
        LARGE_METHOD("Large Method", 3.0),
        DEEP_NESTING("Deep Nested Complexity", 3.0),
        BUMPY_ROAD("Bumpy Road", 2.0),
        MANY_PARAMETERS("Excess Function Arguments", 1.5),
        COMPLEX_CONDITIONAL("Complex Conditional", 1.5),
        DUPLICATION("Code Duplication", 3.0),
        LARGE_FILE("Large File", 2.5),
        LONG_LINES("Long Lines", 0.5);

        final String displayName;
        /** Maximum total penalty this category can contribute to one file. */
        final double cap;

        Category(String displayName, double cap) {
            this.displayName = displayName;
            this.cap = cap;
        }
    }

    final Category category;
    final Severity severity;
    final int line;
    final String function;
    final String message;
    double penalty;

    Finding(Category category, Severity severity, int line, String function, String message, double penalty) {
        this.category = category;
        this.severity = severity;
        this.line = line;
        this.function = function;
        this.message = message;
        this.penalty = penalty;
    }
}
