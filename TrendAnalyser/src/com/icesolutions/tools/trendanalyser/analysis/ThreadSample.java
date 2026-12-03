package com.icesolutions.tools.trendanalyser.analysis;

import java.util.List;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;

/** One thread in one sample, with what the analysis derives from it. */
public final class ThreadSample {
    public final ThreadInfo info;
    /** Thread name without numbers, so pool threads group together: "Jetty.thread-#". */
    public final String group;
    /** CPU the thread itself used since the previous thread dump, ms (0 in the first sample). */
    public final long cpuMs;
    /**
     * CPU to credit to what the thread is doing at this sample, ms: use this to add up CPU per method, endpoint or
     * thread group. For a thread caught running application code it is its own CPU plus a share of what the other
     * threads of its group used without being caught in application code (short requests between samples); for
     * those other threads it is 0. For threads outside the application's thread groups it is {@link #cpuMs}.
     * Set by {@link SampleBuilder}.
     */
    public long creditCpuMs;
    /** Application methods on the stack, caller first, repeated calls collapsed; empty when not in application code. */
    public final List<String> path;
    /** The request this thread serves ("GET /api/x  user") and its endpoint ("GET /api/x/{id}"); null when none. */
    public final String request, endpoint;
    /** The task in the thread's name when it is not a request ("cleanup" in "Scheduler-Worker 0: cleanup"); null when none. */
    public final String task;
    /**
     * When the thread name has them (from a newer filter that names the request threads): the request's id, unique per request, and its start
     * time (epoch ms). Null and -1 otherwise. With them, the same request in two samples is certain, and its age is
     * known from a single sample.
     */
    public final String requestId;
    public final long requestStart;
    /**
     * How many times the thread blocked, waited, parked or slept since the previous thread dump; -1 when unknown (first
     * sample, a new thread, or no counters in the log). See {@link #uninterrupted()}.
     */
    public final long pauses;
    /** Of {@link #pauses}, how often the thread blocked on a monitor (contended {@code synchronized}); the rest are waits, parks and sleeps. -1 when unknown. */
    public final long blockedTimes;
    /** Bytes allocated, and ms spent BLOCKED (on monitors) and WAITING, since the previous thread dump; -1 when unknown. */
    public final long allocBytes, blockedMs, waitedMs;

    ThreadSample(ThreadInfo info, String group, long cpuMs, List<String> path, String request, String endpoint, String task, long pauses, long blockedTimes,
                 long allocBytes, long blockedMs, long waitedMs, String requestId, long requestStart) {
        this.info = info;
        this.group = group;
        this.cpuMs = cpuMs;
        this.path = path;
        this.request = request;
        this.endpoint = endpoint;
        this.task = task;
        this.pauses = pauses;
        this.blockedTimes = blockedTimes;
        this.allocBytes = allocBytes;
        this.blockedMs = blockedMs;
        this.waitedMs = waitedMs;
        this.requestId = requestId;
        this.requestStart = requestStart;
    }

    /**
     * True when the thread never blocked, waited, parked or slept since the previous sample. Samples are minutes
     * apart, so seeing the same request or method twice does not mean it ran all that time; this does: a thread
     * that went back to its pool, or finished one job and waited for the next, would have paused. A thread that
     * was BLOCKED or WAITING in both samples is still in the same wait.
     */
    public boolean uninterrupted() { return pauses == 0; }

    /** True when the log has the counters needed for {@link #uninterrupted()} for this thread and interval. */
    public boolean pausesKnown() { return pauses >= 0; }

    public boolean inApp() { return info.inApp(); }

    /** The deepest application method: where the application code is when sampled. */
    public String deepestMethod() { return path.isEmpty() ? info.appFrame : path.get(path.size() - 1); }

    /** What the thread works on: the endpoint for request threads, the thread group with its task when the name has one, otherwise the thread group. */
    public String endpointOrGroup() { return endpoint != null ? endpoint : task != null ? group + ": " + task : group; }
}
