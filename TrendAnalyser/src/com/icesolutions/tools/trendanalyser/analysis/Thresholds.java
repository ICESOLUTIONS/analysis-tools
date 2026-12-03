package com.icesolutions.tools.trendanalyser.analysis;

/** Thresholds shared by several checks. Thresholds of one check are constants in that check. */
public final class Thresholds {
    private Thresholds() { }

    /** Runs with fewer hours of samples get no trend verdicts (leaks, growing methods). */
    public static final double MIN_HOURS_FOR_TREND = 2.0;

    /** How linear a growth must be (R² of a linear fit) to count as a trend. */
    public static final double MIN_R2 = 0.5;

    /** Rows in the tables of the run view. */
    public static final int TOP_N = 15;
}
