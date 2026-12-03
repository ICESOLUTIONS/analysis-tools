package com.icesolutions.tools.trendanalyser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.icesolutions.tools.trendanalyser.analysis.RunEnd.Cause;
import com.icesolutions.tools.trendanalyser.input.FileScanner;
import com.icesolutions.tools.trendanalyser.input.Progress;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.report.Finding;
import com.icesolutions.tools.trendanalyser.report.Json;
import com.icesolutions.tools.trendanalyser.report.ReportModel;
import com.icesolutions.tools.trendanalyser.report.Severity;
import com.icesolutions.tools.trendanalyser.summary.Problem;
import com.icesolutions.tools.trendanalyser.summary.Problem.Status;
import com.icesolutions.tools.trendanalyser.summary.Summary;
import com.icesolutions.tools.trendanalyser.summary.Summary.State;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * What the executive summary must say. Run with test.sh or test.bat; needs nothing but a JDK. The first group is the
 * important one: situations in which a green verdict would be wrong.
 */
public final class SummaryTest {
    private static final List<String> failures = new ArrayList<>();
    private static int count;

    private interface Body { void run() throws Exception; }

    private static void test(String name, Body body) {
        count++;
        try {
            body.run();
            System.out.println("  ok    " + name);
        } catch (AssertionError | Exception e) {
            failures.add(name);
            System.out.println("  FAIL  " + name + ": " + e);
            if (!(e instanceof AssertionError)) e.printStackTrace(System.out);
        }
    }

    private static void check(boolean ok, Object what) { if (!ok) throw new AssertionError(String.valueOf(what)); }

    private static Main.Analysis analyse(TestRun... runs) throws Exception {
        Path dir = Files.createTempDirectory("trend-test");
        try {
            for (TestRun r : runs) r.write(dir);
            return analyse(dir);
        } finally {
            delete(dir);
        }
    }

