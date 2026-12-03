package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.model.PoolInfo;
import com.icesolutions.tools.trendanalyser.model.Snapshot;

/**
 * What the old generation holds after a real clean-up, from what the trend files have: &lt;usage&gt; (the JVM's
 * "collection usage") and the collection counts.
 * <p>
 * With G1 on JDK 21, &lt;usage&gt; does not change at plain young collections. It is set at the two pauses of a
 * concurrent cycle (with all the garbage still in it), goes down with the mixed collections that follow, and then stays
 * as it is, for hours, until the next cycle. So every value is an upper bound of the live data, a rising value alone
 * proves nothing, and only the lowest value from one cycle to the next says something: one <b>reading</b> per cycle.
 * The value after a full GC is exact, and kept apart.
 * <p>
 * Older JDKs do not count the concurrent pauses; there &lt;usage&gt; only changes at mixed and full collections, so a
 * rise starts the next cycle. Serial and Parallel only set it at full GCs.
 */
final class OldGenReadings {
    /** Bytes held at a time (ms). */
    record Reading(long ts, double bytes) {
        double[] point() { return new double[]{ts, bytes}; }
    }

    static final int SETTLED_YOUNG = 2;   // young collections without a change: no mixed collection is coming for this cycle

    final List<Reading> cycles = new ArrayList<>(), full = new ArrayList<>();
    private long prevConcurrent = -1, prevFull = -1;
    private boolean roseByOne;   // the concurrent count rose by one at the sample before: the other pause of the same cycle may follow
    private double lastUsage = Double.NaN;
    // the cycle since the last concurrent pauses; null after a full GC and before the first value
    private Reading open;
    private long youngAtChange;
    private boolean settled;

    /** True when the collector has an old generation whose &lt;usage&gt; can be read this way. */
    static boolean applies(Snapshot s, String oldName) { return oldName != null && !s.gcs.isEmpty(); }

    void add(Snapshot s, String oldName) {
        PoolInfo pool = oldName == null ? null : s.pools.get(oldName);
        if (pool == null || pool.afterGc <= 0 || s.gcs.isEmpty()) return;   // no <memory>, or no collection yet
        boolean g1 = oldName.startsWith("G1");
        long concurrent = -1, fulls = 0, young = 0;
        for (Map.Entry<String, long[]> e : s.gcs.entrySet()) {
            if (Snapshot.isFullGc(e.getKey())) fulls += e.getValue()[0];
            else if (e.getKey().contains("Concurrent")) concurrent = Math.max(0, concurrent) + e.getValue()[0];
            else young += e.getValue()[0];
        }
        double usage = pool.afterGc;
        boolean first = prevFull < 0, fullRose = !first && fulls > prevFull;
        boolean rose = !first && (concurrent >= 0 && prevConcurrent >= 0 ? concurrent > prevConcurrent : usage > lastUsage);
        boolean samePair = rose && concurrent >= 0 && roseByOne && concurrent - prevConcurrent == 1;   // Remark in one sample, Cleanup in the next
        if (fullRose) {
            if (!(rose && concurrent >= 0)) full.add(new Reading(s.ts, usage));   // with a cycle in the same interval the order is not known
            open = null;
        } else if (g1 && rose && !samePair) {
            if (open != null) cycles.add(open);
            start(s.ts, usage, young);
        } else if (g1 && first) start(s.ts, usage, young);
        else if (open != null) {
            if (usage < open.bytes) open = new Reading(s.ts, usage);
            if (usage != lastUsage) youngAtChange = young;
            settled = young - youngAtChange >= SETTLED_YOUNG;
        }
        roseByOne = rose && concurrent >= 0 && concurrent - prevConcurrent == 1 && !samePair;
        prevConcurrent = concurrent;
        prevFull = fulls;
        lastUsage = usage;
    }

    private void start(long ts, double usage, long young) {
        open = new Reading(ts, usage);
        youngAtChange = young;
        settled = false;
    }

    /** At the end of the run: the cycle still open counts when no mixed collection is coming for it. */
    void finish() {
        if (open != null && settled) cycles.add(open);
        open = null;
    }

    static List<double[]> points(List<Reading> list, long from) { return list.stream().filter(r -> r.ts >= from).map(Reading::point).toList(); }
}
