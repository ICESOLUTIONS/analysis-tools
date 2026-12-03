# codehealth

A command-line static analyser that gives each Java and JavaScript file a **code health score**
from **10.0** (healthy) down to **1.0** (severe maintainability problems).

* Pure Java (17+), no runtime dependencies: it uses its own tokenizer for both languages.
* Analyses a single file or a whole directory tree (`.java`, `.js`, `.mjs`, `.cjs`, `.jsx`).
* **Package dependency analysis** (`-p`): which internal packages depend on which, **two-way dependencies**
  (A uses B and B uses A), larger cycles, and package metrics (coupling, instability, abstractness).
* Output as a text table, JSON, CSV or a self-contained **interactive HTML report**; it can fail a CI
  build when a file's score is too low or packages are tangled in cycles.
* Fast: about 4,000 Java files in roughly 2 seconds.
* Only the JDK is needed to build and run it.

## Project layout

```
src/com/icesolutions/tools/codehealth/    production code (and report.html, the HTML report template)
test/com/icesolutions/tools/codehealth/   JUnit 5 tests
samples/               example files and a small multi-package project to try the tool on
pom.xml                Maven build (configured for the src/ + test/ layout)
mvnw, mvnw.cmd, .mvn/  Maven Wrapper: downloads Maven on first use
build.sh, build.cmd    build with only a JDK
codehealth, codehealth.cmd   launchers
```

## Build and run

You need a **JDK 17 or newer** (`java -version`). Maven is optional: the bundled **Maven Wrapper**
(`mvnw.cmd` / `mvnw`) downloads the right Maven version the first time you run it.

### Windows (Command Prompt or PowerShell)

```bat
mvnw.cmd package
java -jar target\codehealth.jar -p C:\work\myproject\src
```

Or, after building, use the launcher (it builds automatically on first use):

```bat
codehealth.cmd -p -f html C:\work\myproject\src
```

The HTML report opens in your default browser automatically.

Run directly through Maven without building a jar:

```bat
mvnw.cmd compile exec:java "-Dexec.args=-p -f html C:\work\myproject\src"
```

In PowerShell keep the quotes around `"-Dexec.args=..."` exactly as shown; without them PowerShell splits
the argument. If you have Maven installed you can use `mvn` instead of `mvnw.cmd`. With only a JDK and no
internet access, `build.cmd` builds the jar using `javac` and `jar` directly.

### Linux / macOS

```sh
./mvnw package                       # or: mvn package, or ./build.sh (JDK only)
java -jar target/codehealth.jar -p ~/work/myproject/src
./mvnw compile exec:java -Dexec.args="-p ~/work/myproject/src"
```

`package` also runs the unit tests; add `-DskipTests` to skip them.

## Usage

Examples below use the `./codehealth` launcher; on Windows use `codehealth.cmd`, or `java -jar target\codehealth.jar`.

```sh
java -jar target/codehealth.jar <file-or-directory>...
./codehealth src/                       # launcher script (builds on first use)
./codehealth -d src/                    # also show why each file got its score
./codehealth -s score src/              # worst files first
./codehealth -f json src/ > health.json
./codehealth --min-score 7 src/         # exit code 1 if any file scores below 7
./codehealth --exclude "**/test/**" --exclude "*.spec.js" .
./codehealth -p src/main/java                # add package dependencies / two-way check
./codehealth -p -f html src/                 # interactive report -> codehealth-report.html
./codehealth -p -f html -o build/health.html src/
./codehealth --fail-on-cycles src/main/java  # exit code 1 if packages form a cycle
```

```
Code Health Report  /home/me/project/samples

 Score  Status      Code   Fns Findings  File
  10.0  Healthy       22     4        0  Healthy.java
   5.0  Warning       72     3        7  OrderProcessor.java
   6.7  Warning       42     2        5  legacy.js
  10.0  Healthy       19     4        0  utils.js

OrderProcessor.java  5.0 Warning
    CRITICAL -1.80  Complex Method             process (line 7): cyclomatic complexity 23 (threshold 10)
    WARNING  -1.25  Code Duplication           line 59: 12 of 72 code lines (17%) duplicated in 2 block(s)
    WARNING  -0.80  Deep Nested Complexity     process (line 7): control flow nested 5 levels deep (threshold 4)
    ...
```

