package com.icesolutions.tools.trendanalyser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntUnaryOperator;

/**
 * Writes the trend file of one synthetic run: a web application with a thread pool that serves requests all the time,
 * sampled every three minutes. Everything that can go wrong is a field; the defaults are a healthy run.
 */
final class TestRun {
    static final int CYCLE = 4;   // samples per concurrent cycle
    static final long STEP = 180_000, MB = 1024 * 1024, HOUR = 3_600_000;
    static final String IGNORED = Settings.defaults().ignorePrefixes().get(0) + (Settings.defaults().ignorePrefixes().get(0).endsWith(".") ? "Writer" : "");
    static final String JB = "java.base@21.0.5/";
    static final List<String> TAIL = List.of("app//dk.ice.web.NamingFilter.doFilter(NamingFilter.java:66)",
            "org.eclipse.jetty.server.handler.ContextHandler.handle(ContextHandler.java:1)", JB + "java.lang.Thread.run(Thread.java:1583)");
    static final List<String> IDLE = List.of(JB + "jdk.internal.misc.Unsafe.park(Native Method)",
            "org.eclipse.jetty.util.thread.QueuedThreadPool.idleJobPoll(QueuedThreadPool.java:1)", JB + "java.lang.Thread.run(Thread.java:1583)");
    static final List<String> POOL_WAIT = List.of(JB + "jdk.internal.misc.Unsafe.park(Native Method)",
            "org.apache.commons.pool2.impl.LinkedBlockingDeque.takeFirst(LinkedBlockingDeque.java:1323)",
            "org.apache.commons.pool2.impl.GenericObjectPool.borrowObject(GenericObjectPool.java:308)",
            "org.apache.commons.dbcp2.PoolingDataSource.getConnection(PoolingDataSource.java:139)");

    /** A thread with its counters. */
    static final class T {
        final long id;
        final String base;
        long cpu, alloc, blocked, waiting, blockedCount, waitedCount;

        T(long id, String base) { this.id = id; this.base = base; }

        String xml(String name, String state, List<String> frames, String extra) {
            StringBuilder sb = new StringBuilder("<thread id=\"" + id + "\" name=\"" + name + "\" state=\"" + state + "\" allocated=\"" + alloc + "\" cpu=\"" + cpu
                    + "\" user=\"0\" blocked=\"" + blocked + "\" waiting=\"" + waiting + "\" blocked-count=\"" + blockedCount + "\" waiting-count=\"" + waitedCount + "\">" + extra);
            for (String f : frames) sb.append("<trace>").append(f).append("</trace>");
            return sb.append("</thread>\n").toString();
        }

        String idle() { waitedCount += 50; waiting += STEP; return xml(base, "TIMED_WAITING", IDLE, ""); }
    }

    final Random rng;
    final long start;
    final int samples;
    final List<T> jetty = new ArrayList<>();
    double cpuShare = 0.8;
    DoubleUnaryOperator busy = frac -> 0.3;                       // share of the pool's threads in a request, over the run (0–1)
    DoubleUnaryOperator oldAfterGc = h -> 1000;                   // MB after GC, by hours of uptime
    IntPredicate fullGc = i -> false;
    IntUnaryOperator completed = i -> 5000;                       // requests per interval
    IntUnaryOperator arriving = i -> 0;                            // requests that start in an interval in which none completes
    IntUnaryOperator poolBusy = i -> -1;                          // of 46, when not derived from the threads
    IntFunction<String> extraThreads = i -> "";
    IntPredicate gcHeavy = i -> false;
    IntUnaryOperator youngPause = i -> 0;                         // one young GC of this many ms more than usual, in the interval before the sample
    IntUnaryOperator threadCount = i -> 30, poolSize = i -> 46;   // live threads in all, and the web server's
    int poolMax = 46, requestMs = 20;                             // what the web server counts per request
    long serverPeak;                                              // most requests in flight at once, as the web server counts it
    java.util.function.IntToLongFunction clock = i -> 0;          // how far off the clock is
    int dumpEvery = 1;                                            // a thread dump in every this many snapshots
    IntToDoubleFunction machine;                                  // the whole machine's CPU load, 0–1; not written when null
    IntUnaryOperator directMb;                                    // direct buffers; not written when null
    long fullFreedMb = -1;                                        // the old generation before and after the last full GC is written, with this much freed
    int leased = -1;                                              // Jetty's utilized, ready and leased threads are written, with this many leased
    double allocTotalFactor = -1;                                 // allocated-total is written: what the threads in the dump allocated, times this
    IntFunction<long[]> objectPool;                               // a pool "db": {active, max, waiters, borrowed since start}; not written when null
    boolean threads = true, truncated, holderCaught = true, blockedTimes = true;
    String version, build = "20261201234212";   // of the application
    boolean shutdown;                            // the shutdown hook wrote its marker
    int lineShift;                                                // the application code moved by this many lines
    long lastHeapUsed = -1;
    int requestNo;

