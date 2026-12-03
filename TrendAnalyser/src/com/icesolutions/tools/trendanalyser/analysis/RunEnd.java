package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;
import com.icesolutions.tools.trendanalyser.report.Finding;

/**
 * How a run ended. A cause is only given when something says so: a measurement in the run (a full heap, a deadlock, no
 * request completing), a file that ends mid-snapshot, a marker the application wrote when it stopped, another
 * application version in the next run, or a note by the owner ({@link RunNotes}). Everything else is "not known": most
 * restarts are for an update or a patch, and their last samples look like any others.
 * <p>
 * The latest run has not ended as far as the files tell (a last file that ends mid-snapshot is also what reading the
 * files of a running JVM gives), so its cause is always {@link Cause#LATEST}.
 *
 * @param detail      for the page: the note, the new version or the reason in the marker; null when the cause says it all
 * @param signs       what was unusual for this run in its last samples; observations, never the cause
 * @param explainedBy the findings of the run whose measurement classified the end (the leak and the full heap, the
 *                    deadlock); empty otherwise. Only these problems "ended" the run.
 * @param planned     cause not known, but it ended in the hour of the day in which most runs end
 * @param gapMs       time without samples until the next run started; 0 for the latest
 */
public record RunEnd(Cause cause, String detail, List<String> signs, List<Finding> explainedBy, boolean planned, long gapMs) {

    /** Until the restart check has decided. */
    public static final RunEnd UNDECIDED = new RunEnd(Cause.LATEST, null, List.of(), List.of(), false, 0);

    public enum Cause {
        HEAP_FULL("full heap", "with a full heap", true),
        DEADLOCK("deadlock", "in a deadlock", true),
        HUNG("hung", "with no request completing any more", true),
        ABRUPT("stopped abruptly", "abruptly", true),
        NOTED("as noted", "as noted", false),
        NEW_VERSION("new version", "for a new version", false),
        CODE_CHANGED("code changed", "with changed code after it", false),
        STOPPED("stopped normally", "normally", false),
        UNKNOWN("cause not known", "for a reason the files do not show", false),
        LATEST("latest run", "", false),
        /** Several JVMs write to the folder, and no later run is the next one of this. */
        NO_NEXT("no run follows it", "", false);

        /** For a table cell, and to follow "ended". */
        public final String label, how;
        /** The end itself is a sign of a problem. */
        public final boolean bad;

        /** Whether the files show that the run ended. */
        public boolean ended() { return this != LATEST && this != NO_NEXT; }

        Cause(String label, String how, boolean bad) { this.label = label; this.how = how; this.bad = bad; }
    }

    public String label() {
        if (cause == Cause.UNKNOWN && planned) return "probably planned";
        if (cause == Cause.NOTED) return detail;
        return detail == null ? cause.label : cause.label + ": " + detail;
    }
}