| Option | Meaning |
|---|---|
| `-d`, `--details` | List the findings behind each score |
| `-f`, `--format text\|json\|csv\|html` | Output format (default `text`) |
| `-o`, `--output <file>` | Write the report to a file (`html` defaults to `codehealth-report.html`) |
| `--no-open` | Don't open the HTML report in the default browser |
| `-p`, `--packages` | Analyse dependencies between internal packages |
| `--fail-on-cycles` | Exit with code 1 if any packages form a cycle (implies `-p`) |
| `-s`, `--sort path\|score` | Sort order (default `path`) |
| `--min-score <n>` | Exit with code 1 if any file scores below `n` |
| `--config <file>` | Override thresholds (see `codehealth.properties.example`) |
| `--exclude <glob>` | Skip matching paths (repeatable). A pattern without `/` matches any path element |
| `--no-default-excludes` | Also scan `node_modules`, `build`, `dist`, `target`, `vendor`, hidden dirs, ... |
| `--no-duplication` | Turn off duplicate detection |
| `--no-color` | Plain output (colour is only used on a terminal, and is disabled when `NO_COLOR` is set) |

Exit codes: `0` success, `1` a `--min-score` or `--fail-on-cycles` check failed, `2` usage or I/O error.

When scanning a directory, minified files (`*.min.js`, or files averaging more than 250 characters per line) are skipped. A file you name explicitly is always analysed.

## Package dependencies (`-p`)

For Java, each file's `package` declaration defines its package. Its dependencies come from:

* `import a.b.C;`, `import a.b.*;` and `import static a.b.C.m;`
* fully qualified names in the code, e.g. `new dk.ice.glacier.web.Session()`

Only **internal** packages count, meaning packages declared in the analysed source. JDK and library imports
are ignored. For JavaScript, each **directory** is a package and dependencies are the relative `import` /
`require()` / `import()` paths between directories.

```
Java package dependencies
  6 packages, 10 dependencies between them, 2 two-way dependencies, 1 cycle group(s) involving 5 packages

  Two-way dependencies (A uses B and B uses A):
    dk.ice.glacier.service  <->  dk.ice.glacier.web
      dk.ice.glacier.service -> dk.ice.glacier.web: 1 reference(s) in 1 file(s)   <- fewest references, likely easiest to remove
          src/main/java/dk/ice/glacier/service/OrderService.java:6  import dk.ice.glacier.web.SessionContext
      dk.ice.glacier.web -> dk.ice.glacier.service: 2 reference(s) in 1 file(s)
          src/main/java/dk/ice/glacier/web/OrderController.java:4  import dk.ice.glacier.service.*
          src/main/java/dk/ice/glacier/web/OrderController.java:11  dk.ice.glacier.service.PriceCalculator.withVat
  ...
  Cycle groups of more than two packages (each can reach every other one):
    5 packages in one cycle group: dk.ice.glacier.api, dk.ice.glacier.domain, ...
      shortest cycle: dk.ice.glacier.api -> dk.ice.glacier.domain -> dk.ice.glacier.service -> dk.ice.glacier.api
```

### What "N two-way dependencies, M cycle groups" means

* **Two-way dependency**: package A uses something in B, *and* B uses something in A. Neither can be
  changed, tested or reused without the other, so in practice they behave like one big package. Both
  directions are listed with the exact file and line. The direction with fewer references is marked as the
  likely cheaper one to remove.
* **Cycle group**: a set of packages that can all reach each other through their dependencies, directly or
  via other packages (A → B → C → A). Technically this is a strongly connected component. A two-way pair is
  the smallest possible cycle, so **every two-way pair lies inside some cycle group**. One group can hold
  several pairs, and also longer loops with no pair at all.
* So **N** counts mutually dependent pairs and **M** counts the separate tangles they (and any longer loops)
  form. "2 two-way dependencies, 1 cycle group" means two pairs that are both part of the same tangle. The
  goal is **0 and 0**: a layered structure where dependencies only point one way.

For every cycle group the report lists its packages, the shortest cycle through it, the two-way pairs inside
it, and **how to break it**: the set of dependencies whose removal makes the group cycle-free while changing
the fewest references. For groups of up to 8 packages this set is computed exactly; larger groups use a
proven greedy heuristic. Every suggested removal is necessary: leave out any one of them and a cycle remains.

