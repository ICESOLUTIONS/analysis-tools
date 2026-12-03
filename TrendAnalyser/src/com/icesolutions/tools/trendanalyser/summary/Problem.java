package com.icesolutions.tools.trendanalyser.summary;

import java.util.ArrayList;
import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Severity;

/** A problem over all runs: the findings of one kind and subject, and whether it is still open. Built by {@link Problems}. */
public final class Problem {
    public enum Status {
        /** Found in the latest run (or by the latest comparison of runs). */
        PRESENT(true),
        /** Found in the latest run, but only small or uncertain; it was a warning or critical in one of the runs before. */
        SMALLER(true),
        /** Not found in the latest run, but no run since could have shown it. */
        NOT_SETTLED(true),
        /** Not found lately, but it came back before after being away as long as this. */
        COMES_BACK(true),
        /** Not found in one or two runs since that could have shown it. */
        WATCH(false),
        /** Not found in more runs than it was ever away before, and at least three; or last seen too many runs ago. */
        GONE(false);

        /** Open problems decide the verdict. */
        public final boolean open;

        Status(boolean open) { this.open = open; }
    }

    /** A finding of the problem, with the index of its run. */
    record Occurrence(Finding finding, int run) { }

    final List<Occurrence> all = new ArrayList<>();
    Status status;
    Severity severity;         // now, not the worst ever
    Occurrence latest;         // the most urgent finding of the last run that had it
    int lastBad;               // the last run in which it was a warning or critical
    int clean;                 // runs since that could have shown it and did not
    int longestAway;           // the longest it was away before, in such runs, and came back from
    boolean onsetKnown;        // the uptime at which it showed is known, not only how long that run lasted
    String notYet;             // why the latest run cannot settle it; null when it can
    final List<Integer> runs = new ArrayList<>();       // run indexes it was found in, ascending
    final List<Integer> ended = new ArrayList<>();      // runs that ended because of it (RunEnd.explainedBy)
    RunEnd.Cause endedHow;
    long gapMs;                // time without samples after those runs
    double direction = Double.NaN;   // rate in the latest run / median of the earlier ones
    final List<Problem> effects = new ArrayList<>();
    Problem cause;             // the problem this one is an effect of, in the same run

    public Finding finding() { return latest.finding(); }

    public int run() { return latest.run(); }

    public Status status() { return status; }

    public Severity severity() { return severity; }

    public List<Integer> runs() { return runs; }

    public List<Problem> effects() { return effects; }

    public List<Integer> ended() { return ended; }

    public int clean() { return clean; }

    public String notYet() { return notYet; }

    @Override
    public String toString() { return severity + " " + status + " " + finding().kind.id() + " " + finding().subject(); }
}
