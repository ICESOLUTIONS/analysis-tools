package com.icesolutions.tools.codehealth;

import java.util.BitSet;
import java.util.List;

/** The tokenised form of a source file plus per-line classification. Line numbers are 1-based. */
record SourceFile(Language language, List<Token> tokens, BitSet codeLines, BitSet commentLines, int[] lineLengths) {

    int totalLines() {
        return lineLengths.length;
    }

    int codeLineCount() {
        return codeLines.cardinality();
    }

    /** Lines that contain a comment but no code. */
    int commentOnlyLineCount() {
        BitSet b = (BitSet) commentLines.clone();
        b.andNot(codeLines);
        return b.cardinality();
    }
}
