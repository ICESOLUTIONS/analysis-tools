# LeanConnectionTrendAnalyser

A Java tool that reads a folder of table trend files and writes one self-contained HTML report of how every site's tables develop, plus a summary on the console. There is one file per year (`2025.trend`, `2026.trend`), and a snapshot is appended to it every day. A snapshot (`<sites date>`) holds every site (`<site id>`). Each site holds every table (`<list objects size name>`), and some tables have a load time (`<time>`). The owner is most interested in trends: which sites and tables grow, how fast, and what changes suddenly.

`README.md` is the user documentation. It covers the options, how the files are read, what each check finds and from which threshold, the page, and the project layout. Read it before changing behaviour, and keep it up to date with every change.

This is a separate tool from `../TrendAnalyser`, which reads the application's JVM trend files. Both kinds of file use the `.trend` extension. This tool only reads files whose first element is `<sites>`, so both kinds can lie in one folder.

## Build and test

No dependencies, in the tool or in the tests. Everything compiles with `--release 17`: no language features or APIs newer than Java 17. There are two ways to build, and both must keep working:

- **Maven.** `pom.xml` builds `target/lean-connection-trend-analyser.jar`, and `mvn test` runs the tests. Keep the plugin versions pinned.
- **Plain JDK.** `build.bat` / `build.sh` build `lean-connection-trend-analyser.jar` in this folder. `test.bat` / `test.sh` compile and run the tests.

More about how it is built and run:

- **The layout is not Maven's default.** `src/` and `test/` hold the package `com.icesolutions.tools.leanconnectiontrendanalyser` directly, without `main/java`. The page files (`report/page.html`, `page.css`, `report.js`) lie next to the classes in `src/`. The pom copies everything in `src/` that isn't `.java` into the jar, and the scripts do the same.
- **The tests.** The test is `test/.../LeanConnectionTrendAnalyserTest.java`, and it prints "N checks passed, M failed". The scripts call its `main`. Maven's Surefire calls `testAll` and runs it as a plain class without a test framework (a POJO test), which fails the build when a check fails.
- `java -jar lean-connection-trend-analyser.jar <folder> --open` writes `lean-connection-trend-report.html` into the folder and opens it.
- `example-report.html` is made from `SampleData`. Make it again after a change to the page or the analysis:

```
javac --release 17 -encoding UTF-8 -d <tmp>/classes $(find src test -name '*.java')
cp -r src/. <tmp>/classes/ && find <tmp>/classes -name '*.java' -delete
java -cp <tmp>/classes com.icesolutions.tools.leanconnectiontrendanalyser.SampleData <tmp>/sample
java -jar lean-connection-trend-analyser.jar <tmp>/sample -o example-report.html
```

## How it works

- **The reader is lenient.** `TrendReader` scans the tags itself instead of using an XML parser. The files are appended to, so they hold several root elements and a stray `</sites>`, and they can end inside a snapshot. The site that was being written at the end is left out, and that snapshot is marked partial.
- **`Dataset` puts the snapshots in order.** It counts a snapshot that is in two files (a copy) once and marks the partial snapshots. Then it builds the series per table, per site and for all sites. Totals are made only from full snapshots.
- **`Analysis` decides everything.** It works out the numbers per series (`SeriesStats`) and the findings. `Report` puts them into the page as JSON (`page.html`, `page.css`, `report.js`), and `ConsoleReport` prints them. The page script and the console only show what the analysis decided.
- All snapshots are kept in memory. That is fine at this size: a year of daily snapshots is a few hundred thousand values. Above 300 snapshots, the charts show one point per bucket of days. The analysis always uses every snapshot.

## Rules for every conclusion

Every new check and every change keeps these rules.

- **An honest "not known" beats a guess.** Delete a finding that cannot be backed, rather than keep a guess.
- **Unknown is not zero.** A missing site, table or load time leaves a gap, not a 0. A partial snapshot keeps its sites' own points, but is left out of totals and of stacked charts across sites. A site or table that goes away for good is a change in structure, not a gap.
- **Only facts name a cause.** A drop is a "sudden change", not a clean-up, unless the owner says so. A suggested reason says it is a possibility.
- **Trends are robust and start after the last sudden change.** Growth is a Theil–Sen slope over the window, and it needs 4 snapshots over 14 days. Until then the report shows the change between snapshots. A sudden change and a slow drift are different findings.
- **Compare like with like.** Bytes per object tells growth in size apart from more objects. Milliseconds per MB tells slower loading apart from more data.
- **Chance is not a finding.** Require enough snapshots, and a change larger than the noise of its own series.
- **Time.** The dates have no time zone, so they are shown exactly as logged.

## What the data means

- `<time>` values are in **microseconds**. The owner confirmed this. The `average` divided by 1000 gives milliseconds. When `count` is above 1, the average is used.
- `objects` and `size` are levels: the state at the moment of the snapshot. `size` is taken to be in bytes.
- `sites="N"` on `<sites>` is the number of sites the snapshot should hold. A snapshot that the file ends inside has fewer.
- Still not known: ask the owner rather than guess.
  - Is `<time>` counted since the process started, or since the snapshot before?
  - What are `short` and `long`?
  - Is `size` the size in memory or on disk?
  - When in the day is a snapshot written?

## Tests

- **Plain Java, no framework.** Checks are written as `check(condition, message)`, and every change gets a check. `SampleData` writes made-up trend files, one per year and appended daily, with the patterns the report must find. The end-to-end test runs the tool on them and reads the console.
- **Normal data must stay quiet.** A new finding gets a check that it is found, and one that data where nothing is wrong doesn't produce it.
- **The page.** After a change to the page or its data, load the report in a browser in light and dark mode and at phone width, and check that it shows no console errors. Playwright works in WSL.
- **Real files.** The owner keeps real trend files outside this repository. When they are available, run the tool on them and check a few numbers by hand.

## Writing

The README, the finding texts and the page use short, plain sentences. Every number says what it covers and in which unit, and small values keep their digits.

## Privacy, and local files that stay out of git

- **Site ids are customer names.** Real trend files never go into this repository, the tests, the README or this file. Neither do reports made from them, or anything copied out of them. Never publish such a report, not as an artifact either. Delete report pages from scratchpads after checking them. The tests and the example report use `SampleData`'s made-up sites.
- **Git-ignored:** `lean-connection-trend-analyser.jar`, the build folders (`build/`, `build-test/`, `target/`), reports (`*.html` in this folder, apart from `example-report.html`) and trend files.
- The owner commits. Don't commit or push unless asked.
