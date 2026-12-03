package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.model.Names;

/**
 * Whether the application's code is the same in two runs, from the line numbers in the stacks. Many methods are only
 * ever seen at one line (a filter at the call that goes on, the trend writer itself); when such a line has moved in the
 * next run, the code was changed in between: the restart was for a new version. {@link RestartCheck} compares the runs.
 */
public final class CodeVersionCheck implements Check {
    static final String LINES = "codeLines";
    static final int MIN_SAMPLES = 5, MAX_METHODS = 5000;   // a method with several call sites is at one line in 2 samples by chance, hardly in 5

    /** Per method: the lines it was seen at, and in how many samples. */
    private static final class Seen {
        final Set<String> lines = new HashSet<>();
        int samples;
    }

    private final Map<String, Seen> methods = new HashMap<>();

    @Override
    public Set<String> needs() { return Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        Set<String> counted = new HashSet<>();
        for (String frame : s.snap.appFrames) {
            int colon = frame.lastIndexOf(':');
            if (colon < 0 || frame.contains("lambda$") || frame.contains("$$")) continue;   // no line number, or a name that changes with every build
            String method = Names.method(frame);
            Seen m = methods.get(method);
            if (m == null) {
                if (methods.size() >= MAX_METHODS) continue;
                methods.put(method, m = new Seen());
            }
            if (m.lines.size() < 2) m.lines.add(frame.substring(colon + 1).replace(")", ""));
            if (counted.add(method)) m.samples++;
        }
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        Map<String, String> lines = new HashMap<>();
        methods.forEach((method, m) -> { if (m.lines.size() == 1 && m.samples >= MIN_SAMPLES) lines.put(method, m.lines.iterator().next()); });
        out.attach(LINES, lines);
        methods.clear();
    }

    /** What moved between two runs: "NamingFilter.doFilter: line 66 → 75"; null when nothing did, or nothing can be compared. */
    static String changed(Map<String, String> before, Map<String, String> after) {
        if (before == null || after == null) return null;
        int moved = 0;
        String example = null;
        for (Map.Entry<String, String> e : before.entrySet()) {
            String now = after.get(e.getKey());
            if (now == null || now.equals(e.getValue())) continue;
            moved++;
            String text = Names.shortMethod(e.getKey()) + " moved from line " + e.getValue() + " to " + now;
            if (example == null || text.compareTo(example) < 0) example = text;
        }
        // one method alone may just have been caught at another call; two say that the code is another
        return moved < 2 ? null : example + (moved > 1 ? ", and " + (moved - 1) + " more" : "");
    }
}
