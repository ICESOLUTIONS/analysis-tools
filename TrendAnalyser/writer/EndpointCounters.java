package dk.ice.glacier.managementinfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.jdom2.Element;

/**
 * What every endpoint did: calls, time, CPU, errors and the longest call. The samples only see what happens to run at
 * one moment in three minutes; this counts everything.
 * <pre>{@code
 * <endpoints>
 *     <endpoint name="GET /api/order/{id}" calls="1042" time="38211" cpu="9120" errors="3" longest="812" />
 * </endpoints>
 * }</pre>
 * In the servlet filter that already names the threads:
 * <pre>{@code
 * long start = System.nanoTime(), cpu = THREADS.getCurrentThreadCpuTime();     // ManagementFactory.getThreadMXBean()
 * boolean failed = true;
 * try {
 *     chain.doFilter(request, response);
 *     failed = ((HttpServletResponse) response).getStatus() >= 500;
 * } finally {
 *     EndpointCounters.served(endpoint(request), (System.nanoTime() - start) / 1_000_000,
 *             (THREADS.getCurrentThreadCpuTime() - cpu) / 1_000_000, failed);
 * }
 * }</pre>
 * A request that goes asynchronous is counted until its first dispatch ends. The same class works for scheduled tasks.
 */
public final class EndpointCounters {
    private static final int MAX = 300;   // endpoints; the rest is counted under "other"
    private static final Map<String, EndpointCounters> ALL = new ConcurrentHashMap<>();

    private final LongAdder calls = new LongAdder(), ms = new LongAdder(), cpuMs = new LongAdder(), errors = new LongAdder();
    private final AtomicLong longest = new AtomicLong();

    private EndpointCounters() { }

    /** @param endpoint method and path without ids ("GET /api/order/{id}"): never the query string or the user */
    public static void served(String endpoint, long tookMs, long tookCpuMs, boolean error) {
        EndpointCounters c = ALL.get(endpoint);
        if (c == null) c = ALL.computeIfAbsent(ALL.size() < MAX ? endpoint : "other", k -> new EndpointCounters());
        c.calls.increment();
        c.ms.add(tookMs);
        c.cpuMs.add(tookCpuMs);
        if (error) c.errors.increment();
        c.longest.accumulateAndGet(tookMs, Math::max);
    }

    /** In every snapshot: counted since the JVM started, except the longest, which is since the snapshot before. */
    public static Element toElement() {
        Element e = new Element("endpoints");
        ALL.forEach((name, c) -> e.addContent(new Element("endpoint").setAttribute("name", name)
                .setAttribute("calls", String.valueOf(c.calls.sum())).setAttribute("time", String.valueOf(c.ms.sum()))
                .setAttribute("cpu", String.valueOf(c.cpuMs.sum())).setAttribute("errors", String.valueOf(c.errors.sum()))
                .setAttribute("longest", String.valueOf(c.longest.getAndSet(0)))));
        return e;
    }
}
