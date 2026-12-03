package com.icesolutions.tools.trendanalyser.model;

import java.util.ArrayList;
import java.util.List;

/**
 * One &lt;thread&gt; of a snapshot. Trend files from before mid-November 2026 read the threads one at a time, so two threads
 * of the same snapshot were not necessarily seen at the same moment; later ones take all threads in one call. The stack
 * is cut at 50 frames, so a deep one lacks its outermost callers.
 */
public final class ThreadInfo {
    public long id;
    public String name, state;
    /** CPU time since the thread started, ms; -1 when unknown. */
    public long cpu = -1;
    /**
     * How many times the thread has blocked on a monitor, and waited, parked or slept, since it started; -1 when
     * unknown. Unchanged between two samples means the thread never paused in between.
     */
    public long blockedCount = -1, waitedCount = -1;
    /** Bytes allocated, and ms spent BLOCKED and WAITING, since the thread started; -1 when unknown. */
    public long allocated = -1, blockedMs = -1, waitedMs = -1;
    /** Monitors this thread holds (&lt;holds&gt;), null when none. */
    public List<Held> holds;

    /** A monitor the thread holds: class, identity hash, and the stack frame where it was taken (null when not in the trace). */
    public record Held(String lockClass, String id, String frame) { }

    /** True when this thread holds the monitor with this identity hash. */
    public boolean holds(String lockId) {
        if (holds == null || lockId == null) return false;
        for (Held h : holds) if (lockId.equals(h.id())) return true;
        return false;
    }

    /** The monitor with this identity hash, null when the thread does not hold it. */
    public Held held(String lockId) {
        if (holds != null && lockId != null) for (Held h : holds) if (lockId.equals(h.id())) return h;
        return null;
    }
    /** The lock this thread waits for: its class, identity hash, and the thread that owns it (-1 when none). */
    public String lockClass, lockId, lockOwner;
    public long lockOwnerId = -1;
    /** Stack, top frame first, cleaned ("java.lang.Object.wait(Object.java:366)"); null unless in application code. */
    public List<String> frames = new ArrayList<>();
    public String topFrame;
    /** First (deepest) frame in the application package, null when the thread is not in application code. */
    public String appFrame;
    /** In application code, but in code that is left out on purpose (the trend writer itself). */
    public boolean ignored;

    public boolean inApp() { return appFrame != null; }

    public boolean isRunnable() { return "RUNNABLE".equals(state); }

    public boolean isBlocked() { return "BLOCKED".equals(state); }

    /** Parked or blocked: BLOCKED, WAITING or TIMED_WAITING. */
    public boolean isWaiting() { return "BLOCKED".equals(state) || "WAITING".equals(state) || "TIMED_WAITING".equals(state); }

    /** RUNNABLE, but in native code: mostly a thread that waits for the network, a selector or a child process. It uses no CPU there (native compression does, and shows it in its own CPU). */
    public boolean inNative() { return isRunnable() && topFrame != null && topFrame.endsWith("(Native Method)"); }

    /** The name says what the thread works on ("…: GET /api/x", "Scheduler-Worker 0: sync"), so it is in the middle of it. */
    public boolean named() { return name != null && name.indexOf(": ") > 0; }

    /** Doing work rather than idling: running, in I/O for a request or task, blocked on a monitor, or waiting for a lock another thread holds. */
    public boolean isWorking() { return (isRunnable() && (!inNative() || named())) || isBlocked() || lockOwnerId >= 0; }

    /** "dk.ice.ledger.Account@1111" */
    public String lockInstance() { return (lockClass == null ? "a lock" : lockClass) + (lockId != null ? "@" + lockId : ""); }
}
