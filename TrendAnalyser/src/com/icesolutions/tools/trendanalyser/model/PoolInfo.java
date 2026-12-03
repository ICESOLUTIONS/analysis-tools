package com.icesolutions.tools.trendanalyser.model;

/**
 * A memory pool. A trend file has up to three readings per pool: &lt;current&gt; (now), &lt;usage&gt; (after the
 * last GC; heap pools only, empty for the others) and &lt;peak&gt; (the highest since the JVM started).
 */
public final class PoolInfo {
    public String name, type;
    /** Bytes used now, after the last GC, and at the peak; -1 when not in the file. */
    public long current = -1, afterGc = -1, peak = -1;
    /** Committed and maximum size, from the most recent reading available. */
    public long committed = -1, max = -1;
    /** Which reading committed and max came from: 3 current, 2 after GC, 1 peak. */
    public int sizeFrom;

    /** Bytes used now; files without &lt;current&gt; only have the peak for non-heap pools, which never goes down. */
    public long now() { return current >= 0 ? current : "HEAP".equals(type) ? -1 : peak; }
}
