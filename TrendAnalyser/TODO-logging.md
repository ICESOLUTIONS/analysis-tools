# Logging TODO

What to add to the application's trend writer (in the package of `Settings.TREND_WRITER`), so that the analyser has facts where it now has guesses. Best value first. What the analyser itself should do is in [TODO-features.md](TODO-features.md).

**How to keep this file.** One entry per idea: what to log, which question it answers, what the report says without it, an example. Enough for someone new to understand the idea; no plan for building it. An entry that is in the writer but not yet in a file gets a *Status* line. Move it to *Done* when a real trend file has it (its number is not used again), and take the matching entry in the feature TODO along. Ideas that were turned down stay in the last section with the reason.

**About the examples.** Every example was compiled and run on JDK 21 (G1) on 2026-11-30 (L13: 2026-12-01) with JDOM 2, Jetty 10.0.24, commons-pool 2.12 and commons-dbcp 2.12. Element and attribute names are suggestions. Names in the files are read by `src/com/icesolutions/tools/trendanalyser/input/SnapshotParser.java`; unknown elements are ignored, so the writer can go first.

| | What | Becomes a fact | Size | Analyser reads it? |
|---|---|---|---|---|
| L3 | Stack depth: more for own code, less for the rest | Complete call paths, smaller files | few lines | yes, nothing to change |
| L5 | GC cause and longest pause | Who asks for full GCs; one long pause among short ones | ~40 lines | no |
| L6 | Counters per endpoint (and task) | Which endpoint is slow, costly or failing | ~40 lines + filter | no |
| L7 | Longest standstill | GC, or something outside the JVM? | ~15 lines | no |
| L12 | Class histogram once a day | Which class leaks | exists | recognised, classes not analysed |
| L13 | Temporary counters for one question | How often something is called and how long it takes, before and after a fix | 6 lines per place, on top of L6 | no |

---

## L3 Stack depth

Now: `threads.getThreadInfo(threads.getAllThreadIds(), true, false, 50)`. Wish: deep stacks for threads in own code, the top frames only for all others.

**Why.** 50 frames cut request stacks from the outside, so the callers at the bottom (the servlet filters) are lost and the same work shows up under different parents in the call tree. Full stacks of threads outside `dk.ice` are 63 % of a snapshot, and only their top frames are used. The limit does not hide held locks.

```java
ThreadInfo[] infos = threads.getThreadInfo(threads.getAllThreadIds(), true, false, 200);

/** What to write of a stack: all of it when it is in our own code, else the top. */
static List<StackTraceElement> frames(ThreadInfo info) {
    StackTraceElement[] stack = info.getStackTrace();
    boolean app = Arrays.stream(stack).anyMatch(f -> f.getClassName().startsWith("dk.ice."));
    return Arrays.asList(stack).subList(0, Math.min(stack.length, app ? stack.length : 3));
}
```

**Reference.** [java.lang.management.ThreadMXBean](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/ThreadMXBean.html)

## L5 GC cause and longest pause

Per collector and cause: how many, how long in all, and the longest pause since the snapshot before.

**Why.** The counters say "8 GCs, 900 ms" for three minutes. They cannot say who asked for a full GC (`System.gc()`, RMI, a heap dump, a full heap), and a single 30 s pause can hide among many short ones.

```xml
<gc-causes>
    <cause gc="G1 Young Generation" name="G1 Evacuation Pause" count="8" time="44" longest="9" />
    <cause gc="G1 Old Generation" name="System.gc()" count="1" time="16" longest="16" />
</gc-causes>
```

**Example.** [writer/GcCauses.java](writer/GcCauses.java): a listener when the application starts, one call per snapshot.
**Reference.** [GarbageCollectionNotificationInfo](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.management/com/sun/management/GarbageCollectionNotificationInfo.html)

## L6 Counters per endpoint, and per scheduled task

Calls, time, CPU, errors and the longest call of every endpoint. Where it can be had: also the time spent in the database.

**Why.** Samples see what happens to run at one moment in three minutes. Jetty counts requests only all together. So which endpoint is slow, costs the CPU or fails is estimated from sightings, and "is it us or the database" is not known at all.

```xml
<endpoints>
    <endpoint name="GET /api/order/{id}" calls="1042" time="38211" cpu="9120" errors="3" longest="812" />
</endpoints>
```

**Example.** [writer/EndpointCounters.java](writer/EndpointCounters.java), with the lines for the servlet filter that names the request threads in its comment. Endpoint names must have no ids, no query string and no user: `endpoint(...)` in `src/com/icesolutions/tools/trendanalyser/model/Names.java` is how the analyser shortens them.

## L7 Longest standstill

The longest time, since the snapshot before, that no thread of the JVM could run.

**Why.** Nothing in the JVM can run while it stands still, so a small thread that wakes up late has measured a standstill whatever the reason: GC, swapping, a paused virtual machine, a machine without free CPU. Next to the GC pauses (L5) it tells "GC did it" from "something outside did". Now the report only sees samples that came late by a minute or more.

```java
static final AtomicLong longestStall = new AtomicLong();

static void startStallDetector() {
    Thread t = new Thread(() -> {
        long last = System.nanoTime();
        while (true) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            long now = System.nanoTime();
            longestStall.accumulateAndGet((now - last) / 1_000_000 - 100, Math::max);
            last = now;
        }
    }, "stall-detector");
    t.setDaemon(true);
    t.start();
}
// in every snapshot:
info.setAttribute("longest-stall", String.valueOf(longestStall.getAndSet(0)));   // ms
```

