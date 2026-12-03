package com.icesolutions.tools.trendanalyser.checks;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.icesolutions.tools.trendanalyser.analysis.Check;
import com.icesolutions.tools.trendanalyser.analysis.RunInfo;
import com.icesolutions.tools.trendanalyser.analysis.RunOutput;
import com.icesolutions.tools.trendanalyser.analysis.Sample;
import com.icesolutions.tools.trendanalyser.analysis.ThreadSample;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;
import com.icesolutions.tools.trendanalyser.report.Charts;
import com.icesolutions.tools.trendanalyser.report.Evidence;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Kind;
import com.icesolutions.tools.trendanalyser.report.Metric;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.report.Table;
import com.icesolutions.tools.trendanalyser.report.Table.Agg;
import com.icesolutions.tools.trendanalyser.util.DoubleList;
import com.icesolutions.tools.trendanalyser.util.Fmt;
import com.icesolutions.tools.trendanalyser.util.LongList;
import com.icesolutions.tools.trendanalyser.util.Stats;
import com.icesolutions.tools.trendanalyser.util.Tally;

/**
 * Application threads waiting for locks held by other threads, one entry per lock. A lock is its class plus where
 * the owner took it (from &lt;holds&gt;) or, when that is not in the file, where the threads wait for it; so two
 * unrelated {@code synchronized(Object)} locks are not mixed up.
 * <p>
 * Whether contention is a problem depends on what it costs, and samples are a poor measure of that. Trend files from
 * before mid-November 2026 read the threads one at a time: each reading stops the JVM for a moment, and a thread stopped
 * inside a short, often used lock makes the others pile up behind it. On a real JVM (JDK 21) that showed threads BLOCKED
 * 11 to 83 times as often as the JVM measured, and never one whose named owner really held the lock. Since then the
 * writer takes all threads in one call, at one moment, which is at most about twice what the JVM measured, with every
 * owner confirmed. Still a minute of blocking in three is easily missed or overrated by a sample every three minutes. So
 * the size comes from the JVM's own counters, which add up over the whole interval between two samples: for requests,
 * the time their threads were blocked on monitors as a part of the time requests spent on a thread (the web server's
 * dispatch time); for other threads, as a part of blocked and CPU time together. The samples only divide it between the
 * locks. A thread that is merely not waiting is no measure of work: selectors and idle socket readers are RUNNABLE all
 * day. Files without those counters fall back to counting samples, and say so.
 * <p>
 * For java.util.concurrent locks the JVM has no such counter, so their cost is always estimated from samples.
 * <p>
 * What is not measured (java.util.concurrent locks, and files without blocked times) is a note at most, unless a long
 * wait is proven: a waiter that never got the lock between two dumps, by its own counters, in several samples. Then it
 * is a warning. A lock that really stops the service also shows in the request times and in the check for hangs.
 * <p>
 * In older files "at the same time" means "in the same sample". With &lt;holds&gt; in the file, a waiter on a monitor
 * only counts there when the owner's own record holds that monitor (otherwise it changed hands between reading the two
 * threads).
 */
public final class LockCheck implements Check {
    static final double BOTTLENECK = 0.10;    // share of working time waiting for one lock: critical
    static final double COSTLY = 0.02;        // ...warning
    static final int MIN_COST_SAMPLES = 3;    // samples with waiters needed before the share of working time counts as a cost
    static final int PERSISTENT = 3;          // samples in a row with waiters...
    static final long PERSISTENT_MS = 10 * 60_000L;   // ...over at least this long: one holder kept it for minutes (warning)
    static final int PILEUP = 3;              // threads waiting at once: worth mentioning (info) even when rare...
    static final double MIN_BLOCKED = 0.001;  // threads blocked on average below which a lock is no problem, whatever it is a part of
    static final double PILEUP_COST = 0.005;  // ...when it costs this much of working time (when that is measured)
    static final double LONG_WAIT = 0.1;      // a waiter that was blocked for this part of the interval did not just pass through
    static final double MANY_BLOCKED = 1;     // threads blocked on average over an interval, for "many BLOCKED threads"
    static final int MAX_LOCKS = 2000;
    private static final Pattern IO_FRAME = Pattern.compile("^(java\\.net\\.|sun\\.nio\\.ch\\.|jdk\\.internal\\.net\\.|java\\.sql\\.|org\\.postgresql\\."
            + "|com\\.mysql\\.|oracle\\.jdbc\\.|com\\.microsoft\\.sqlserver\\.|org\\.mariadb\\.|java\\.io\\.(FileInputStream|FileOutputStream|RandomAccessFile))"
            + "|SocketDispatcher|socketRead|\\.read0\\(|\\.write0\\(");

