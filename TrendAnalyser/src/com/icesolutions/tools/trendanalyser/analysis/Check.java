package com.icesolutions.tools.trendanalyser.analysis;

/**
 * A check of one run. A new instance is created for every run (so it can keep state in fields), gets every
 * sample of the run in time order, and reports at the end. Register new checks in
 * {@link com.icesolutions.tools.trendanalyser.checks.Checks}.
 * <p>
 * A minimal check:
 * <pre>
 * public final class QueueCheck implements Check {
 *     static final Kind QUEUED = Kind.problem("queued", "Work queued");
 *     private int samplesWithQueue;
 *
 *     public void onSample(Sample s) {
 *         for (ServiceInfo svc : s.snap.services) if (svc.queued > 0) samplesWithQueue++;
 *     }
 *
 *     public void finish(RunInfo run, RunOutput out) {
 *         if (samplesWithQueue > 3) out.add(Finding.warning(QUEUED, "Work queued in " + samplesWithQueue + " samples")
 *                 .detail("Queued work waits for a free thread."));
 *     }
 * }
 * </pre>
 */
public interface Check {
    /**
     * The blocks of a snapshot (threads, memory, server, system) its findings are read from. A run without them cannot
     * show the check's problems, so not finding one there does not mean it is gone.
     */
    default java.util.Set<String> needs() { return java.util.Set.of(); }

    /** Called for every sample of the run, in time order. */
    void onSample(Sample s);

    /** Called once when the run has been read: add findings, chart series, tiles, metrics and tables to {@code out}. */
    void finish(RunInfo run, RunOutput out);
}