Tested by stopping the process for 2 s: it reported 1,953 ms, and 1 ms when left alone. What the report has today: `checks/GapCheck.java`.

## L12 Class histogram once a day

**Why.** The report can say that the heap leaks and how fast, not which class does. Two histograms some hours apart do.

**Cost.** A live histogram runs one full GC. The analyser leaves that GC out of the full GCs it counts.

**Example.** [writer/ClassHistogram.java](writer/ClassHistogram.java). Reading the classes is parked on the owner's word ("not now"), see F12 in the feature TODO.

## L13 Temporary counters for one question

A count, with the time it took, around one piece of code, put in while a problem is being looked at and taken out when the fix has proven itself.

**Why.** "How often is the nightly price export called?" cannot be answered from snapshots three minutes apart: most calls fall between two of them, and whatever is seen says nothing about how many there were. The same holds for anything short, rare or bursty. A count in the application answers it exactly, and shows per run whether a fix made a difference. The analyser side is F21 in the feature TODO.

**Today.** Not at all, except when the work is a request with an endpoint of its own (then L6 counts it) or has its name on the thread (`Scheduler-Worker 0: …`), and then only when a snapshot happens to catch it.

```java
long start = System.nanoTime();
boolean failed = true;
try {
    export();
    failed = false;
} finally {
    EndpointCounters.served("probe: price export", (System.nanoTime() - start) / 1_000_000, 0, failed);
}
```

```xml
<endpoint name="probe: price export" calls="2" time="80" cpu="0" errors="0" longest="40" />
```

**Example.** The counters are those of L6, [writer/EndpointCounters.java](writer/EndpointCounters.java); a prefix such as `probe:` tells temporary ones from endpoints. Undecided: whether a probe can be switched on without a new build.

---

## Done

- **Application version and build** (was L1), since 2026-12-01: `<version version="Shop® 5 " build="20261201234212" company="…" />` in `<system>`. The analyser reads it; another build counts as another version.
- **Shutdown marker** (was L2), since 2026-12-01: `<shutdown timestamp="…" tz="…">2026/12/02 09:12:03</shutdown>` after the last `</info>`, in the same form as `<date>`, written by a shutdown hook. The analyser reads it. A run without it, in a folder whose runs write it, was killed or crashed.
- **Old generation before and after each collector's last GC** (was L4), since 2026-12-02: `<pool id="G1 Old Gen" last-before="…" last-after="…" />` in each `<gc>`. The analyser uses it for full GCs: what each one freed, exactly. What the other collectors' values could add is F14.
- **CPU of the whole machine** (was L8): `cpu-processload` on `<system>`, 0–1. Despite its name it is the machine's load, not this JVM's: in the file of 2026-11-13 it says 9.1 % where the JVM's own counter gives 0.3 % of the 16 cores for the same three minutes. Read since 2026-12-02: a line in the CPU chart, and a finding when other processes keep the CPU full.
- **Direct buffers by name** (was L14), since 2026-12-02: `<buffer name="direct" count="21" used="312326" total="312326" />` in `<runtime>`. Read: a line in the non-heap chart, and a finding when they keep growing.
- **Total allocated bytes** (was L9), since 2026-12-02: `allocated-total` on `<threads>`, ended threads included. Read: the allocation rate comes from it, and the share of threads that ended between two samples is shown.
- **Jetty's utilised, ready and leased threads** (was L10), since 2026-12-02: `utilized`, `ready` and `leased` on the web server's `<threads>`. Read: busy threads are the utilised ones, and a pool counts as full against its maximum without the leased threads (acceptors and selectors never serve requests), as Jetty's own `utilization-rate` does.
- **Object and connection pools** (was L11), since 2026-12-02: `<object-pools><pool name="…" active="…" max="…" waiters="…" borrowed="…" longest-wait="…" /></object-pools>` at the end of `<threads>`. Read: a chart per pool, and a finding when threads wait for one, saying whether it is too small or its objects are held too long. `longest-wait` is the longest since the pool was made, not since the snapshot before.
- Committed virtual memory (`committed-vm`) and memory-mapped buffers, since 2026-12-01; not read (F13).

- All threads in one call, `getThreadInfo(ids, true, false, 50)`, since mid-November 2026. Before that threads were read one at a time, which made short locks look 11 to 83 times as contended as they were.
- Per thread: allocated bytes, blocked and waiting time and counts. Held monitors (`<holds>`).
- `<current>` and `<peak>` per memory pool; `last-duration` of each collector.
- `<system>` with process CPU, cores, pid, class loading; `<statistics>` of Jetty; how long the snapshot took.
- The request's number and start time at the end of the thread name.

## Considered and dropped

- **Owned `ReentrantLock`s** in the dump (the second flag): 150–230 ms per call in a test, for little.
- **Memory of the process (RSS), child processes:** nothing in the report would change. (Direct buffers were on this line; they are logged now, see Done.)
- **Resetting the peaks** after each snapshot: other tools read them too, and the sizes around each GC (Done) and L5 give more.
- **Light snapshots every 15–30 s** between the thread dumps: the counters already add up over the whole interval. The analyser can read them if they ever come.