    private static Main.Analysis analyse(Path dir) throws Exception {
        java.io.PrintStream err = System.err;
        System.setErr(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));   // progress
        try {
            return Main.analyse(FileScanner.scan(List.of(dir), false).files(), new Progress(1, 1), 4);
        } finally {
            System.setErr(err);
        }
    }

    private static void delete(Path dir) throws Exception {
        try (Stream<Path> all = Files.walk(dir)) { for (Path p : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(p); }
    }

    private static Summary summary(TestRun... runs) throws Exception { return analyse(runs).summary(); }

    private static String kinds(Summary s) { return s.open.stream().map(p -> p.finding().kind.id()).collect(Collectors.joining(",")); }

    private static void notGreen(Summary s, String firstKind) {
        check(s.state == State.ACTION || s.state == State.ATTENTION, s.state + " but should not be green: " + s.lead);
        check(s.open.get(0).finding().kind.id().equals(firstKind), "first row should be " + firstKind + " but rows are " + kinds(s));
    }

    private static TestRun run(int n, double startHour, double hours) { return new TestRun(1000 + n, startHour, hours); }

    private static TestRun[] days(int n, double hours) {
        TestRun[] r = new TestRun[n];
        for (int i = 0; i < n; i++) r[i] = run(i, 24 * i, hours);
        return r;
    }

    public static void main(String[] args) throws Exception {
        Settings d = Settings.defaults();
        Settings.set(new Settings(d.inputs(), d.out(), d.open(), d.recursive(), d.appPrefix(), d.ignorePrefixes(), d.warmupMs(), ZoneOffset.UTC, d.threads(), false));

        System.out.println("Must not be green");
        test("18 minutes after the third crash with a full heap", () -> {
            Summary s = summary(run(0, 0, 10).leak(480), run(1, 12, 10).leak(480), run(2, 24, 10).leak(480), run(3, 36, 0.3));
            notGreen(s, "heap-leak");
            check(s.state == State.ACTION, s.state);
            check(s.open.get(0).ended().size() == 3, "ended " + s.open.get(0).ended());
        });
        test("after a deadlock that only the last sample shows", () -> {
            Summary s = summary(run(0, 0, 4).deadlock(1), run(1, 5, 2.5));
            notGreen(s, "deadlock-last-sample");
            check(s.state == State.ATTENTION, s.state);
            check(s.first.contains("Account.credit and Account.debit"), s.first);
        });
        test("a problem of every run, and no thread dumps in the latest", () -> {
            TestRun[] r = days(5, 6);
            for (int i = 0; i < 4; i++) r[i].lock(4, x -> true);
            r[4].threads = false;
            notGreen(summary(r), "lock-pileup");
        });
        test("a problem of every run that is only small in the latest", () -> {
            TestRun[] r = days(4, 6);
            for (int i = 0; i < 3; i++) r[i].lock(4, x -> true);
            r[3].lock(4, x -> x == 20 || x == 21);
            Summary s = summary(r);
            notGreen(s, "lock-pileup");
            check(s.open.get(0).status() == Status.SMALLER, s.open.get(0));
        });
        test("a problem under load, and a quiet night since", () -> {
            TestRun[] r = days(5, 6);
            for (int i = 0; i < 4; i++) r[i].lock(4, x -> true);
            r[4].busy = f -> 0.01;
            r[4].completed = i -> 50;
            notGreen(summary(r), "lock-pileup");
        });
        test("runs that keep stopping abruptly", () -> {
            TestRun[] r = new TestRun[8];
            for (int i = 0; i < 8; i++) { r[i] = run(i, 4 * i, 3); r[i].truncated = i < 7; }
            notGreen(summary(r), "abrupt-ends");
        });
        test("the latest run hangs, and the page says where", () -> {
            Summary s = summary(run(0, 0, 8), run(1, 24, 8).hung(5));
            notGreen(s, "hung");
            check(s.state == State.ACTION, s.state);
        });
        test("one exhausted pool behind eight callers", () -> {
            TestRun r = run(0, 0, 6).poolWait(8, x -> true);
            r.busy = f -> 0.05;
            Summary s = summary(r);
            notGreen(s, "request-wait");
            check(s.open.get(0).finding().subject().endsWith("PoolingDataSource.getConnection"), s.open.get(0).finding().subject());
            check(s.first.contains("same object"), s.first);
        });
        test("a cost step, and a short run after it", () -> {
            TestRun[] r = Arrays.copyOf(days(10, 8), 11);
            for (int i = 5; i < 10; i++) r[i].cpuShare = 1.0;
            for (int i = 0; i < 5; i++) r[i].cpuShare = 0.5;
            r[10] = run(10, 240, 0.6);
            Summary s = summary(r);
            notGreen(s, "cost-step");
            check("20260906-060000".equals(s.open.get(0).finding().sinceRun()), "since " + s.open.get(0).finding().sinceRun());
        });
        test("the latest run is too short to say anything", () -> check(summary(run(0, 0, 0.5)).state == State.UNKNOWN, "state"));
        test("the latest run has no thread dumps", () -> {
            TestRun r = run(0, 0, 6);
            r.threads = false;
            check(summary(r).state == State.BLIND, "state");
        });

        System.out.println("Must be green");
        test("healthy runs", () -> {
            Summary s = summary(days(10, 8));
            check(s.state == State.HEALTHY && s.problems.isEmpty(), s.lead + " " + s.problems);
        });
        test("healthy short runs give no false warnings", () -> {
            Main.Analysis a = analyse(days(30, 3));
            List<String> f = a.runs().stream().flatMap(r -> r.findings().stream()).filter(x -> !x.kind.event()).map(x -> x.title).toList();
            check(f.isEmpty(), f);
        });
        test("a problem that three comparable runs no longer show", () -> {
            TestRun[] r = days(5, 6);
            for (int i = 0; i < 2; i++) r[i].lock(4, x -> true);
            Summary s = summary(r);
            check(s.state == State.HEALTHY && s.problems.get(0).status() == Status.GONE, s.lead + " " + s.problems);
        });
        test("after one clean run it is watched, not open", () -> {
            TestRun[] r = days(3, 6);
            r[0].lock(4, x -> true);
            r[1].lock(4, x -> true);
            Summary s = summary(r);
            check(s.problems.get(0).status() == Status.WATCH, s.problems);
        });
        test("runs in which it is small are not clean runs", () -> {
            TestRun[] r = days(6, 6);
            for (int i = 0; i < 2; i++) r[i].lock(4, x -> true);
            for (int i = 2; i < 5; i++) r[i].lock(4, x -> x == 20 || x == 21);
            Summary s = summary(r);
            check(s.problems.get(0).status() == Status.WATCH && s.problems.get(0).clean() == 1, s.problems + " clean " + s.problems.get(0).clean());
        });
        test("a heap that was only waiting for its next GC", () -> {
            TestRun[] r = days(5, 6);
            for (int i = 0; i < 4; i++) r[i].lastHeapUsed = (long) (0.95 * 6144) * TestRun.MB;
            Main.Analysis a = analyse(r);
            check(a.runs().stream().noneMatch(x -> x.end().cause() == Cause.HEAP_FULL), a.summary().ends());
            check(a.summary().state == State.HEALTHY, a.summary().lead);
        });

        test("traffic that fades over the run is no trend of anything", () -> {
            TestRun r = run(0, 0, 10);
            r.cpuShare = 0.3;
            r.busy = f -> 0.5 * (1 - 0.9 * f);
            r.completed = i -> (int) (8000 * (1 - 0.9 * i / 200.0));
            Summary s = summary(r);
            check(s.problems.isEmpty(), kinds(s));
        });
        test("a rise within what G1 leaves uncollected is no leak", () -> check(summary(run(0, 0, 10).leak(40)).problems.isEmpty(), "a leak is reported"));
        test("a pool that grows to its maximum is no thread leak", () -> {
            TestRun r = run(0, 0, 10);
            r.poolMax = 400;
            r.poolSize = i -> 46 + Math.min(300, i * 3 / 2);
            r.threadCount = i -> 30 + 46 + Math.min(300, i * 3 / 2);
            check(!kinds(summary(r)).contains("thread-leak"), "a thread leak is reported");
            TestRun leak = run(1, 0, 10);
            leak.threadCount = i -> 80 + i * 3 / 2;
            notGreen(summary(leak), "thread-leak");
        });
        test("a problem that comes and goes is settled only after it stayed away longer than before", () -> {
            for (int clean = 3; clean <= 4; clean++) {
                TestRun[] r = days(5 + clean, 6);
                r[0].lock(4, x -> true);
                r[4].lock(4, x -> true);
                Summary s = summary(r);
                check(s.problems.get(0).status() == (clean == 3 ? Status.COMES_BACK : Status.GONE), clean + " clean runs: " + s.problems);
                check(s.state == (clean == 3 ? State.ACTION : State.HEALTHY), clean + " clean runs: " + s.lead);
            }
        });

        System.out.println("Heaps recorded from a real JVM (JDK 21, G1, 1 GB, 5 h scaled)");
        test("constant live data is no leak and no full heap", () -> {
            for (String name : List.of("constant", "constant-busy", "one-cycle", "cache-fills")) {
                List<String> f = heap(name, Integer.MAX_VALUE);
                check(f.isEmpty(), name + ": " + f);
            }
        });
        test("nor when the files end in the middle of it", () -> {
            for (int n = 40; n <= 100; n += 4) { List<String> f = heap("constant", n); check(f.isEmpty(), n + " samples: " + f); }
        });
        test("a fast leak is found, with its real growth", () -> {
            Finding f = heapFindings("fast-leak", Integer.MAX_VALUE).stream().filter(x -> x.kind.id().equals("heap-leak")).findFirst().orElse(null);
            check(f != null && f.severity != Severity.INFO, f == null ? "not found" : f.title);
            check(f.rate() > 60 && f.rate() < 120, "growth " + f.rate() + " MB/h, really 100");   // readings are an upper bound and lag behind
        });
        test("a slow leak with one reading is not guessed at", () -> check(heap("slow-leak", Integer.MAX_VALUE).isEmpty(), heap("slow-leak", Integer.MAX_VALUE)));

        System.out.println("Order, cause and cost");
        test("a heap full within hours comes before a chronic lock", () -> {
            TestRun[] r = new TestRun[6];
            for (int i = 0; i < 6; i++) r[i] = run(i, 10 * i, 9).lock(4, x -> true);
            r[5].leak(500);
            notGreen(summary(r), "heap-leak");
        });
        test("what ended the runs is not put down to what was merely there", () -> {
            TestRun[] r = new TestRun[4];
            for (int i = 0; i < 4; i++) { r[i] = run(i, 12 * i, 10).lock(1, x -> x % 2 == 0); if (i < 3) r[i].leak(480); }
            Summary s = summary(r);
            for (Problem p : s.problems) check(p.ended().isEmpty() == p.finding().kind.id().equals("lock-pileup"), p + " ended " + p.ended());
        });
        test("the severity is today's, not the worst ever", () -> {
            Summary s = summary(run(0, 0, 9).leak(400), run(1, 10, 9).leak(100));
            check(s.state == State.ATTENTION && s.open.get(0).severity() == Severity.WARNING, s.state + " " + s.open);
        });
        test("GC work under a full heap folds under the leak", () -> {
            TestRun r = run(0, 0, 10).leak(500);
            r.gcHeavy = i -> i > 170;
            Summary s = summary(r);
            check(s.open.size() == 1 && s.open.get(0).effects().size() >= 2, kinds(s) + " / " + s.open.get(0).effects());
        });
        test("a saturated CPU is not put down to a loop that used one core of eight", () -> {
            TestRun r = run(0, 0, 10).loop();
            r.busy = f -> f < 0.25 ? 0.5 : 0.1;
            r.cpuShare = 1.0;
            Summary s = summary(r);
            check(kinds(s).contains("cpu-saturated") && kinds(s).contains("cpu-loop"), kinds(s));
            check(s.open.stream().allMatch(p -> p.effects().isEmpty()), s.open);
        });
        test("the largest cost comes first among warnings", () -> {
            TestRun r = run(0, 0, 10).poolWait(6, x -> x > 30 && x < 160);
            r.fullGc = i -> i % 20 == 10;
            notGreen(summary(r), "request-wait");
        });
        test("the same rate in a shorter run is not milder", () -> {
            TestRun[] r = {run(0, 0, 20), run(1, 21, 20), run(2, 42, 20), run(3, 63, 5)};
            for (TestRun x : r) x.fullGc = i -> i % 7 == 3;
            Summary s = summary(r);
            check(!s.text().contains("milder") && !s.text().contains("worse"), s.text());
        });
        test("the latest run has not ended", () -> {
            TestRun[] r = days(2, 6);
            r[1].truncated = true;
            Main.Analysis a = analyse(r);
            check(a.runs().get(1).end().cause() == Cause.LATEST, a.runs().get(1).end());
        });

        System.out.println("Locks and run ends");
        test("a quick lock that is used often is no problem, whatever the samples see", () -> {
            TestRun r = run(0, 0, 10).lock(4, x -> true, 20);
            Main.Analysis a = analyse(r);
            check(a.summary().state == State.HEALTHY, a.summary().lead);
            check(a.runs().get(0).findings().stream().noneMatch(f -> f.kind.id().equals("lock-pileup")), "a note about it");
        });
        test("what samples alone see of a lock is a note, unless a long wait is proven", () -> {
            TestRun quick = run(0, 0, 10).lock(4, x -> true, 20), stuck = run(0, 0, 10).lock(4, x -> true, TestRun.STEP);
            quick.blockedTimes = false;
            stuck.blockedTimes = false;
            check(summary(quick).open.isEmpty(), kinds(summary(quick)));
            Summary s = summary(stuck);
            check(s.open.stream().anyMatch(p -> p.finding().kind.id().equals("lock-pileup") && p.severity() == Severity.WARNING), s.open);
        });
        test("a lock that blocks next to nothing is no problem, however little else there is to do", () -> {
            TestRun r = run(0, 0, 10).lock(1, x -> true, 60);   // 60 ms per interval, of 400 ms request time
            r.completed = i -> 20;
            check(summary(r).state == State.HEALTHY, "state");
        });
        test("a lock that really blocks is", () -> notGreen(summary(run(0, 0, 10).lock(4, x -> true)), "lock-pileup"));
        test("a hot lock whose holder is never caught holding it is still found", () -> {
            TestRun r = run(0, 0, 10);
            r.holderCaught = false;
            notGreen(summary(r.lock(4, x -> true)), "lock-pileup");
        });
        test("a restart for new code is an update, not trouble, whatever was open at the end", () -> {
            TestRun[] r = days(6, 8);
            for (int i = 0; i < 6; i++) { r[i].longPoll(2); r[i].lineShift = 10 * (i / 2); }
            Main.Analysis a = analyse(r);
            String ends = a.runs().stream().map(x -> x.end().cause().name()).collect(Collectors.joining(","));
            check(ends.equals("UNKNOWN,CODE_CHANGED,UNKNOWN,CODE_CHANGED,UNKNOWN,LATEST"), ends);
            check(a.runs().stream().allMatch(x -> x.end().signs().isEmpty()), a.runs().get(0).end().signs());
        });
        test("rarely seen methods at other lines of the same code are no new version", () -> {
            TestRun[] r = days(5, 8);
            for (int i = 0; i < 5; i++) {
                TestRun x = r[i];
                TestRun.T t = new TestRun.T(800, "Scan");
                // 60 methods with three call sites each, every one seen in a few samples of the run
                x.add(k -> t.xml(t.base, "RUNNABLE", TestRun.frames("dk.ice.scan.Step" + x.rng.nextInt(60) + ".run(Step.java:" + (10 + 10 * x.rng.nextInt(3)) + ")"), ""));
            }
            List<String> ends = analyse(r).runs().stream().map(a -> a.end().cause().name()).toList();
            check(!ends.contains("CODE_CHANGED"), ends);
        });
        test("idle threads do not hide a lock that holds up the requests", () -> {
            // requests spend 100 s of every 180 s interval on a thread; 12 s of that blocked. 30 selectors are RUNNABLE all the time.
            TestRun r = run(0, 0, 10).lock(1, x -> true, 12_000);
            for (int k = 0; k < 30; k++) {
                TestRun.T t = new TestRun.T(900 + k, "Jetty.thread-" + (900 + k));
                r.add(i -> t.xml(t.base, "RUNNABLE", List.of(TestRun.JB + "sun.nio.ch.EPoll.wait(Native Method)", TestRun.JB + "java.lang.Thread.run(Thread.java:1583)"), ""));
            }
            Summary s = summary(r);
            notGreen(s, "lock-pileup");
            check(Math.abs(s.open.get(0).finding().share() - 0.12) < 0.02, s.open.get(0).finding().title);
        });
        test("a new version and a shutdown marker say how a run ended", () -> {
            TestRun[] r = {run(0, 0, 5), run(1, 24, 5), run(2, 48, 5), run(3, 72, 5)};
            for (int i = 0; i < 4; i++) { r[i].version = "Shop® 5"; r[i].build = i == 0 ? "20261201234212" : "20261202081500"; }
            r[1].shutdown = true;
            r[3].shutdown = true;
            List<String> ends = analyse(r).runs().stream().map(x -> x.end().label()).toList();
            check(ends.equals(List.of("new version: Shop® 5 (20261202081500)", "stopped normally", "stopped abruptly", "latest run")), ends);
        });
        test("the owner's notes say how a run ended, before anything else", () -> {
            Path dir = Files.createTempDirectory("trend-test");
            Settings before = Settings.get();
            try {
                run(0, 0, 8).leak(650).write(dir);          // ends with a full heap at 14:00
                run(1, 9, 8).write(dir);                    // ends 23:00
                run(2, 24, 8).write(dir);                   // ends 2 Sep 14:00
                run(3, 48, 8).write(dir);
                Files.writeString(dir.resolve("trend-notes.txt"), "# restarts\n2026-09-01 14:20 Update to 5.3\n2026-09-02\tPatch day\nnonsense\n");
                Settings.set(new Settings(List.of(dir), before.out(), false, false, before.appPrefix(), before.ignorePrefixes(), before.warmupMs(), before.zone(), before.threads(), false));
                Main.Analysis a = analyse(dir);
                List<String> ends = a.runs().stream().map(x -> x.end().label()).toList();
                check(ends.get(0).equals("Update to 5.3") && ends.get(2).equals("Patch day") && ends.get(1).equals("Patch day"), ends);
                check(a.runs().get(3).findings().stream().anyMatch(f -> f.detail().contains("line 4")), "the bad line is not reported");
            } finally {
                Settings.set(before);
                delete(dir);
            }
        });
        test("quiet hours with open long polls are not a hang", () -> {
            TestRun r = run(0, 0, 10).longPoll(3);
            r.completed = i -> i > 150 ? 0 : 5000;
            r.busy = f -> f > 0.74 ? 0 : 0.3;
            Summary s = summary(r);
            check(!kinds(s).contains("hung"), kinds(s));
        });

        test("nor are a few that were opened in them", () -> {
            TestRun r = run(0, 0, 10);
            r.busy = f -> f > 0.74 ? 0 : 0.05;
            r.completed = i -> i > 150 ? 0 : 5000;
            r.arriving = i -> i == 151 ? 6 : 0;
            check(!kinds(summary(r)).contains("hung"), kinds(summary(r)));
            TestRun two = run(1, 0, 10);
            two.busy = f -> f > 0.74 ? 0 : 0.3;
            two.completed = r.completed;
            two.arriving = i -> i == 151 ? 2 : i == 152 ? 1 : 0;
            check(!kinds(summary(two)).contains("hung"), kinds(summary(two)));
        });
        test("a hang that lasts most of the run is one", () -> {
            TestRun r = run(1, 0, 8).hung(100);
            r.arriving = i -> 0;
            r.cpuShare = 0.05;
            r.busy = f -> f >= 60.0 / 159 ? 1 : 0.3;
            r.poolBusy = i -> i >= 60 ? 46 : -1;
            notGreen(summary(r), "hung");
        });

        System.out.println("What is counted, not guessed");
        test("a long GC pause is found, and many short ones are not", () -> {
            TestRun one = run(0, 0, 8), many = run(1, 0, 8);
            one.youngPause = i -> i == 80 ? 30_000 : 0;
            many.youngPause = i -> i == 80 ? 5_500 : 0;   // 20 collections: 0.3 s each, as far as is known
            notGreen(summary(one), "gc-spike");
            check(summary(many).problems.isEmpty(), "short pauses are reported");
        });
        test("a request that waits for the network gets no share of the CPU others used", () -> {
            TestRun r = run(0, 0, 10).requests("/api/remote", "dk.ice.remote.Client.call(Client.java:10)", 0.9, true);
            r.busy = f -> 0.5;
            Main.Analysis a = analyse(r);
            List<Object> row = row(a, "Endpoints occupying threads", "GET /api/remote");
            check(((Number) row.get(8)).longValue() < 60_000, "CPU (est.) " + row);
            check(((Number) row.get(5)).longValue() > 150, "in I/O: " + row);
        });
        test("the time on a thread adds up to what the web server counted", () -> {
            Main.Analysis a = analyse(run(0, 0, 10));
            long sum = rows(a, "Endpoints occupying threads").stream().mapToLong(x -> ((Number) x.get(3)).longValue()).sum(), counted = 5000L * 20 * 199;
            check(Math.abs(sum - counted) < 0.02 * counted, sum + " instead of " + counted);
        });
        test("the trend writer is no task of the application", () -> {
            Main.Analysis a = analyse(run(0, 0, 6).writer());
            check(a.runs().get(0).tables().stream().noneMatch(t -> Json.write(t.toJson()).contains("trendSnapshot")), "the writer is in a table");
        });
        test("a request costs the same when there are fewer of them", () -> {
            TestRun[] r = days(8, 10);
            for (int i = 0; i < 8; i++) {
                r[i].loop();
                boolean low = i >= 5;
                r[i].cpuShare = 0.2;
                r[i].busy = f -> low ? 0.1 : 0.3;
                r[i].completed = k -> low ? 1700 : 5000;
            }
            check(!kinds(summary(r)).contains("cost-step"), "a cost step is reported");
        });
        test("a method that takes longer per request from run to run is found, more traffic is not", () -> {
            TestRun[] slower = days(8, 10), busier = days(8, 10);
            for (int i = 0; i < 8; i++) {
                slower[i].requests("/api/export", "dk.ice.report.Export.build(Export.java:10)", 0.1 + 0.11 * i, false);
                slower[i].requestMs = (int) (216 * (6.1 + 0.11 * i) / 6);
                double k = 0.3 + 0.1 * i;
                busier[i].busy = f -> 0.4 * k;
                busier[i].completed = x -> (int) (5000 * k);
            }
            notGreen(summary(slower), "method-growth-runs");
            Finding grown = summary(slower).open.get(0).finding();
            check(grown.subject().contains("Export.build") && grown.title.matches(".* takes [3-9]\\.\\d ms → 2\\d\\.\\d ms per request"), grown.title);
            check(summary(busier).problems.isEmpty(), kinds(summary(busier)));
            TestRun[] all = days(8, 10);   // everything gets slower, no method more than the others
            for (int i = 0; i < 8; i++) all[i].requestMs = 100 + 40 * i;
            check(kinds(summary(all)).equals("cost-step"), kinds(summary(all)));
            TestRun[] few = days(8, 3);   // seen once or twice in the first runs, four times in the last
            for (int i = 0; i < 8; i++) {
                int n = 1 + i / 2;
                few[i].busy = f -> 0.06;
                few[i].completed = x -> 100;
                few[i].requestMs = 2000;
                few[i].requests("/api/rare", "dk.ice.rare.Rare.build(Rare.java:10)", x -> x % 13 == 5 && x / 13 < n, false);
            }
            check(!kinds(summary(few)).contains("method-growth-runs"), summary(few).lead);
        });
        test("the server's own highest number of requests counts, not only what samples saw", () -> {
            TestRun r = run(0, 0, 6);
            r.serverPeak = 75;
            Main.Analysis a = analyse(r);
            check(a.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.RequestCheck.PEAK) == 75, a.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.RequestCheck.PEAK));
            check(a.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.ThreadCheck.PEAK) == 75, a.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.ThreadCheck.PEAK));
        });
        test("what the writer logs since December: full-GC sizes, direct buffers, the machine's CPU", () -> {
            TestRun r = run(0, 0, 10);
            r.fullGc = i -> i % 40 == 20;
            r.fullFreedMb = 4000;
            Finding f = analyse(r).runs().get(0).findings().stream().filter(x -> x.kind.id().equals("full-gc")).findFirst().orElseThrow();
            check(f.detail().contains("They freed a lot"), f.detail());
            TestRun direct = run(1, 0, 10);
            direct.directMb = i -> 10 + i / 2;
            notGreen(summary(direct), "direct-growth");
            TestRun others = run(2, 0, 10);
            others.machine = i -> i >= 100 && i < 110 ? 0.97 : 0.2;
            others.busy = x -> 0.05;   // this JVM uses about a tenth of the machine
            notGreen(summary(others), "cpu-others");
            TestRun own = run(4, 0, 10);   // the machine is full, but mostly with this JVM
            own.machine = others.machine;
            check(!kinds(summary(own)).contains("cpu-others"), kinds(summary(own)));
            check(summary(run(3, 0, 10)).problems.isEmpty(), "found without the data");
            TestRun pool = run(5, 0, 6);   // 40 busy of 46, but 4 of them are acceptors and selectors: 40 of 42
            pool.leased = 4;
            pool.poolBusy = i -> i >= 50 && i < 54 ? 40 : -1;
            notGreen(summary(pool), "pool-saturated");
            pool.poolBusy = i -> i >= 50 && i < 54 ? 36 : -1;   // 36 of 42; threads minus idle ones would say 40
            check(!kinds(summary(pool)).contains("pool-saturated"), kinds(summary(pool)));
            TestRun all = run(6, 0, 6);
            all.allocTotalFactor = 2;   // half of it by threads that ended between two samples
            Main.Analysis a = analyse(all), b = analyse(run(6, 0, 6));
            double ratio = a.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.AllocationCheck.RATE) / b.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.AllocationCheck.RATE);
            check(Math.abs(ratio - 2) < 0.05, "allocation " + ratio + " times as much");
        });
        test("a pool that runs out: too small, or held too long", () -> {
            for (long perInterval : new long[]{100_000, 100}) {
                TestRun r = run(0, 0, 6);
                r.objectPool = i -> new long[]{i >= 60 && i < 70 ? 16 : 4, 16, i >= 60 && i < 70 ? 3 : 0, perInterval * i};
                Summary s = summary(r);
                notGreen(s, "object-pool");
                check(s.first.contains(perInterval > 1000 ? "too small" : "held"), perInterval + ": " + s.first);
            }
        });
        test("thread dumps in only some snapshots are enough", () -> {
            TestRun r = run(0, 0, 20);
            r.dumpEvery = 12;   // 8 % of the snapshots
            check(summary(r).state == State.HEALTHY, summary(r).lead);
            TestRun locked = run(1, 0, 20).lock(4, x -> true);
            locked.dumpEvery = 12;
            notGreen(summary(locked), "lock-pileup");
            TestRun held = run(2, 0, 20).lock(1, x -> x >= 100 && x < 124);   // too short to cost much, but one holder kept it for over an hour
            held.dumpEvery = 4;
            held.completed = i -> 100_000;
            notGreen(summary(held), "lock-pileup");
        });
        test("a clock that is set back loses no snapshots, one set forward is no stall", () -> {
            TestRun back = run(0, 0, 8), forward = run(1, 0, 8);
            back.clock = i -> i >= 80 ? -TestRun.HOUR : 0;
            forward.clock = i -> i >= 80 ? TestRun.HOUR / 2 : 0;
            Main.Analysis a = analyse(back), b = analyse(forward);
            check(a.runs().get(0).info.samples() == 160 && Math.abs(a.runs().get(0).info.sampledHours() - 7.95) < 0.01, a.runs().get(0).info.sampledHours());
            check(a.summary().problems.isEmpty() && b.summary().problems.isEmpty(), kinds(a.summary()) + " / " + kinds(b.summary()));
            for (Main.Analysis x : List.of(a, b)) {
                double rate = x.runs().get(0).metric(com.icesolutions.tools.trendanalyser.checks.RequestStatsCheck.RATE);
                check(Math.abs(rate - 100_000) < 10, "requests per hour " + rate);
                check(x.runs().get(0).findings().stream().noneMatch(f -> f.kind.id().equals("sample-gap")), "a stall is reported");
            }
        });
        test("a run that started long before another ended is not its restart", () -> {
            Main.Analysis a = analyse(run(0, 0, 10), run(1, 1.5, 10), run(2, 10.1, 5));
            List<Cause> c = a.runs().stream().map(r -> r.end().cause()).toList();
            check(c.equals(List.of(Cause.UNKNOWN, Cause.NO_NEXT, Cause.LATEST)), c);
            check(a.runs().get(1).findings().stream().anyMatch(f -> f.kind.id().equals("parallel")), "not said");
            check(a.summary().basis.contains("Several JVMs"), a.summary().basis);
            Main.Analysis b = analyse(run(0, 0, 10), run(1, 9.95, 5));   // started while the old one shut down
            check(b.runs().get(0).end().cause() == Cause.UNKNOWN && b.runs().get(1).findings().stream().noneMatch(f -> f.kind.id().equals("parallel")), b.runs().get(0).end());
        });
        test("what is unknown in every run is empty over all runs, not zero", () -> {
            Path dir = Files.createTempDirectory("trend-test");
            try {
                for (TestRun x : days(2, 4)) x.write(dir);
                strip(dir, "server");
                Main.Analysis a = analyse(dir);
                String page = Json.write(ReportModel.index(new ReportModel.Input(1, 1, List.of()), a.runs(), a.allRuns(), a.summary()));
                int at = page.indexOf("\"title\":\"Endpoints occupying threads\"");
                String table = page.substring(at, page.indexOf("\"rows\":[[", at) + 120);
                check(table.matches("(?s).*\"rows\":\\[\\[\"GET [^\"]*\",\\d+,(\\d+,)?null,.*"), table.substring(table.indexOf("\"rows\"")));
            } finally {
                delete(dir);
            }
        });

        System.out.println("Plumbing");
        test("a small percentage is not written as nothing", () -> {
            List<String> t = List.of(Fmt.pct1(0), Fmt.pct1(0.004), Fmt.pct1(0.42), Fmt.pct1(4.21), Fmt.pct1(42.1));
            check(t.equals(List.of("0 %", "0.0040 %", "0.42 %", "4.2 %", "42 %")), t);
        });
        test("no user names or query strings in the report", () -> {
            TestRun r = run(0, 0, 6).lock(4, x -> true).deadlock(3);
            Main.Analysis a = analyse(r);
            String page = Json.write(ReportModel.index(new ReportModel.Input(1, 1, List.of()), a.runs(), a.allRuns(), a.summary())) + a.runs().get(0).pageJson();
            for (String name : List.of("bob", "alice", "eve@", "mallory", "secret")) check(!page.contains(name), name + " is in the report");
            check(page.contains("user-"), "no pseudonym found");
        });
        test("request ids are read from the names the application writes", () -> {
            for (String end : List.of("(4:1794564949579)", "(4:1794564949579)#tab-orders")) {
                String a = Names.mask("Jetty.thread-137: GET /x  bob@site" + end), b = Names.mask("Jetty.thread-9: GET /y  bob@site" + end.replace("4:", "5:"));
                Names.RequestName n = Names.requestName(Names.request(a));
                check("4:1794564949579".equals(n.id()) && n.start() == 1794564949579L, a + " gives " + n);
                check(a.replaceAll(".*user-", "").substring(0, 4).equals(b.replaceAll(".*user-", "").substring(0, 4)), "one user, two tags: " + a + " / " + b);
            }
        });
        test("a run in the page has its end time and how it ended", () -> {
            Main.Analysis a = analyse(days(2, 6));
            String page = Json.write(ReportModel.index(new ReportModel.Input(1, 1, List.of()), a.runs(), a.allRuns(), a.summary()));
            check(page.contains("\"end\":" + a.runs().get(0).info.end()) && page.contains("\"ended\":{"), "end or ended is missing");
        });
        test("a check reports the same without a block it does not declare", () -> {
            for (String block : List.of("threads", "memory", "server", "system")) {
                TestRun[] r = rich();
                Set<String> before = declaredWithout(analyse(r), block);
                Path dir = Files.createTempDirectory("trend-test");
                try {
                    for (TestRun x : rich()) x.write(dir);
                    strip(dir, block);
                    Set<String> after = declaredWithout(analyse(dir), block);
                    check(before.equals(after), "without <" + block + ">: " + before + " became " + after);
                } finally {
                    delete(dir);
                }
            }
        });
        test("unknown types are an error in the JSON writer", () -> {
            boolean thrown = false;
            try { Json.write(new int[]{1}); } catch (IllegalArgumentException e) { thrown = true; }
            check(thrown, "int[] was written");
        });

        System.out.println();
        System.out.println(failures.isEmpty() ? "All " + count + " tests passed." : failures.size() + " of " + count + " tests failed: " + String.join("; ", failures));
        if (!failures.isEmpty()) System.exit(1);
    }

    /** Heap findings (not notes) for a recorded file, cut after some snapshots. */
    private static List<String> heap(String name, int snapshots) throws Exception {
        return heapFindings(name, snapshots).stream().filter(f -> f.severity != Severity.INFO).map(f -> f.title).toList();
    }

    private static List<Finding> heapFindings(String name, int snapshots) throws Exception {
        Path dir = Files.createTempDirectory("trend-test");
        try {
            String s = Files.readString(Path.of(SummaryTest.class.getResource("heap/" + name + ".trend").toURI()));
            int at = 0;
            for (int k = 0; k < snapshots && at >= 0; k++) at = s.indexOf("</info>", at + 1);
            Files.writeString(dir.resolve("trend20260901-060000.trend"), at < 0 ? s : s.substring(0, at + 7));
            return analyse(dir).runs().get(0).findings().stream().filter(f -> f.kind.id().startsWith("heap-")).toList();
        } finally {
            delete(dir);
        }
    }

    private static List<List<Object>> rows(Main.Analysis a, String table) { return a.runs().get(0).tables().stream().filter(t -> t.title.equals(table)).findFirst().orElseThrow().rows(); }

    private static List<Object> row(Main.Analysis a, String table, String key) { return rows(a, table).stream().filter(r -> r.get(0).equals(key)).findFirst().orElseThrow(); }

    /** A run in which many checks find something. */
    private static TestRun[] rich() {
        TestRun r = run(0, 0, 10).leak(480).lock(4, x -> true).poolWait(5, x -> x > 50).loop().hung(4).deadlock(4);
        r.fullGc = i -> i % 9 == 4;
        r.poolBusy = i -> i > 100 && i < 120 ? 45 : -1;
        return new TestRun[]{r};
    }

    /** What checks that do not declare the block find, as a problem or as a note; a block may make a problem more certain, and so more severe. */
    private static Set<String> declaredWithout(Main.Analysis a, String block) {
        Set<String> out = new TreeSet<>();
        for (Finding f : a.runs().get(0).findings()) if (!f.kind.event() && !f.needs().contains(block)) out.add(f.kind.id() + (f.severity == Severity.INFO ? "/note" : "/problem"));
        return out;
    }

    private static void strip(Path dir, String block) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) {
                // only the top-level block: <threads> also occurs inside <server>
                String s = Files.readString(p);
                Files.writeString(p, s.replaceAll("(?s)\n<" + block + "[ >].*?</" + block + ">\n", "\n"));
            }
        }
    }
}
