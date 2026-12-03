# CLAUDE.md

Guidance for Claude Code when working in this repository.

## What this is

`codehealth` is a command-line static analyser, written in Java 17 with **no runtime dependencies**. It gives
each Java and JavaScript file a code health score from 10.0 (healthy) down to 1.0. With `-p` it also analyses
dependencies between internal packages: two-way dependencies, cycle groups, the cheapest cuts that break each
cycle, and Martin's package metrics. It writes text, JSON, CSV or a self-contained interactive HTML report.

`README.md` is the user documentation. `PROMPT.md` is a full specification that can rebuild the tool from
scratch, so keep both in step with behaviour changes (options, scoring, output formats, layout).

## Commands

```bash
./mvnw clean package                      # compile, run all tests, build target/codehealth.jar
./mvnw test -Dtest=PackageGraphTest       # one test class (add #method for a single test)
./build.sh                                # JDK-only build, no Maven and no tests
java -jar target/codehealth.jar samples                         # text report
java -jar target/codehealth.jar -p -f html --no-open samples/glacier   # HTML report, browser not opened
```

On Windows, use `mvnw.cmd`, `build.cmd` and `codehealth.cmd`. Always pass `--no-open` when generating HTML in
scripts, tests or this container. Otherwise the tool tries to launch a browser. It skips this when `CI` is set
or Linux has no display.

## Layout (non-standard Maven)

- `src/com/icesolutions/tools/codehealth/` holds the production code, plus `report.html`, the HTML template.
- `test/com/icesolutions/tools/codehealth/` holds the JUnit 5 tests.
- `pom.xml` sets `sourceDirectory=src` and `testSourceDirectory=test`. `src/` is also a resource directory
  with `*.java` excluded, which is how `report.html` ends up in the jar.
- The main class is `com.icesolutions.tools.codehealth.CodeHealth`. If you rename the package, update the
  `pom.xml` (exec and jar plugins), `build.sh`, `build.cmd`, `README.md` and `PROMPT.md`.
- `samples/` contains test inputs. `samples/glacier` is a small multi-package project with deliberate cycles.

## Architecture

Pipeline: collect files, then tokenize, analyse, find duplicates, score, optionally build the package graph,
and finally print.

| File | Role |
|---|---|
| `CodeHealth` | CLI parsing, file collection (default excludes, skips minified files), exit codes, gates |
| `Lexer`, `Token`, `SourceFile`, `Language` | Tolerant tokenizer for Java and JS: regex vs division, template `${}`, text blocks, BOM, CRLF |
| `FileAnalyzer`, `FunctionMetrics` | Function detection and per-function metrics; extracts Java packages, imports and FQNs, and JS imports |
| `DuplicationDetector` | FNV-1a hashes of significant lines; windows of 6 lines with at least 30 tokens, within and across files |
| `Finding`, `Scorer`, `Thresholds` | Findings per category; score = 10 minus penalties capped per category, minimum 1 |
| `FileReport` | Per-file result: findings, score, `Ref`s, package, type counts |
| `PackageGraph` | Package graph; Tarjan SCC (iterative); shortest cycle; minimum weighted feedback arc set (exact up to 8 members, greedy above) |
| `ReportPrinter` | Text, JSON and CSV output, including `toJson`, which feeds the HTML report |
| `HtmlReport`, `report.html` | Inserts escaped JSON in place of `/*__CODEHEALTH_DATA__*/null` |
| `BrowserOpener` | Opens the report; its `opener` field can be replaced in tests |

Exit codes: `0` for success, `1` when a gate fails (`--min-score` or `--fail-on-cycles`), `2` for a usage or
I/O error. Error and "FAILED" messages go to **stderr**, so JSON or CSV on stdout stays parseable.

## Conventions and gotchas

- **No dependencies.** Don't add libraries to the production code. JUnit is the only test-scope dependency.
- **Java 17 source level.** `--release 17`, UTF-8. Write non-ASCII characters as escapes in source
  (e.g. `'﻿'`), not as literals.
- **Line endings.** `*.cmd` files must stay CRLF; `mvnw`, `*.sh` and `codehealth` stay LF
  (see `.gitattributes`). Check with `file build.cmd` after editing.
- **`report.html` is self-contained.** Vanilla JS, inline CSS, no external URLs, light and dark themes.
  Define functions and constants before the init code that uses them, because a temporal dead zone (TDZ)
  error once blanked the report. Use one delegated click handler (`.dir`, `data-show-group`, `data-scroll`,
  `data-goto`). Keep it usable at 390 px width with no horizontal overflow.
- **JSON in HTML.** Escape `</`, `<!--`, U+2028 and U+2029 (see `HtmlReport`).
- **Scoring changes** must update the tables in `README.md` and `PROMPT.md`, and the `ScoringTest`
  expectations.
- **Package graph tests** cover acyclicity and minimality of the suggested cuts on 60 seeded random graphs.
  Keep them passing when you touch `breakingCuts`, `bestOrder` or `greedyOrder`.

## Verifying changes

1. Run `./mvnw clean package`. All tests must pass (currently 26).
2. Run against `samples/` and `samples/glacier` with `-p`. Glacier should report 2 two-way pairs, 1 cycle group
   of 5 packages, and cuts `domain→service` and `service→web`.
3. For `report.html` changes, generate a report with `--no-open` and load it in headless Chromium
   (Playwright is preinstalled). Check for console errors and horizontal overflow at 390 px, in both
   light and dark color schemes.
