package com.icesolutions.tools.codehealth;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds copy-pasted code within and across files. Every window of N consecutive significant lines
 * (whitespace and comments ignored) is hashed; windows occurring more than once are duplicates.
 */
final class DuplicationDetector {

    private record Loc(int file, int start) { }

    private DuplicationDetector() { }

    static void detect(List<FileReport> reports, Thresholds th) {
        int window = th.duplicationLines;
        Map<Long, List<Loc>> index = new HashMap<>();
        for (int fi = 0; fi < reports.size(); fi++) {
            List<FileReport.DupLine> lines = reports.get(fi).dupLines;
            if (lines.size() < window) {
                continue;
            }
            int tokens = 0;
            for (int k = 0; k < window - 1; k++) {
                tokens += lines.get(k).tokens();
            }
            for (int s = 0; s + window <= lines.size(); s++) {
                tokens += lines.get(s + window - 1).tokens();
                if (tokens >= th.duplicationTokens) {
                    long key = 17;
                    for (int k = s; k < s + window; k++) {
                        key = key * 0x9E3779B97F4A7C15L + lines.get(k).hash();
                    }
                    index.computeIfAbsent(key, x -> new ArrayList<>(2)).add(new Loc(fi, s));
                }
                tokens -= lines.get(s).tokens();
            }
        }

        BitSet[] covered = new BitSet[reports.size()];
        List<Map<Integer, Loc>> partners = new ArrayList<>();
        for (int fi = 0; fi < reports.size(); fi++) {
            covered[fi] = new BitSet();
            partners.add(new HashMap<>());
        }

        for (List<Loc> locs : index.values()) {
            if (locs.size() < 2) {
                continue;
            }
            Loc first = locs.get(0);
            Loc otherFile = null;
            Loc min = first;
            Loc max = first;
            for (Loc l : locs) {
                if (otherFile == null && l.file() != first.file()) {
                    otherFile = l;
                }
                if (l.file() == first.file()) {
                    min = l.start() < min.start() ? l : min;
                    max = l.start() > max.start() ? l : max;
                }
            }
            for (Loc l : locs) {
                Loc partner = null;
                if (otherFile != null) {
                    partner = l.file() != first.file() ? first : otherFile;
                } else if (l.start() - min.start() >= window) {
                    partner = min; // non-overlapping copy earlier in the same file
                } else if (max.start() - l.start() >= window) {
                    partner = max;
                }
                if (partner != null) {
                    covered[l.file()].set(l.start(), l.start() + window);
                    partners.get(l.file()).putIfAbsent(l.start(), partner);
                }
            }
        }

        for (int fi = 0; fi < reports.size(); fi++) {
            FileReport r = reports.get(fi);
            BitSet c = covered[fi];
            r.duplicatedLines = c.cardinality();
            for (int s = c.nextSetBit(0); s >= 0; ) {
                int e = c.nextClearBit(s) - 1;
                Loc p = partners.get(fi).get(s);
                FileReport other = p == null ? r : reports.get(p.file());
                int otherLine = p == null ? 0 : other.dupLines.get(p.start()).line();
                r.duplicates.add(new FileReport.DuplicateBlock(
                    r.dupLines.get(s).line(), r.dupLines.get(e).line(), e - s + 1, other.path, otherLine));
                s = c.nextSetBit(e + 1);
            }
        }
        for (FileReport r : reports) {
            r.dupLines = List.of(); // free memory
        }
    }
}
