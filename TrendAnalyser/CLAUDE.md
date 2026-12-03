# TrendAnalyser

A Java tool that reads a folder of `trend*.trend` files and writes one self-contained HTML report, plus the same summary on the console. The application's trend writer writes those files: a snapshot every few minutes of an embedded-Jetty Java application (JDK 21, G1), with memory, GC, threads with their stacks, the web server and the machine. The owner uses the report in a loop: find a problem, fix it, then check that the fix worked.

`README.md` is the user documentation: options, how the files are read, what each check finds and from which threshold, how the code is organised, and how to add a check. Read it before changing behaviour, and keep it up to date with every change.

## Build and test

No dependencies, not even for the tests. Everything compiles with `--release 17`: no language features or APIs newer than Java 17.

- **Layout.** The package is `com.icesolutions.tools.trendanalyser`. Its folders sit directly in `src` and `test`, with no `main/java`. Resources sit next to the classes that read them and are read from the class path: the page files in `src/.../report/`, the recorded heaps in `test/.../heap/`.
- **Maven.** `mvn package` builds `target/trend-analyser.jar` and runs the tests; `mvn test` runs only the tests. `SummaryTest` runs as a plain program (exec-maven-plugin, not Surefire), and a failure fails the build.
- **Without Maven.** `build.bat` / `build.sh` build `trend-analyser.jar` in this folder, and `test.bat` / `test.sh` run the tests, with nothing but a JDK. Keep the scripts and `pom.xml` in step.
- The tests print "All N tests passed." or "M of N tests failed: …".
- `java -jar trend-analyser.jar <folder> --open` writes `trend-report.html` into the folder and opens it.

## How it works

- **One streaming pass per run.** `RunReader` streams a run's snapshots into `RunAnalyzer`, which makes a `Sample` of each and hands it to every check (`onSample`, then `finish` at the end of the run). Cross-run checks compare the runs afterwards. Checks reduce what they need to series, counters and capped tallies while reading. Never keep snapshots: memory must stay flat however big the folder is.
- **A check never touches HTML or JavaScript.** It reports findings, series, metrics and tables to `RunOutput`; the page is laid out from that.
- **The summary is decided in Java** (`summary/Problems`, `summary/Summary`). The page script and the console only show it.
- **Old and new trend files load side by side.** Everything the writer added later is optional, and a block can be left out for a while. A check declares what it needs and only uses the samples that have it.

## Rules for every conclusion

The tool was reviewed for correctness against these rules. Every new check and every change keeps them.

- **An honest "not known" beats a guess.** Delete a finding that cannot be backed, rather than keep a guess.
- **Counters give the size, samples only split it.** A snapshot every few minutes shows *where* time goes, never how often something happened or how long it took. Little's law (in flight = rate × time) connects the two.
- **Unknown is not zero.** A missing block leaves a gap. Amounts count from the last snapshot that had the block.
- **Only facts name a cause.** How a run ended is "not known" unless the data says so (heap full, deadlock, shutdown marker, a new version) or a note in `trend-notes.txt` does. A suggested reason says it is a possibility. "Is an effect of" another finding needs a measured link.
- **Not found is not gone.** Only runs that could have shown a problem count: long enough, under similar load, with the blocks the check needs. A problem is settled when it has stayed away in at least three such runs, and longer than it was ever away before.
- **Compare like with like.** Compare per request, not totals. Within one run, growth cannot be told from the time of day, so growth is only reported across runs, per unit of work.
- **Chance is not a finding.** Require enough sightings, and a change larger than the noise of its own series.
- **Time.** Intervals are measured by the JVM's uptime, because the clock can be set. A jump forward that the uptime doesn't show is a clock change or a suspended machine, not a stall.

## What the data means

Checked against a real JVM and Jetty. Don't derive these again.

- `total` on Jetty's `<requests>` counts *started* requests; completed = total − active.
- `cpu-processload` on `<system>` is the whole machine's load (0–1), despite its name.
- With G1, the old generation's `<usage>` can be hours old between cycles, so it is an upper bound. The exact sizes around the last GC are `last-before` and `last-after` on the `<pool>` inside each `<gc>`.
- Jetty's utilisation is utilized ÷ (max − leased). Leased threads (acceptors, selectors) never serve requests.
- A thread that is RUNNABLE in a native frame (a socket read, `accept`) is waiting and gets no CPU credit.
- The trend writer's own thread (its package is `Settings.TREND_WRITER`) is never one of the application's tasks.
- `longest-wait` of an object pool is the longest since the pool was made, not since the snapshot before.

## Tests

- **Plain Java, no framework.** `TestRun` writes synthetic trend files, with a field for each thing that can go wrong. `SummaryTest` has two groups: "must not be green" (real problems) and "must be green" (normal patterns: quiet hours, load ramps, nightly batches, short runs, clock changes, a restart for an update). Every new rule gets a test in each group where it applies.
- **The recorded heaps.** `test/com/icesolutions/tools/trendanalyser/heap` holds heaps recorded from a test program on a real JDK 21 with G1. Rules about the heap change only against recorded heaps, never against synthetic ones alone.
- **Break each rule on purpose.** After adding or changing a rule, break it in a copy of the sources and check that a test fails. A rule no test catches gets a test.
- **The page.** After a change to the page or its data, load the report in a browser (Playwright works in WSL) in light and dark mode and at phone width, and check that it shows no console errors.
- **Real files.** The owner keeps real trend files outside this repository. When they are available, run the tool on them and check a few numbers by hand.

## The TODO files

`TODO-features.md` (F numbers) holds open ideas for the tool. `TODO-logging.md` (L numbers) holds what the trend writer should log so guesses become facts, best value first. Read both before working on the tool, and update them when an idea comes up, is done or is turned down. Each file starts with how it is kept.

- Idea level only: what, why, what exists today, what is undecided. No implementation notes.
- Numbers are never reused. A done feature is deleted and described in the README. A done logging entry moves to *Done* once a real trend file has it.
- A turned-down idea goes to the last section with the reason. Read that section before proposing something.
- Code examples in `TODO-logging.md` and `writer/` are compiled and run before they go in. `writer/` is example code for the application's trend writer, not part of the tool's build.

## Writing

The README, the TODO files and the finding texts use short, plain sentences. A finding's title says what is wrong. Its next step is one sentence that names the place to look. Every number says what it covers and in which unit, and small values keep their digits.

## Privacy, and local files that stay out of git

- **Real trend files hold user names and query strings** in thread names. They never go into this repository, the tests, the README, the TODO files or this file. Tests use `TestRun` or the recorded heaps.
- **The application's own names stay out too,** because this repository is on GitHub. Don't use class, method, endpoint, task, thread or product names from the real files or the real code. Use made-up names under the `dk.ice.` prefix instead, such as `dk.ice.order.PriceCache` or `GET /api/orders/search`. The only exceptions are the defaults the tool needs: the application package `dk.ice.`, and the trend writer's package in `Settings.TREND_WRITER`, which the examples in `writer/` also use.
- **Reports mask names by default** (`Names.mask`). `--keep-names` keeps them. A report of real files still names the application's classes and endpoints: never commit or publish it. Delete report pages from scratchpads after checking them.
- **Git-ignored:** `trend-analyser.jar`, `target/`, reports (`*.html` in this folder, `trend-report.html`), and trend files apart from the recorded heaps. `example-report.html` is made from synthetic files, but it is out of date, so it stays out of git too.
- The owner commits. Don't commit or push unless asked.