    TestRun(long seed, double startHour, double hours) {
        rng = new Random(seed);
        start = Instant.parse("2026-09-01T06:00:00Z").toEpochMilli() + (long) (startHour * HOUR);
        samples = (int) (hours * HOUR / STEP);
        for (int k = 0; k < 20; k++) jetty.add(new T(100 + k, "Jetty.thread-" + (100 + k)));
    }

    long at(int i) { return start + 60_000 + i * STEP; }

    String request(T t, String endpoint, int i) {
        return t.base + ": GET " + endpoint + "  bob@site(" + (++requestNo) + ":" + (at(i) + clock.applyAsLong(i) - 50 - rng.nextInt(300)) + ")";
    }

    void write(Path dir) throws IOException {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        long young = 0, youngMs = 0, full = 0, fullMs = 0, requests = 0, proc = 0, concurrent = 0, waiting = 0, maxActive = 0;
        long usage = 0, lastFullAfter = 0;   // what G1 says the old generation held after a GC: only set by concurrent cycles and full GCs, stale in between
        for (int i = 0; i < samples; i++) {
            double frac = (double) i / Math.max(1, samples - 1), hours = (at(i) - start) / (double) HOUR, p = busy.applyAsDouble(frac);
            StringBuilder th = new StringBuilder();
            int serving = 0;
            for (T t : jetty) {
                if (i > 0) {
                    t.cpu += (long) (p * cpuShare * STEP);
                    t.alloc += (long) (p * STEP * 2000);
                    t.waitedCount += 50 + rng.nextInt(200);
                    t.waiting += (long) ((1 - p) * STEP);
                }
                if (rng.nextDouble() >= p) { th.append(t.xml(t.base, "TIMED_WAITING", IDLE, "")); continue; }
                serving++;
                int k = rng.nextInt(6), leaf = rng.nextInt(6);
                th.append(t.xml(request(t, "/api/mod" + k + "/items?name=secret" + k, i), "RUNNABLE", frames("dk.ice.mod" + k + ".Worker" + leaf + ".step(Worker.java:10)",
                        "dk.ice.mod" + k + ".rest.Resource.get(Resource.java:20)"), ""));
            }
            th.append(extraThreads.apply(i));
            if (i > 0) {
                boolean heavy = gcHeavy.test(i);
                young += 20;
                youngMs += (heavy ? STEP / 2 : 120) + youngPause.applyAsInt(i);
                if (fullGc.test(i)) { full++; fullMs += 2500; }
                int done = completed.applyAsInt(i);
                requests += done;
                // requests that do not complete stay active; a thread that serves one at the sample is active too
                waiting = done == 0 ? waiting + arriving.applyAsInt(i) : 0;
                proc += (long) (jetty.size() * p * cpuShare * STEP * 1e6 * 1.1) + (heavy ? 8 * STEP * 900_000L : 0);
            }
            long old = (long) (oldAfterGc.applyAsDouble(hours) * MB), eden = 400 * MB, up = at(i) - start;
            boolean fullNow = i > 0 && fullGc.test(i);
            if (i == 0 || fullNow || i % CYCLE == 0) usage = old;
            if (fullNow) lastFullAfter = old;
            if (i > 0 && i % CYCLE == 0 && !fullNow) concurrent += 2;   // Remark and Cleanup
            long active = serving + waiting;
            maxActive = Math.max(Math.max(maxActive, active), serverPeak);
            long used = i == samples - 1 && lastHeapUsed > 0 ? lastHeapUsed : old + eden;
            int b = poolBusy.applyAsInt(i);
            sb.append("<info time=\"6000000\">\n");
            if (threads && i % dumpEvery == 0) sb.append("<threads").append(allocTotalFactor < 0 ? "" : " allocated-total=\"" + (long) (allocTotalFactor * jetty.stream().mapToLong(t -> t.alloc).sum()) + "\"").append(">\n<summary count=\"").append(threadCount.applyAsInt(i)).append("\" daemons=\"10\" peak=\"").append(threadCount.applyAsInt(i) + 45).append("\" created=\"30\" />\n").append(th).append(objectPool == null ? "" : poolXml(objectPool.apply(i))).append("</threads>\n");
            sb.append("<server><service running=\"true\" name=\"WebServer\"><threads count=\"").append(poolSize.applyAsInt(i)).append("\" idle=\"").append(poolSize.applyAsInt(i) - (b >= 0 ? b : serving) - Math.max(0, leased)).append("\" queued=\"0\" min=\"8\" max=\"").append(poolMax).append(leased < 0 ? "" : "\" utilized=\"" + (b >= 0 ? b : serving) + "\" ready=\"" + Math.max(0, poolMax - leased - (b >= 0 ? b : serving)) + "\" leased=\"" + leased).append("\"><statistics time=\"")
                    .append(up).append("\"><requests max=\"").append(maxActive).append("\" active=\"").append(active).append("\" total=\"").append(requests + active).append("\" /><request-timing total=\"").append(requests * requestMs).append("\" /><dispatch-timing total=\"").append(requests * requestMs).append("\" /><responses no4xx=\"0\" no5xx=\"0\" thrown=\"0\" /></statistics></threads></service></server>\n");
            sb.append("<system cpu-count=\"8\" cpu-processtime=\"").append(proc).append(machine == null ? "" : "\" cpu-processload=\"" + machine.applyAsDouble(i)).append("\">")
                    .append(version == null ? "" : "<version version=\"" + version + " \" build=\"" + build + "\" company=\"Acme\" />").append("<runtime pid=\"4711\" uptime-ms=\"").append(up).append("\" max-memory=\"6442450944\"><class-loading count=\"20000\" total=\"20000\" unloaded=\"0\" />")
                    .append(directMb == null ? "" : "<buffer name=\"mapped\" count=\"0\" used=\"0\" total=\"0\" /><buffer name=\"direct\" count=\"21\" used=\"" + directMb.applyAsInt(i) * MB + "\" total=\"1\" />").append("</runtime></system>\n");
            sb.append("<memory uptime=\"").append(up).append("\"><heap used=\"").append(used).append("\" committed=\"6442450944\" max=\"6442450944\" /><non-heap used=\"1\" committed=\"1\" max=\"-1\" />")
                    .append("<pool name=\"G1 Old Gen\" type=\"HEAP\"><usage used=\"").append(usage).append("\" committed=\"1\" max=\"6442450944\" /><current used=\"").append(old).append("\" committed=\"1\" max=\"6442450944\" /></pool>")
                    .append("<gc name=\"G1 Young Generation\" count=\"").append(young).append("\" time=\"").append(youngMs).append("\" /><gc name=\"G1 Concurrent GC\" count=\"").append(concurrent).append("\" time=\"0\" /><gc name=\"G1 Old Generation\" count=\"")
                    .append(full).append("\" time=\"").append(fullMs).append("\">")
                    .append(fullFreedMb < 0 || full == 0 ? "" : "<pool id=\"G1 Old Gen\" last-before=\"" + (lastFullAfter + fullFreedMb * MB) + "\" last-after=\"" + lastFullAfter + "\" />")
                    .append("</gc></memory>\n");
            sb.append("<date timestamp=\"").append(at(i) + clock.applyAsLong(i)).append("\" tz=\"Etc/UTC\">x</date>\n</info>\n");
        }
        // as the application's shutdown hook writes it: the same as <date>
        if (shutdown) sb.append("<shutdown timestamp=\"").append(at(samples - 1) + 30_000).append("\" tz=\"Etc/UTC\">").append(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(at(samples - 1) + 30_000))).append("</shutdown>\n");
        if (!blockedTimes) sb = new StringBuilder(sb.toString().replaceAll(" (blocked|waiting|allocated)=\"\\d+\"", ""));
        if (truncated) sb.setLength(sb.length() - 600);
        if (lineShift > 0) {
            String moved = java.util.regex.Pattern.compile("(dk\\.ice\\.[\\w.$]+\\(\\w+\\.java:)(\\d+)").matcher(sb).replaceAll(m -> m.group(1) + (Integer.parseInt(m.group(2)) + lineShift));
            sb = new StringBuilder(moved);
        }
        String name = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(start));
        Files.writeString(dir.resolve("trend" + name + ".trend"), sb);
    }

    static String poolXml(long[] p) {
        return "<object-pools><pool name=\"db\" active=\"" + p[0] + "\" max=\"" + p[1] + "\" waiters=\"" + p[2] + "\" borrowed=\"" + p[3] + "\" longest-wait=\"" + (p[2] > 0 ? 4000 : 10) + "\" /></object-pools>";
    }

    static List<String> frames(String... app) {
        List<String> f = new ArrayList<>();
        for (String a : app) f.add("app//" + a);
        f.addAll(TAIL);
        return f;
    }

    // ---------------------------------------------------------------- things that go wrong

    /** Live heap grows by this many MB an hour from 1000 MB, up to 5800. */
    TestRun leak(double mbPerHour) { oldAfterGc = h -> Math.min(5800, 1000 + mbPerHour * h); return this; }

    /** In the samples given, one thread holds a lock in PriceCache and others wait for it. */
    TestRun lock(int waiters, IntPredicate when) { return lock(waiters, when, STEP * 9 / 10); }

    /** The same, with the time each waiter was really blocked per interval, as the JVM measures it. */
    TestRun lock(int waiters, IntPredicate when, long blockedMs) {
        List<T> ts = new ArrayList<>();
        for (int k = 0; k <= waiters; k++) ts.add(new T(300 + k, "Jetty.thread-" + (300 + k)));
        add(i -> {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < ts.size(); k++) {
                T t = ts.get(k);
                if (!when.test(i)) sb.append(t.idle());
                else if (k == 0) sb.append(t.xml(request(t, "/api/price", i), "RUNNABLE", frames("dk.ice.order.PriceCache.refresh(PriceCache.java:44)", "dk.ice.order.PriceCache.get(PriceCache.java:30)"),
                        holderCaught ? "<holds class=\"dk.ice.order.PriceCache\" hash=\"555\" depth=\"1\" />" : "<holds class=\"dk.ice.Other\" hash=\"9\" depth=\"1\" />"));
                else {
                    t.blockedCount += blockedMs >= STEP ? (i == 0 ? 1 : 0) : blockedMs > STEP / 2 ? 1 : 400;
                    t.blocked += blockedMs;
                    t.waitedCount += blockedMs > STEP / 2 ? 0 : 50;
                    sb.append(t.xml(request(t, "/api/price", i), "BLOCKED", frames("dk.ice.order.PriceCache.get(PriceCache.java:30)"),
                            "<lock-wait class=\"dk.ice.order.PriceCache\" hash=\"555\" /><locked by=\"300\" ownername=\"Jetty.thread-300: GET /api/price  alice@site(1:1788256620000)\" name=\"dk.ice.order.PriceCache@22b\" />"));
                }
            }
            return sb.toString();
        });
        return this;
    }

    /** Requests that wait for a connection of one pool, from as many places in the application as there are waiters. */
    TestRun poolWait(int waiters, IntPredicate when) {
        List<T> ts = new ArrayList<>();
        for (int k = 0; k < waiters; k++) ts.add(new T(500 + k, "Jetty.thread-" + (500 + k)));
        add(i -> {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < ts.size(); k++) {
                T t = ts.get(k);
                if (!when.test(i) || rng.nextDouble() > 0.8) { sb.append(t.idle()); continue; }
                t.waiting += STEP / 2;
                t.waitedCount += 40;
                List<String> f = new ArrayList<>(POOL_WAIT);
                f.addAll(frames("dk.ice.mod" + k + ".Dao" + k + ".load(Dao.java:30)"));
                sb.append(t.xml(request(t, "/api/mod" + k + "/x", i), "WAITING", f, "<lock-wait class=\"java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject\" hash=\"4242\" />"));
            }
            return sb.toString();
        });
        return this;
    }

    /** Two threads that wait for each other's monitor in the last {@code n} samples. */
    TestRun deadlock(int n) {
        T a = new T(400, "Jetty.thread-400"), b = new T(401, "Jetty.thread-401");
        add(i -> {
            if (i < samples - n) return a.idle() + b.idle();
            return a.xml(a.base + ": POST /api/transfer  bob@site(1:" + (start + HOUR) + ")", "BLOCKED", frames("dk.ice.ledger.Account.debit(Account.java:40)"),
                    "<holds class=\"dk.ice.ledger.Account\" hash=\"1111\" depth=\"0\" /><lock-wait class=\"dk.ice.ledger.Account\" hash=\"2222\" /><locked by=\"401\" ownername=\"Jetty.thread-401: POST /api/transfer  mallory@site(2:1788256620000)\" name=\"dk.ice.ledger.Account@8ae\" />")
                    + b.xml(b.base + ": POST /api/transfer  eve@site(2:" + (start + HOUR) + ")", "BLOCKED", frames("dk.ice.ledger.Account.credit(Account.java:55)"),
                    "<holds class=\"dk.ice.ledger.Account\" hash=\"2222\" depth=\"0\" /><lock-wait class=\"dk.ice.ledger.Account\" hash=\"1111\" /><locked by=\"400\" ownername=\"Jetty.thread-400\" name=\"dk.ice.ledger.Account@457\" />");
        });
        return this;
    }

    /** In the last {@code n} intervals no request completes while most of the pool is busy. */
    TestRun hung(int n) {
        completed = i -> i >= samples - n ? 0 : 5000;
        arriving = i -> 8;
        busy = frac -> frac >= (samples - n) / (double) (samples - 1) ? 0.9 : 0.3;
        return this;
    }

    /** A request that stays open from the first sample to the last (a long poll). */
    TestRun longPoll(int n) {
        for (int k = 0; k < n; k++) {
            T t = new T(700 + k, "Jetty.thread-" + (700 + k));
            add(i -> { t.waiting += STEP; t.waitedCount += 5; return t.xml(t.base + ": GET /api/events  bob@site(" + t.id + ":" + (start + 30_000) + ")", "TIMED_WAITING",
                    frames("dk.ice.push.Events.await(Events.java:30)"), ""); });
        }
        return this;
    }

    /** Requests in one method, on one thread in this part of the samples: each sighting is a new request that reads from the network ({@code native}) or computes. */
    TestRun requests(String endpoint, String method, double share, boolean inNative) { return requests(endpoint, method, i -> rng.nextDouble() < share, inNative); }

    TestRun requests(String endpoint, String method, IntPredicate when, boolean inNative) {
        T t = new T(800 + Math.abs(endpoint.hashCode() % 100), "Jetty.thread-" + (800 + Math.abs(endpoint.hashCode() % 100)));
        add(i -> {
            if (i > 0) t.cpu += 5;
            t.waitedCount += 50;
            t.waiting += STEP / 2;
            if (!when.test(i)) return t.idle();
            List<String> f = frames(method);
            if (inNative) f.add(0, JB + "sun.nio.ch.SocketDispatcher.read0(Native Method)");
            return t.xml(request(t, endpoint, i), "RUNNABLE", f, "");
        });
        return this;
    }

    /** The thread that takes the snapshots, in the writer's own code. */
    TestRun writer() {
        T t = new T(70, "Scheduler-Worker 0");
        add(i -> { t.cpu += i > 0 ? 900 : 0; t.waitedCount += 3; return t.xml(t.base + ": trendSnapshot", "RUNNABLE",
                List.of(JB + "sun.management.ThreadImpl.dumpThreads0(Native Method)", "app//" + IGNORED + ".snapshot(X.java:10)", JB + "java.lang.Thread.run(Thread.java:1583)"), ""); });
        return this;
    }

    /** A thread that burns half a core in the same code all the time. */
    TestRun loop() {
        T t = new T(60, "SyncJob");
        add(i -> { t.cpu += i > 0 ? STEP / 2 + 5000 : 0; return t.xml(t.base, "RUNNABLE", List.of("app//dk.ice.sync.SyncJob.mergeAll(SyncJob.java:120)", JB + "java.lang.Thread.run(Thread.java:1583)"), ""); });
        return this;
    }

    void add(IntFunction<String> more) {
        IntFunction<String> before = extraThreads;
        extraThreads = i -> before.apply(i) + more.apply(i);
    }
}
