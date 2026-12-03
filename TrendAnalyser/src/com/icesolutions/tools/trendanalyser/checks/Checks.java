package com.icesolutions.tools.trendanalyser.checks;

import java.util.List;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.CrossRunCheck;

/**
 * The checks the analyser runs. To add a check: write a class implementing {@link Check} (or
 * {@link CrossRunCheck} to compare runs) and add it here. The order is the order of its tiles and tables.
 */
public final class Checks {
    private Checks() { }

    /** Checks of one run. Called once per run: each run gets fresh instances. */
    public static List<Check> forEachRun() {
        return List.of(
                new DataCheck(),
                new GapCheck(),
                new HeapCheck(),
                new NonHeapCheck(),
                new ThreadCheck(),
                new GcCheck(),
                new FullGcCheck(),
                new AllocationCheck(),
                new CpuCheck(),
                new PoolCheck(),
                new ObjectPoolCheck(),
                new LockCheck(),
                new DeadlockCheck(),
                new RequestCheck(),
                new RequestStatsCheck(),
                new WaitCheck(),
                new EfficiencyCheck(),
                new TaskCheck(),
                new EndStateCheck(),
                new CodeVersionCheck(),
                new CodeProfileCheck(),
                new LoopCheck(),
                new RecursionCheck());
    }

    /** Checks that compare runs. One instance each for the whole analysis. */
    public static List<CrossRunCheck> acrossRuns() {
        return List.of(
                new RestartCheck(),
                new StepChangeCheck(),
                new CodeAcrossRunsCheck());
    }
}
