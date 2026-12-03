# LeanConnectionTrendAnalyser

Standalone Java tool (Java 17+, no dependencies). It reads a folder of table trend files, such as `2025.trend` and `2026.trend`, and writes one self-contained HTML report on how every site's tables develop. It prints a short summary on the console too.

## Build and run

You need a JDK 17 or later. Build the jar in one of two ways:

- With Maven: `mvn package` runs the tests and builds `target/lean-connection-trend-analyser.jar`.
- Without Maven: `build.bat` (Windows) or `build.sh` builds `lean-connection-trend-analyser.jar` in this folder.

Then run it:

```
java -jar lean-connection-trend-analyser.jar C:\path\to\trendfolder --open
```

The report is written to `<folder>\lean-connection-trend-report.html` unless you pass `-o`. The tests run with `mvn test`, or without Maven with `test.bat` / `test.sh`. `example-report.html` is a report of made-up data (`SampleData` in the tests), so you can see what a year of daily snapshots looks like.

| Option | Meaning |
|---|---|
| `-o, --out <file>` | report file |
| `--open` | open the report in the browser |
| `-r, --recursive` | also read `.trend` files in sub folders |
| `--window <days>` | days the growth rates are fitted over (default 90) |

You can also pass files instead of a folder, or several folders.

## How the files are read

- Every `<sites date="…">` block is one snapshot: per site (`<site id>`), every table (`<list objects size name>`), and for some tables a load time (`<time … average …>`).
- The files are appended to, so they aren't one XML document. The reader scans the tags itself and copes with several root elements and stray closing tags. A file that ends inside a snapshot is fine too: the site that was being written is left out, and the snapshot is marked partial.
- In a folder, only `.trend` files whose first element is `<sites>` are read. TrendAnalyser's JVM trend files can lie in the same folder and are skipped.
- A snapshot that appears in two files (a copied file) is counted once.
- The date has no time zone, so it is shown exactly as logged.
- **Load time** in `<time>` is in microseconds (confirmed): the `average` divided by 1000 gives milliseconds. When a table was loaded several times (`count` > 1), the average is used.
- **Partial snapshots.** A snapshot with fewer than 80 % of the sites of the snapshots around it (within 14 days, on both sides) is partial, for example 3 of 50 sites. Its sites still count for their own charts. It is left out of every total and of every stacked chart across sites, which would otherwise dip. When sites are removed for good, the snapshots after that are not partial, because the snapshots after them have as few sites.

## What it works out

Each series is one table of one site, a whole site (all its tables), or all sites together:

- **Growth per month.** A Theil–Sen slope (the median of the slopes between all pairs of snapshots) over the last `--window` days, or from the last sudden change if that came later. One odd snapshot hardly moves it. A trend needs 4 snapshots over 14 days. Until there are that many, the report shows the change between snapshots. From the growth it also derives the growth as a share of the current size, and the size in 12 months at that rate.
- **Sudden changes.** A table that grows or shrinks by 25 % or more from one snapshot to the next, by at least 1 MB or 100 objects. In a series with 10 or more snapshots the jump must also be 6× its usual change. Changes to one site's tables in the same interval are grouped. ▲ marks half or more of a table with 1,000+ objects or 10+ MB gone at once.
- **Growth speeding up.** Growth in the last 30 days against the months before it, from the last sudden change and at most 150 days back. It is reported when the recent rate is at least 1 MB/month and at least double the earlier rate.
- **Load time rising.** A Theil–Sen slope of the load time over the same snapshots as the growth (at least 5 measurements over 14 days). It is reported from +10 %/month, +20 ms/month and 100 ms. It is set against the size growth, so "each MB takes longer to load" is shown when load time grows 10 points a month faster than size.
- **Objects getting bigger.** Average bytes per object at the start of the window and now. It is reported from +50 %, at 50+ objects and 1+ MB. This is how history kept inside each object shows up.
- **Sites and tables that came or went.** Sites first seen after the first snapshot, sites missing from the latest one, and tables added to or gone from a site.

## The page

- **Tiles.** Total size, objects, sites and tables, the size in 12 months, the sum of all load times ("loading every table"), and the fastest growing site.
- **Highlights.** The findings above, grouped. ▲ marks the ones worth a closer look. Click a line to open its chart.
- **Growth over time.** All sites, full snapshots only: the 8 largest sites and the rest together. It shows size, objects or load time, as a stacked chart, as lines, or as "Growth %" (each line as the change since the start of the period).
- **Sites** and **Tables in all sites.** Sortable and filterable, with change, growth per month, %/month, size in 12 months, average object, load and load trend, and a sparkline. Click a row to open it.
- **Sudden changes.** Every jump, latest first.
- **Snapshots.** Every snapshot, with the partial ones explained and the notes from reading the files.
- **Details** open in a dialog. A site has its tables stacked, plus a table of them. A table has its size, objects and load time, with the fitted trend dashed. "In all sites" compares one table across the sites. "Back" returns to the previous view and Esc closes the dialog.
- **Period** (top right) narrows all charts to the last year, 90 days or 30 days. The page follows the light or dark setting, and the view you pick is remembered in the browser.
- Above 300 snapshots, the charts show one point per bucket of days (about 240 buckets). The analysis always uses every snapshot.

## Project layout

The sources and the tests hold the package folders directly, without Maven's `main/java`. The page files lie next to the classes that read them.

```
pom.xml
src/com/icesolutions/tools/leanconnectiontrendanalyser/
  Main, Settings              command line, finding the files
  TrendReader, Snapshot       the lenient reader and what it reads
  Dataset, Series             snapshots in order, partial ones, the series per site and table
  Analysis, SeriesStats       growth, sudden changes, load trend, findings
  Stats                       Theil–Sen and median
  Report, Axis, Json, Fmt     the page data and HTML
  ConsoleReport               the summary on the console
  report/                     page.html, page.css, report.js
test/com/icesolutions/tools/leanconnectiontrendanalyser/
  LeanConnectionTrendAnalyserTest   reader, partial snapshots, trends, end to end on SampleData
  SampleData                  writes made-up trend files: java ... SampleData <folder> [days]
```
