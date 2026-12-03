package com.icesolutions.tools.codehealth;

import java.util.ArrayList;
import java.util.List;

/** Metrics for a single function, method, constructor or top-level anonymous function. */
final class FunctionMetrics {

    /** A condition with many logical operators: line and operator count. */
    record ComplexCondition(int line, int operators) { }

    final String name;
    final int startLine;
    final int endLine;
    final int parameters;
    int linesOfCode;
    int complexity = 1;
    int maxNesting;
    int bumps;
    final List<ComplexCondition> complexConditions = new ArrayList<>();

    FunctionMetrics(String name, int startLine, int endLine, int parameters) {
        this.name = name;
        this.startLine = startLine;
        this.endLine = endLine;
        this.parameters = parameters;
    }
}
