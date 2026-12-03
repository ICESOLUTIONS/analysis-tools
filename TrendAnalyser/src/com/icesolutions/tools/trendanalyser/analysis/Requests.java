package com.icesolutions.tools.trendanalyser.analysis;

import com.icesolutions.tools.trendanalyser.model.ServiceInfo;
import com.icesolutions.tools.trendanalyser.model.Snapshot;

/**
 * What the web server's own statistics counted between two snapshots. The server's "total" counts requests when they
 * <em>start</em>; how many completed is that minus those still active (or, without that number, the responses).
 *
 * @param active     in flight now; -1 when not in the file
 * @param timeMs     duration of the completed requests, summed
 * @param dispatchMs time requests spent on a thread, summed over finished dispatches; -1 when not in the file
 */
public record Requests(long started, long completed, long active, long timeMs, long dispatchMs, long errors4xx, long errors5xx, long thrown) {

    /** The first service with request statistics, null when the snapshot has none. */
    public static ServiceInfo stats(Snapshot s) {
        if (s == null) return null;
        for (ServiceInfo svc : s.services) if (svc.hasRequestStats()) return svc;
        return null;
    }

    /** Between two snapshots; null when one has no statistics, or they were reset in between. */
    static Requests between(Snapshot prev, Snapshot now) {
        ServiceInfo a = stats(prev), b = stats(now);
        if (a == null || b == null || !b.name.equals(a.name) || b.requests < a.requests || b.requestTimeMs < a.requestTimeMs || b.completed() < a.completed()) return null;
        return new Requests(b.requests - a.requests, b.completed() - a.completed(), b.active, b.requestTimeMs - a.requestTimeMs,
                a.dispatchTimeMs >= 0 && b.dispatchTimeMs >= a.dispatchTimeMs ? b.dispatchTimeMs - a.dispatchTimeMs : -1,
                Math.max(0, b.responses4xx - a.responses4xx), Math.max(0, b.responses5xx - a.responses5xx), Math.max(0, b.thrown - a.thrown));
    }
}
