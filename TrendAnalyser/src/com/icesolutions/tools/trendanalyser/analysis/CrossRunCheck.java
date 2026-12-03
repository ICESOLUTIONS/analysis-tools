package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;

/**
 * A check that compares runs (restarts, trends from run to run). One instance for the whole analysis.
 * Register new ones in {@link com.icesolutions.tools.trendanalyser.checks.Checks}.
 */
public interface CrossRunCheck {
    /**
     * Called as soon as a run has been analysed, possibly from several threads at once (synchronize).
     * Use it to take what you need from {@link RunResult#attachment} and drop the rest early.
     */
    default void onRun(RunResult run) { }

    /** As for {@link Check#needs}. */
    default java.util.Set<String> needs() { return java.util.Set.of(); }

    /** Called once with all runs, in start order. */
    void finish(List<RunResult> runs, AllRunsOutput out);
}