    static final Kind CONTENTION = Kind.problem("lock-pileup", "Lock contention");
    static final Kind BLOCKED = Kind.problem("blocked", "Many BLOCKED threads");
    private static final Evidence BLOCKED_EVIDENCE = Evidence.series("BLOCKED application threads", "int", "appBlocked", "appBlockedAvg").sparkPeak();
    public static final Metric BLOCKED_SHARE = Metric.of("blockedShare", "Requests blocked on monitors (share of the time they spend on a thread)", "pct", 65).column("Blocked");
    /** Only for files without blocked times: what a sample sees of short locks is mostly the sampling itself. */
    public static final Metric PEAK_BLOCKED = Metric.of("maxBlocked", "Peak BLOCKED application threads", "int", 66);

    /** One lock, followed through the run. */
    private static final class Lock {
        final String lockClass, takenIn;   // takenIn: the owner's frame (from <holds>), null when not known
        final String waitSite;             // the waiting method, when takenIn is not known
        long waiterSamples, blockedMs, firstTs, lastTs, maxTs, streakFrom, longestFrom, longestTo;
        int samples, maxWaiters, streak, longestStreak, lastDump = -2;
        int provenSamples, lastProven = -1;   // samples with a waiter that never got the lock since the dump before
        boolean monitor = true;             // synchronized; false for a java.util.concurrent lock
        long requestWaiters;                // of waiterSamples, how many by threads of a group that serves requests
        final Tally waitingIn = new Tally(1), owners = new Tally(1);
        String ownerAtMax, ownerTopAtMax;
        final LongList sampleIdx = new LongList(), waiters = new LongList();   // per sample with waiters, for the chart

        Lock(String lockClass, String takenIn, String waitSite) { this.lockClass = lockClass; this.takenIn = takenIn; this.waitSite = waitSite; }

        /** "OrderIndex", or for a generic lock class (Object, ReentrantLock) where it is: "the lock taken in PriceCache.refresh". */
        String name() {
            boolean generic = lockClass.startsWith("java.") || lockClass.startsWith("jdk.") || lockClass.equals("?");
            if (!generic) return Names.simpleName(lockClass);
            return takenIn != null ? "the lock taken in " + Names.shortMethod(Names.method(takenIn)) : "the lock waited for in " + Names.shortMethod(waitSite);
        }

        String subject() { return lockClass + " @ " + (takenIn != null ? Names.method(takenIn) : waitSite); }
    }

    private final Map<String, Lock> locks = new LinkedHashMap<>();
    private final Map<String, Lock> takenAt = new HashMap<>();   // by lock class and waiting method: the lock whose holder was confirmed there
    private final DoubleList blockedAvg = new DoubleList();
    private int samples;   // with a thread dump
    private long workingSamples, wallMs;
    /** Measured, for threads of groups that serve requests [0] and other application threads [1]: samples seen BLOCKED, ms blocked, ms of work (dispatch time; blocked and CPU). */
    private final long[] blockedSamples = new long[2], blockedMs = new long[2], workMs = new long[2];
    private long blockedTimes;
    private final java.util.Set<String> requestGroups = new java.util.HashSet<>(), appGroups = new java.util.HashSet<>();
    private double avgAtMaxBlocked = Double.NaN;
    private int maxBlocked, changedHands, largestLockAtMaxBlocked;
    private long maxBlockedTs;
    private boolean hasBlockedTime, dispatchKnown;
    private long requestCpu;
    private List<String> locksAtMaxBlocked = List.of();