```
  Cycle groups: packages that can all reach each other through their dependencies.
    Group 1: 5 packages, 9 dependencies between them: dk.ice.glacier.api, dk.ice.glacier.domain, ...
      shortest cycle : dk.ice.glacier.api -> dk.ice.glacier.domain -> dk.ice.glacier.service -> dk.ice.glacier.api
      two-way pairs  : dk.ice.glacier.service <-> dk.ice.glacier.web, dk.ice.glacier.domain <-> dk.ice.glacier.service
      to break it    : remove 2 dependencies (2 reference(s) in total):
        dk.ice.glacier.domain -> dk.ice.glacier.service  (1 reference(s) in 1 file(s))
        dk.ice.glacier.service -> dk.ice.glacier.web  (1 reference(s) in 1 file(s))
```

* With `--details` you also get a metrics table per package: **Ca** (packages that use it), **Ce** (packages
  it uses), **I** instability = Ce/(Ca+Ce), **A** abstractness = abstract types / all types, and
  **D** distance from the main sequence = |A+I−1|.

Try it on the bundled example: `./codehealth -p samples/glacier`.

## HTML report

`-f html` writes one self-contained file (no internet needed) and **opens it in your default browser**.
Use `--no-open` to turn that off. It is also skipped automatically on CI servers (when the `CI`
environment variable is set) and on Linux machines without a display. The report contains:

* **Overview**: score distribution, what lowers the scores, worst files, most complex functions, and
  (with `-p`) a **Package structure** section that explains the two-way/cycle-group numbers and details
  every cycle group with the dependencies to remove. Click the "Two-way dependencies" tile to jump to it.
* **Files**: searchable, filterable, sortable table; click a file for its findings and function metrics
* **Packages** (with `-p`):
  * **Two-way & cycles**: every pair and cycle group, with the code that causes each direction
  * **Graph**: interactive dependency graph (zoom, pan, drag, click a package to see its dependencies);
    cyclic dependencies in red
  * **Matrix**: dependency structure matrix ordered so that cycles stand out
  * **Metrics**: main-sequence chart and sortable table of the package metrics

## How the score is computed

Every file starts at 10.0. Each finding deducts a penalty that grows with how far a threshold is
exceeded. Each category's total is capped, so a single kind of problem can't push a file to the bottom
on its own, and the score never goes below 1.0.

| Category | Triggered when (defaults) | Penalty per finding | Max per file |
|---|---|---|---|
| Complex Method | cyclomatic complexity > 10 | 0.5 + 0.1 per point over, ≤ 2.0 | 4.0 |
| Large Method | > 70 lines of code | 0.4 + 0.01 per line over, ≤ 1.5 | 3.0 |
| Deep Nested Complexity | `if`/`for`/`while`/`try`... nested ≥ 4 deep | 0.5 + 0.3 per level over, ≤ 1.5 | 3.0 |
| Bumpy Road | ≥ 3 separate chunks of nested logic in one function | 0.4 + 0.2 per extra, ≤ 1.0 | 2.0 |
| Excess Function Arguments | > 4 parameters | 0.25 + 0.15 per extra, ≤ 1.0 | 1.5 |
| Complex Conditional | an `if`/`while` condition with ≥ 3 `&&`/`\|\|` | 0.2 + 0.1 per extra, ≤ 0.5 | 1.5 |
| Code Duplication | ≥ 6 identical significant lines, within or across files | 0.25 + 6 × duplicated fraction | 3.0 |
| Large File | > 600 lines of code | 0.5 + 0.002 per line over | 2.5 |
| Long Lines | code lines > 120 characters | 0.02 each | 0.5 |

Status: **Healthy** 9–10 · **Warning** 4–8.9 · **Alert** 1–3.9

### What is measured

* **Lines of code**: lines containing code, excluding blank and comment-only lines.
* **Functions**: Java methods and constructors; JS function declarations and expressions, arrow functions,
  and class and object methods (including getters/setters, `#private` and computed names). Anonymous
  callbacks and lambdas count as part of their enclosing function. Named nested functions are measured on
  their own.
* **Cyclomatic complexity**: 1 + `if`, `for`, `while`, `case`, `catch`, `&&`, `||`, `??`, `?:`.
* **Nesting**: depth of control-flow blocks; braces of object literals, lambdas and classes don't count.
* **Duplication**: whitespace and comments are ignored. Imports and lines made only of punctuation are skipped.
  Blocks must contain at least 30 tokens.

### Limitations

It is a token-based analyser, not a full compiler front end, so it never fails on code it can't parse.
In rare cases it can misjudge something: for example, an enum constant with a body (`FOO(1) { ... }`) is
reported as a method. TypeScript is not supported.