    @Override
    public java.util.Set<String> needs() { return java.util.Set.of("threads"); }

    @Override
    public void onSample(Sample s) {
        dispatched(s);
        if (!s.threadsKnown) { blockedAvg.add(Double.NaN); return; }   // no thread dump: not counted at all
        samples++;
        if (s.threadDeltasKnown) wallMs += s.threadDt;
        if (s.threadDeltasKnown && s.appBlockedMs >= 0) { blockedAvg.add((double) s.appBlockedMs / s.threadDt); hasBlockedTime = true; }
        else blockedAvg.add(Double.NaN);
        if (s.threadDeltasKnown && s.appBlockedMs >= 0) measure(s);
        Map<Lock, Integer> waiting = new HashMap<>();
        java.util.Set<Lock> kept = new java.util.HashSet<>();   // locks a waiter waited for through a good part of the interval
        int blocked = 0;
        for (ThreadSample t : s.threads) {
            if (!t.inApp()) continue;
            if (t.info.isWorking()) workingSamples++;
            if (t.info.isBlocked()) blocked++;
            int who = t.request != null || requestGroups.contains(t.group) ? 0 : 1;
            if (t.info.isBlocked()) blockedSamples[who]++;
            if (t.info.lockOwnerId < 0 || inCycle(t, s)) continue;   // a cycle is the deadlock check's to report
            ThreadSample owner = s.byId.get(t.info.lockOwnerId);
            if (t.info.isBlocked() && s.snap.holdsLogged && owner != null && !owner.info.holds(t.info.lockId)) {
                changedHands++;
                // where the JVM measures blocking, the wait is real and its size does not come from here: only its holder is unknown
                if (!t.pausesKnown() || t.blockedMs < 0) continue;
            }
            ThreadInfo.Held held = owner == null ? null : owner.info.held(t.info.lockId);
            Lock lock = lock(t, held);
            if (lock == null) continue;
            waiting.merge(lock, 1, Integer::sum);
            if (!t.info.isBlocked()) lock.monitor = false;
            if (who == 0) lock.requestWaiters++;
            if (t.uninterrupted() && lock.lastProven != samples) { lock.provenSamples++; lock.lastProven = samples; }
            boolean known = t.pausesKnown() && t.blockedMs >= 0;
            if (!known || t.uninterrupted() || t.blockedMs >= LONG_WAIT * s.threadDt || !t.info.isBlocked()) { kept.add(lock); }
            lock.waitingIn.add(t.info.appFrame, 1);
            if (held != null || !s.snap.holdsLogged || !t.info.isBlocked()) lock.owners.add(Names.group(t.info.lockOwner), 1);
            if (t.blockedMs > 0) lock.blockedMs += t.blockedMs;
            // where the owner was: only when its own record confirms it holds the lock, otherwise its stack may be from after it let go
            if (held != null && waiting.get(lock) > lock.maxWaiters) { lock.ownerAtMax = owner.info.appFrame; lock.ownerTopAtMax = owner.info.topFrame; }
        }
        int largest = 0;
        for (Map.Entry<Lock, Integer> e : waiting.entrySet()) {
            Lock l = e.getKey();
            int n = e.getValue();
            largest = Math.max(largest, n);
            if (l.samples++ == 0) l.firstTs = s.ts;
            l.lastTs = s.ts;
            l.waiterSamples += n;
            l.sampleIdx.add(s.index);
            l.waiters.add(n);
            if (n > l.maxWaiters) { l.maxWaiters = n; l.maxTs = s.ts; }
            if (!kept.contains(l)) continue;   // the waiters passed through quickly: that says nothing about a holder that keeps it
            l.streak = l.lastDump == samples - 1 ? l.streak + 1 : 1;   // counted in thread dumps: snapshots without one say nothing
            if (l.streak == 1) l.streakFrom = s.ts;
            l.lastDump = samples;
            if (l.streak > l.longestStreak) { l.longestStreak = l.streak; l.longestFrom = l.streakFrom; l.longestTo = s.ts; }
        }
        if (blocked > maxBlocked) {
            maxBlocked = blocked;
            maxBlockedTs = s.ts;
            avgAtMaxBlocked = s.threadDeltasKnown && s.appBlockedMs >= 0 ? (double) s.appBlockedMs / s.threadDt : Double.NaN;
            largestLockAtMaxBlocked = largest;
            locksAtMaxBlocked = waiting.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3)
                    .map(e -> e.getKey().name() + " (" + e.getValue() + " waiting)").toList();
        }
    }

    /** The lock a thread waits for: by class and where the owner took it, or where the thread waits when that is unknown. */
    private Lock lock(ThreadSample t, ThreadInfo.Held held) {
        String cls = t.info.lockClass == null ? "?" : t.info.lockClass;
        String takenIn = held != null ? held.frame() : null;
        String waitSite = cls + "\t" + Names.method(t.info.appFrame);
        if (takenIn == null && takenAt.containsKey(waitSite)) return takenAt.get(waitSite);   // seen before with its holder: the same lock
        String key = takenIn != null ? cls + "\tT" + Names.method(takenIn) : cls + "\tW" + Names.method(t.info.appFrame);
        Lock l = locks.get(key);
        if (l == null) {
            if (locks.size() >= MAX_LOCKS) return null;
            l = new Lock(cls, takenIn, Names.method(t.info.appFrame));
            locks.put(key, l);
        }
        if (takenIn != null) takenAt.put(waitSite, l);
        return l;
    }

    @Override
    public void finish(RunInfo run, RunOutput out) {
        if (hasBlockedTime) out.threadSeries(Charts.APP_STATES, "appBlockedAvg", "BLOCKED, average over the interval", 8, true, blockedAvg.toArray());
        List<Lock> byCost = locks.values().stream().sorted((a, b) -> Long.compare(b.waiterSamples, a.waiterSamples)).toList();

        Table t = Table.of("Locks that application threads waited for",
                        "One row per lock: its class and where the owner took it (needs <holds> in the file) or where the threads wait. "
                        + "Working time = share of the application's working time spent waiting for this lock: for monitors measured by the JVM (when the file has blocked and waiting times) and divided between the locks by what the samples saw, otherwise estimated from samples. "
                        + "“quick” = threads were seen waiting, but the JVM measured next to no blocking: a short lock that is used often, which taking the snapshot itself makes look busy. "
                        + "Blocked time = ms the waiters spent BLOCKED in the intervals before those samples (est.)."
                        + (changedHands > 0 ? " " + Fmt.count(changedHands, "wait") + " without a confirmed holder: the owner's own record did not hold the lock, so it changed hands "
                        + "between reading the two threads" + (measured() ? "." : "; left out, as the file does not measure blocking.") : ""))
                .col("Lock", "code").col("Taken in", "code").col("Waiting in (mostly)", "code").col("Held by", "code")
                .col("Samples", "int").col("Max waiters", "int").col("Working time", "pct").col("Blocked time (est.)", "ms").col("Assessment", "text")
                .mergeByKey(3, "Samples", Agg.SUM, "Max waiters", Agg.MAX, "Blocked time (est.)", Agg.SUM);
        for (Lock l : byCost) {
            Object[] a = assessment(l);
            t.row(l.lockClass, l.takenIn == null ? "" : l.takenIn, top(l.waitingIn), top(l.owners), l.samples, l.maxWaiters,
                    100 * lost(l), hasBlockedTime ? l.blockedMs : null, a[0]).mark((Severity) a[2]);
        }
        out.table(t);

        for (Lock l : byCost) report(l, run, out);

        // many BLOCKED threads at once, but not explained by one lock (that one has its own finding)
        if (maxBlocked >= 5 && largestLockAtMaxBlocked < maxBlocked / 2.0 && !(avgAtMaxBlocked < MANY_BLOCKED)) {
            Finding f = Finding.warning(BLOCKED, maxBlocked + " application threads BLOCKED in one sample, on several locks").fact("When", Fmt.time(maxBlockedTs));
            for (String l : locksAtMaxBlocked) f.code("Lock", l);
            double avgPeak = Stats.max(blockedAvg.toArray());
            if (hasBlockedTime && !Double.isNaN(avgPeak)) f.fact("Blocked on average", Fmt.f("up to %.1f threads over a whole interval", avgPeak));
            f.action("Open the locks table for " + Fmt.time(maxBlockedTs) + ": the locks listed there are what they waited for.").seen(maxBlockedTs, maxBlockedTs);
            out.add(f.detail("Many threads waiting on monitors at once, spread over several locks: often a shared resource (pool, cache, log) that everything goes "
                    + "through.").evidence(BLOCKED_EVIDENCE));
        }
        if (measured()) out.metric(BLOCKED_SHARE, work(0) > 0 ? Math.min(100, 100.0 * blockedMs[0] / work(0)) : Double.NaN);
        else out.metric(PEAK_BLOCKED, samples > 0 ? (double) maxBlocked : null);
    }

    /** True when following the owners from this thread leads back to it: a lock cycle (deadlock), not contention. */
    private static boolean inCycle(ThreadSample t, Sample s) {
        long cur = t.info.lockOwnerId;
        for (int k = 0; k < 64 && cur >= 0; k++) {
            if (cur == t.info.id) return true;
            ThreadSample o = s.byId.get(cur);
            if (o == null) return false;
            cur = o.info.lockOwnerId;
        }
        return false;
    }

    /** Adds what the JVM and the web server measured since the last thread dump. */
    private void measure(Sample s) {
        for (ThreadSample t : s.threads) { if (t.request != null) requestGroups.add(t.group); if (t.inApp()) appGroups.add(t.group); }
        long background = 0;
        for (ThreadSample t : s.threads) {
            if (t.blockedMs < 0) continue;
            if (requestGroups.contains(t.group)) { blockedMs[0] += t.blockedMs; requestCpu += t.cpuMs; }
            else if (appGroups.contains(t.group)) { blockedMs[1] += t.blockedMs; background += t.blockedMs + t.cpuMs; }
        }
        workMs[1] += background;
        blockedTimes += Math.max(0, s.appBlockedTimes);
    }

    /** Time requests spent on a thread since the previous snapshot, from the web server's own counter. */
    private void dispatched(Sample s) {
        if (s.requests == null) return;
        workMs[0] += s.requests.dispatchMs() >= 0 ? s.requests.dispatchMs() : s.requests.timeMs();   // nearly the same
        dispatchKnown = true;
    }

    /** True when the file has the JVM's blocked times, so the cost of monitors is measured. */
    private boolean measured() { return hasBlockedTime && workMs[0] + workMs[1] + requestCpu > 0; }

    /** The time a kind of thread worked: for requests the dispatch time, or blocked and CPU time when the file does not have it. */
    private double work(int who) { return who == 0 && !dispatchKnown ? blockedMs[0] + requestCpu : workMs[who]; }

    /** Measured time (ms) that threads of a kind were blocked on this lock: all they were blocked, divided by what the samples saw. */
    private double blockedOn(Lock l, int who) {
        long waiters = who == 0 ? l.requestWaiters : l.waiterSamples - l.requestWaiters;
        return blockedSamples[who] == 0 ? 0 : (double) waiters / blockedSamples[who] * blockedMs[who];
    }

    /** The kind of threads (0 requests, 1 others) the lock costs most, as a part of their work. */
    private int costsMost(Lock l) { return part(l, 1) > part(l, 0) ? 1 : 0; }

    private double part(Lock l, int who) { return work(who) > 0 ? Math.min(1, blockedOn(l, who) / work(who)) : 0; }

    /** The part of the working time lost to a lock: measured for monitors when the file allows, otherwise estimated from samples. */
    private double lost(Lock l) {
        if (measured() && l.monitor) return blockedOn(l, 0) + blockedOn(l, 1) < MIN_BLOCKED * wallMs ? 0 : part(l, costsMost(l));
        return workingSamples > 0 ? (double) l.waiterSamples / workingSamples : 0;
    }

    /** What the cost is a part of. */
    private String of(Lock l) {
        return !measured() || !l.monitor ? "of the application's working time" : costsMost(l) == 0 ? "of the time requests spend on a thread" : "of the work of background threads";
    }

    /** How sure the cost is, for the texts. */
    private String how(Lock l) { return measured() && l.monitor ? "measured by the JVM, divided between the locks by what the samples saw" : "est. from samples"; }

    /** {short label for the table, sentence for the finding, severity or null when not worth a finding}. */
    private Object[] assessment(Lock l) {
        double lost = lost(l), seen = samples > 0 ? (double) l.samples / samples : 0;
        String often = Fmt.f("in %s of the samples", pct(seen));
        boolean enough = l.samples >= MIN_COST_SAMPLES, sure = measured() && l.monitor;
        if (enough && !sure && lost >= COSTLY) {
            boolean proven = l.provenSamples >= MIN_COST_SAMPLES;
            return new Object[]{"not measured", "Threads were seen waiting for it " + often + ", up to " + l.maxWaiters + " at once. How long is not measured"
                    + (l.monitor ? ": the file has no blocked times" : ": the JVM has no counter for this kind of lock")
                    + (proven ? ", but in " + l.provenSamples + " samples a thread had waited since the one before without getting it."
                              : ", and samples exaggerate short locks that are used often."), proven ? Severity.WARNING : Severity.INFO};
        }
        if (enough && lost >= BOTTLENECK)
            return new Object[]{"bottleneck", "A bottleneck: about " + pct(lost) + " " + of(l) + " is spent waiting for this lock.",
                    // without the server's own times, blocked and CPU time leave out I/O: the part is too large, so it is not critical
                    costsMost(l) == 0 && dispatchKnown ? Severity.CRITICAL : Severity.WARNING};
        if (enough && lost >= COSTLY)
            return new Object[]{"costly", "Recurring: threads wait for it " + often + ", together about " + pct(lost) + " " + of(l) + ".", Severity.WARNING};
        if (l.longestStreak >= PERSISTENT && l.longestTo - l.longestFrom >= PERSISTENT_MS)
            return new Object[]{"persistent", "Persistent: threads waited for it in " + l.longestStreak + " samples in a row (" + Fmt.dur(l.longestTo - l.longestFrom)
                    + "), so the holder kept it, or kept getting it, for minutes.", Severity.WARNING};
        if (measured() && l.monitor && lost < PILEUP_COST) return new Object[]{"quick", null, null};   // seen in samples, but the JVM measured next to no blocking
        if (l.maxWaiters >= PILEUP && !enough)
            return new Object[]{"brief", "Seen " + (l.samples == 1 ? "once" : l.samples + " times") + ": " + l.maxWaiters + " threads piled up at once, in "
                    + Fmt.count(l.samples, "sample") + " of " + samples + ". That is too few to say what the lock costs; a problem only if it recurs.", Severity.INFO};
        if (l.maxWaiters >= PILEUP)
            return new Object[]{"brief", "Brief: " + l.maxWaiters + " threads piled up at once, but only " + often + " and about " + pct(lost)
                    + " " + of(l) + ". Usually natural (requests arriving together); a problem only if it grows or recurs.", Severity.INFO};
        return new Object[]{"rare", null, null};
    }

    private void report(Lock l, RunInfo run, RunOutput out) {
        Object[] a = assessment(l);
        if (a[2] == null) return;
        Severity sev = (Severity) a[2];
        double lost = lost(l);
        String title = switch ((String) a[0]) {
            case "brief" -> "Brief pile-up on " + l.name() + ": " + l.maxWaiters + " threads waiting at once";
            case "not measured" -> "Threads wait for " + l.name() + ": seen in " + l.samples + " of " + samples + " samples, not measured";
            case "persistent" -> "Lock contention on " + l.name() + ": waited for in " + l.longestStreak + " samples in a row";
            default -> "Lock contention on " + l.name() + ": " + pct(lost) + " " + of(l) + " is spent waiting";
        };
        Finding f = Finding.of(sev, CONTENTION, title)
                .fact("Assessment", a[1])
                .fact("Cost", (l.samples >= MIN_COST_SAMPLES ? pct(lost) + " " + of(l) + " (" + how(l) + ")"
                        : "not known: seen in too few samples (" + pct(lost) + " of the working thread-samples of this run)")
                        + (measured() && l.monitor ? "; " + blockedOnAverage((blockedOn(l, 0) + blockedOn(l, 1)) / Math.max(1, wallMs)) : ""))
                .fact("Each wait", measured() && l.monitor && blockedTimes > 0 ? wait((double) (blockedMs[0] + blockedMs[1]) / blockedTimes) + " on average over all monitors (" + Fmt.f("%,d", blockedTimes) + " waits in the run)" : null)
                .fact("How often", Fmt.f("in %d of %d samples (%s); longest %d in a row", l.samples, samples, pct(samples > 0 ? (double) l.samples / samples : 0), l.longestStreak))
                .fact("Most at once", l.maxWaiters + " thread" + (l.maxWaiters == 1 ? "" : "s") + ", at " + Fmt.time(l.maxTs))
                .code("Lock", l.lockClass)
                .code("Held by", top(l.owners))
                .code("Taken in", l.takenIn);
        boolean io = l.ownerTopAtMax != null && IO_FRAME.matcher(l.ownerTopAtMax).find();
        if (l.ownerAtMax != null) f.code("Owner was in", l.ownerAtMax + (io ? ", doing I/O in " + l.ownerTopAtMax : ""));
        f.codeLines("Waiting in", l.waitingIn.sortedBy(0).stream().limit(3)
                .map(e -> e.getKey() + Fmt.f(" (%.0f %%)", 100.0 * e.getValue()[0] / Math.max(1, l.waiterSamples))).toList());
        String holder = l.takenIn != null ? Names.shortMethod(Names.method(l.takenIn)) : l.ownerAtMax != null ? Names.shortMethod(Names.method(l.ownerAtMax)) : null;
        if (sev != Severity.INFO) f.action(io ? "Move the I/O out of the locked section" + (holder == null ? "" : " in " + holder) + ": do the network or database call first, then take the lock to store the result."
                : "Shorten what happens under the lock" + (holder == null ? "" : " in " + holder) + ", split the lock, or use a concurrent structure.");
        if (l.samples >= MIN_COST_SAMPLES && measured() && l.monitor) f.share(lost, of(l)).rate(100 * lost, "pct");
        f.seen(l.firstTs, l.lastTs);
        out.add(f.detail("The work done while holding the lock is what the others wait for. "
                        + (io ? "The owner was doing I/O (network or database) while holding it: move that out of the locked section. "
                              : "Shorten the locked section, split the lock, or use a concurrent structure. ")
                        + "“Cost” says how much of the work this lock holds up.")
                .evidence(Evidence.counts("Threads waiting for " + l.name(), run.times(), l.sampleIdx, l.waiters))
                .about(l.subject()));
    }

    private static String wait(double ms) { return ms >= 1 ? Fmt.f("%.0f ms", ms) : Fmt.f("%.0f µs", ms * 1000); }

    private static String blockedOnAverage(double threads) {
        return threads < 0.01 ? "under 0.01 threads blocked on it on average" : Fmt.f("on average %.2f threads blocked on it", threads);
    }

    private static String top(Tally t) {
        List<Map.Entry<String, long[]>> s = t.sortedBy(0);
        return s.isEmpty() ? "" : s.get(0).getKey() + (s.size() > 1 ? " (+" + (s.size() - 1) + " more)" : "");
    }

    private static String pct(double share) { return share * 100 < 10 ? Fmt.f("%.1f %%", share * 100) : Fmt.f("%.0f %%", share * 100); }
}
