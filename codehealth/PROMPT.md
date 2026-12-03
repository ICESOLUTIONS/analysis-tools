# Prompt: build the "codehealth" static analyser

Copy everything below the line into a new Claude Code session, started in an empty folder.

---

Build a command-line **static code health analyser for Java and JavaScript projects**, written in **Java 17+
with no runtime dependencies** (JDK only; JUnit 5 for tests only). Name it `codehealth`, use the package
`com.icesolutions.tools.codehealth`, and build it with Maven (`target/codehealth.jar`, executable via `java -jar`). Use this
project layout: production code in a root `src/` folder (`src/com/icesolutions/tools/codehealth/*.java`) and tests in a root
`test/` folder (`test/com/icesolutions/tools/codehealth/*Test.java`), configured in the pom with `<sourceDirectory>src`,
`<testSourceDirectory>test` and a resource directory `src` that excludes `**/*.java`. Work through
the sections in order. After each major step, build, run the tests, and try the tool on real code.

## 1. Inputs and file discovery

- Arguments: one or more files or folders. Supported extensions: `.java`, `.js`, `.mjs`, `.cjs`, `.jsx`.
- A file named explicitly with an unsupported extension is a usage error.
- When walking folders, skip `node_modules, bower_components, jspm_packages, target, build, dist, out,
  coverage, vendor, .git, .svn, .hg, .idea, .vscode, .gradle, .next, .nuxt` and any hidden directory.
  `--no-default-excludes` turns this off.
- `--exclude <glob>` (repeatable): match the glob against the root-relative path. A pattern without `/`
  also matches any single path element.
- When walking folders, also skip minified/generated files: names ending in `.min.js`, `.min.mjs` or
  `.bundle.js`, and files of 2,000 characters or more averaging more than 250 characters per line. A file
  named explicitly is always analysed. Report how many files were skipped.
- Display paths: relative to the root when there is one folder argument, otherwise as given. Always use `/`.
- Read files as UTF-8 (malformed bytes replaced). Analyse files in parallel. A failure in one file is
  reported as an "Error" row and never aborts the run.

## 2. Tokenizer (one tolerant lexer for both languages)

It must never throw on malformed input. Token types: IDENT, NUMBER, STRING, TEMPLATE, REGEX, CHAR, PUNCT,
each with a start line and an end line.

- Comments: `//` and `/* */`; record comment lines. Skip a JS shebang line (`#!`).
- Strings `'...'` and `"..."` handle escapes (including escaped newlines) and stop at an unescaped newline
  if unterminated. Java text blocks `"""..."""`. Java `'x'` is CHAR.
- JS template literals with nested `${ ... }`: track brace depth inside the expression, skipping nested
  strings, templates and comments.
- Numbers: hex, `_` separators, decimals, exponents with sign, suffixes, and a leading `.5`.
- Identifiers use `Character.isJavaIdentifierStart/Part`; JS also allows a `#private` prefix.
- JS regex vs division: `/` starts a regex if the previous token is absent; or punctuation other than
  `) ] } ++ --`; or one of the keywords `return typeof instanceof in of new delete void throw case do else
  yield await`. Scan to the closing `/`, respecting `\` escapes and `[...]` classes. If a newline comes
  first, treat it as division. Then read the flags.
- Punctuation: longest match. JS operators include `?.` (not when followed by a digit), `??`, `??=`, `=>`,
  `===`, `**` and `...`. Java operators include `->`, `::`, `>>>` and `...`.
- Whitespace includes `\r` and the BOM. Write the BOM in source as the escape `'﻿'`, never the literal
  character. CRLF and LF files must produce identical results.
- Per file: code lines are lines touched by any token (including every line of a multi-line string);
  comment lines are comment lines without code; blank lines are the rest. Record each line's length,
  excluding `\r`.

## 3. Function detection and metrics

Pre-compute matching brackets for `() [] {}` with a stack that tolerates unbalanced input.

**Function candidates:**
- `name ( params ) [throws X, Y] {`: Java methods and constructors, JS function declarations, class and
  object methods. Reject the candidate when:
  - the name is one of `if for while switch catch synchronized try return with else do new throw typeof
    await yield case in of instanceof void delete assert super this`
  - the token before the name is one of `new @ record class interface enum extends implements . ?.`
- JS `function (...) {` and `function* (...) {` are anonymous functions; take the name from a preceding
  assignment, if any.
- JS `[computed]() {` gets the name `<computed>`.
- `( params ) => {` and `ident => {` (JS), and `( params ) -> {` and `ident -> {` (Java lambdas).
- Naming from assignment: `name = …`, `obj.name = …` (dotted names allowed), `name: …` and `'name': …`.
  Skip a preceding `async`.
- Count parameters at depth 0 (track `([{` depth and Java `<>` depth, where `>>` closes two levels and
  `>>>` three). Ignore a trailing comma.

**Which functions count:**
- Process candidates in order of the body's opening brace.
- An **anonymous** function inside an already-kept function is merged into it (callbacks and lambdas
  count toward the enclosing function).
- Named functions are always measured separately, and their bodies are excluded from the parent's
  metrics.
- A top-level anonymous function (for example `describe(() => {...})`) is its own `<anonymous>` entry.

**Keywords:**
- An identifier is a keyword only if it isn't preceded by `.` or `?.`.
- In JS it also isn't followed by `:` (so `p.catch(...)` and `{if: 1}` are not control flow).

**Control structures:**
- For `if for while switch catch with synchronized try` followed by `( ... )`, the `{` right after the
  closing parenthesis is a *control brace*. `for await (` is supported.
- For `else do try finally` followed directly by `{`, that brace is a control brace.
- For `if` and `while`, count the `&&` and `||` operators inside the condition.

**Per-function metrics:**
- **Lines of code**: distinct lines of the function's own tokens, plus the header line.
- **Cyclomatic complexity**: 1, plus 1 for each `if for while case catch` keyword, each `&&` and `||`,
  each JS `??`, and each `?` ternary. In Java, `?` is not a ternary when it is a generic wildcard: preceded
  by `<` or `,` and followed by `> >> >>> extends super ,`.
- **Max nesting**: the deepest stack of control braces (braces of lambdas, object literals and classes
  don't count).
- **Bumps** ("bumpy road"): the number of top-level control blocks that contain nested control blocks.
- **Complex conditions**: `if`/`while` conditions with at least `condition.operators` logical operators.

**Long lines:** count code lines longer than `line.length`.

## 4. Duplicate code (within and across files)

- Significant lines are the tokens of one line joined by a single space. Skip lines made only of
  punctuation, and `import`/`package` lines and `export … from` lines. Hash each line with 64-bit FNV-1a.
- Hash every window of `duplication.lines` (default 6) consecutive significant lines that contains at least
  `duplication.tokens` (default 30) tokens.
- A window is duplicated when the same hash occurs in another file, or in the same file without
  overlapping (start positions at least one window apart). Do this in O(k) per hash bucket, not O(k²).
- Merge covered windows into blocks `lines a-b also appear at file:line`. A file's duplicated line count is
  its number of covered significant lines.

## 5. Scoring (1.0 to 10.0 per file)

Start at 10. Each finding deducts a penalty. If a category's total exceeds its cap, scale that category's
findings down proportionally. Score = max(1, 10 − total), rounded to 1 decimal. Status: ≥ 9 **Healthy**,
≥ 4 **Warning**, < 4 **Alert**.

| Category | Trigger (default threshold) | Penalty per finding | Category cap |
|---|---|---|---|
| Complex Method | complexity > 10 | min(2.0, 0.5 + 0.1 × (cc − T)); critical if cc > 2T | 4.0 |
| Large Method | lines of code > 70 | min(1.5, 0.4 + 0.01 × (loc − T)); critical if > 2T | 3.0 |
| Deep Nested Complexity | nesting ≥ 4 | min(1.5, 0.5 + 0.3 × (depth − T)); critical if ≥ T+2 | 3.0 |
| Bumpy Road | bumps ≥ 3 | min(1.0, 0.4 + 0.2 × (bumps − T)) | 2.0 |
| Excess Function Arguments | params > 4 | min(1.0, 0.25 + 0.15 × (p − T − 1)) | 1.5 |
| Complex Conditional | ≥ 3 `&&`/`\|\|` in one condition | min(0.5, 0.2 + 0.1 × (ops − T)) | 1.5 |
| Code Duplication | any duplicated block | min(3.0, 0.25 + 6 × duplicated/code lines), plus a 0-penalty INFO finding per block | 3.0 |
| Large File | code lines > 600 | min(2.5, 0.5 + (loc − T)/500) | 2.5 |
| Long Lines | lines > 120 chars | min(0.5, 0.02 × count), severity INFO | 0.5 |

Severity levels are INFO, WARNING and CRITICAL. Sort findings by penalty, highest first. Thresholds can be
overridden with `--config file.properties` using the keys `complexity, method.length, nesting, parameters,
bumps, condition.operators, file.length, line.length, duplication.lines, duplication.tokens` (integers
≥ 1). Ship a `codehealth.properties.example` file.

## 6. Package dependency analysis (`-p`, `--packages`)

**Java:**
- Collect each file's `package`; imports (single-type, wildcard `.*`, `import static`); and fully
  qualified names used in the code (dotted identifier chains of 3 or more segments starting lowercase, not
  preceded by `.` or `::`).
- Count type declarations (`class interface enum`, `record Name(`) and abstract types (`interface`,
  `@interface`, `abstract class`).
- **Internal packages** are those declared in the analysed source. Resolve each reference by longest
  matching internal package prefix: a wildcard may match all its segments; other references match all but
  the last. A fully qualified name must be followed by an uppercase (type) segment.
- Self-references are ignored. Edge A→B records its reference count, the set of files, and up to 25
  evidence items `(file, line, "import a.b.C")`.

**JavaScript:** each directory is a package. Edges come from relative specifiers (`./`, `../`) in
`import … from`, `import '…'`, `export … from`, `require('…')`, `require.resolve('…')` and `import('…')`.
Resolve the specifier against the file's directory: the target is a directory if one exists at that path,
otherwise its parent. Ignore targets outside the root.

Build one graph per language that has at least 2 packages. Compute:
- **Two-way dependencies**: pairs where A→B and B→A both exist. Mark the direction with fewer references
  as the "easiest to break". Sort by total references.
- **Cycle groups**: strongly connected components of size ≥ 2, using an **iterative** Tarjan's algorithm
  (no recursion). For each group:
  - its members
  - the **shortest cycle** (BFS inside the group)
  - the two-way pairs inside it
  - the number of internal edges
  - **suggested cuts**: a minimum-weight feedback arc set, weighted by references. For ≤ 8 members, find
    it exactly by trying every ordering (Heap's algorithm), minimising references first and then the
    number of edges. For larger groups, use the Eades–Lin–Smyth greedy ordering. Then run a minimality
    pass: in descending reference order, put back any cut that no longer closes a cycle.
  - Mark edges inside a group as cyclic.
- Metrics per package: Ca (number of packages depending on it), Ce (number it depends on), instability
  I = Ce/(Ca+Ce), abstractness A = abstract types / types, distance D = |A + I − 1|.
- `--fail-on-cycles` implies `-p` and exits with code 1 if any cycle group exists.

## 7. CLI and outputs

```
codehealth [options] <file-or-directory>...
  -d, --details        findings per file (and per-package metrics and cut evidence with -p)
  -f, --format FMT     text (default) | json | csv | html
  -o, --output FILE    write to a file (html defaults to codehealth-report.html)
  -s, --sort ORDER     path (default) | score (worst first)
  -p, --packages       package dependency analysis
      --fail-on-cycles
      --min-score N    exit 1 if any file scores below N
      --config FILE    --exclude GLOB (repeatable)   --no-default-excludes
      --no-duplication --no-color   --no-open
  -h, --help           -V, --version
```

Support both `--opt value` and `--opt=value`. Exit codes: 0 ok, 1 a `--min-score`/`--fail-on-cycles`
check failed, 2 usage or I/O error. Print `FAILED: …` messages to **stderr**, so JSON or CSV on stdout
stays valid.

- **Text**:
  - a table of `Score | Status | Code | Fns | Findings | File`, coloured only on a terminal (also disabled
    by `NO_COLOR`)
  - with `-d`, each file's findings as `[SEVERITY] -penalty Category  function (line N): message`
  - a summary: file counts per language, total lines of code, average score and score weighted by lines
    of code, and Healthy/Warning/Alert counts
  - with `-p`:
    - two-way pairs, each direction with up to 3 evidence lines and an "easiest to remove" marker
    - cycle groups: members, shortest cycle, the pairs inside, "to break it: remove N dependencies (R
      references)" and the cuts
    - a one-line explanation that every two-way pair lies inside a group
  - keep all console text ASCII
- **JSON**: `tool, root, generated, files[]` where each file has `path, language, score, status, package?,
  lines{total,code,comment,blank,duplicated}, findings[], functions[]`. Also `packages[]` with `nodes,
  edges (with evidence), twoWay, cycles (packages, path, internalEdges, twoWay, cuts)`, and `summary`.
  Write the JSON by hand with correct escaping.
- **CSV**: one row per file.

## 8. Interactive HTML report (`-f html`)

One **self-contained** file: inline CSS and vanilla JS, no CDN, works offline. The template is a resource
`src/com/icesolutions/tools/codehealth/report.html`, next to the code (load it with
`HtmlReport.class.getResourceAsStream("report.html")`), containing the placeholder `/*__CODEHEALTH_DATA__*/null`.
Replace it with the JSON, first escaping `</` → `<\/`, `<!--` → `<\!--` and U+2028/2029.

**Look and feel:**
- Colours defined as CSS variables, with light and dark themes (following `prefers-color-scheme`) and a
  toggle saved in `localStorage` (wrapped in try/catch).
- No horizontal scrolling at 390 px width. Grid children need `min-width: 0`, long paths need
  `overflow-wrap: anywhere`, and add `[hidden] { display: none !important }`.
- The current tab is kept in the URL hash.

**Tabs:**
- **Overview**:
  - Tiles: files, lines of code, average score, weighted score, a Health stacked bar, and (with `-p`) a
    "Two-way dependencies" tile that scrolls to the section below when clicked.
  - **Package structure** section:
    - three explanations with small SVG diagrams: two-way dependency (A⇄B), cycle group (A→B→C→A) and
      reading the summary (the goal is 0 and 0)
    - a verdict bar ("N two-way dependencies forming M cycle groups · X of Y packages are tangled", or a
      green "cleanly layered")
    - one card per cycle group: packages, shortest cycle, two-way pairs (labelled "→ n · ← m refs"),
      "To break it" with expandable cuts showing evidence, and a **Show in graph** button
  - A score histogram (bins 1–10; click a bar to filter the Files tab), "What lowers the scores" (bars
    showing total penalty per category, with counts), the lowest-scoring files, and the most complex
    functions (clicking either opens the file).
- **Files**: search (path, package, function name), status filter, language filter, sortable columns,
  "show more" paging (300 rows, then +500). Clicking a row expands its findings, line counts and the 15
  most complex functions.
- **Packages** (with `-p`): a language switch if both graphs exist, summary tiles, and four views:
  1. **Two-way & cycles**: pair cards (click a direction for evidence) and **all** cycle groups, using the
     same card layout as the Overview.
  2. **Graph**: SVG force-directed layout.
     - Node size reflects the number of types; nodes and edges in cycles are red. Two-way edges are
       curved apart. Arrowheads use `markerUnits="userSpaceOnUse"`.
     - Zoom with the wheel, pan by dragging the background, drag nodes; the layout fits itself
       periodically until the user interacts.
     - Clicking a node shows a side panel with metrics, "depends on" and "used by". Handle node
       selection on **pointerup with a 4 px movement threshold**: pointer capture swallows `click`.
     - Search highlight, a labels toggle, re-layout, and fit.
     - Graphs over 150 nodes default to "only packages in cycles"; nodes without edges are hidden.
     - "Show in graph" dims non-members and draws suggested cuts dashed.
  3. **Matrix (DSM)**: row uses column. Order cycle groups together, then sort topologically so
     dependencies fall below the diagonal; cyclic cells are red. Hover for a tooltip, click for evidence.
     Skip the matrix above 250 nodes.
  4. **Metrics**: a main-sequence scatter chart (A against I, with the zones labelled) and a sortable table.

**Names and script structure:**
- Show package names relative to the longest common prefix, without an ellipsis.
- Define all functions and constants before the initialisation code runs (avoid temporal-dead-zone
  errors), and use one delegated click handler.

**Opening the report:** after writing it, open it in the default browser unless `--no-open` is given,
the `CI` environment variable is set, or Linux has no `DISPLAY`/`WAYLAND_DISPLAY`.
- On Windows and macOS, try `java.awt.Desktop` first, then `rundll32 url.dll,FileProtocolHandler <file>`
  or `open`.
- On Linux, try `xdg-open` first, then Desktop.
- Catch `AWTError` and `LinkageError` too: an unreachable display throws `AWTError`. Opening must never
  fail the run or change the exit code. Make the opener replaceable for tests.

## 9. Build, Windows support and docs

- A `pom.xml` with release 17, UTF-8, junit-jupiter, surefire, a jar manifest `mainClass`, and
  `exec-maven-plugin` (so `mvn compile exec:java -Dexec.args="..."` works).
- Generate the **Maven Wrapper** (`mvn -N wrapper:wrapper`), committing `mvnw`, `mvnw.cmd` and `.mvn/`.
- `build.sh` and `build.cmd` build with only a JDK (javac with `-encoding UTF-8` → copy resources → jar).
  In `build.cmd`, use a relative argfile, not wildcards.
- Launchers: `codehealth` (sh) and `codehealth.cmd`, which build on first use, then run the jar.
- Line endings: `.cmd` files must be CRLF; add a `.gitattributes` enforcing CRLF for `*.cmd` and LF for
  `mvnw`, `*.sh` and `codehealth`.
- A README covering Windows (cmd and PowerShell; quote `"-Dexec.args=..."` in PowerShell) and
  Linux/macOS, options, the scoring table, the package analysis (what "N two-way, M cycle groups" means),
  the HTML report, and limitations (token-based analysis; reflection isn't seen; no TypeScript).
- Samples:
  - a healthy and an unhealthy Java file and JS file (including regexes, templates, text blocks, generics
    and lambdas)
  - a small multi-package Java project (for example `com.example.shop.{api,domain,repo,service,util,web}`)
    with `web⇄service` and `domain⇄service` two-way dependencies, a 5-package cycle group (util outside
    it), a wildcard import, a static import and a fully qualified reference

## 10. Tests (JUnit 5) and verification

Write tests for at least:
- Lexer traps: regex vs division, nested templates, comments, `?.`/`??`, Java text blocks, and keyword
  property names (`p.catch`, `{if: 1}`).
- Function detection for every form listed above, including exclusions (records, anonymous classes,
  `synchronized`, try-with-resources, multi-catch, `extends mix(A,B)`).
- Exact complexity, nesting and bumps values.
- CRLF results equal LF results.
- Malformed input doesn't throw.
- Scoring: clean code scores 10; category caps hold; cross-file duplication is detected.
- CLI: exit codes, default excludes and usage errors.
- Package extraction and longest-prefix resolution.
- Two-way pairs and cycles in a known graph; a clean layered graph has none.
- On the sample graph, the cuts are exactly `domain→service` and `service→web` (one reference each).
- A **randomised test** (60 seeded graphs with 3–14 nodes): removing the cuts leaves no cycles, and
  putting any single cut back recreates a cycle.
- JS directory graph via relative imports.
- HTML: self-contained, the placeholder is replaced, and embedded `</script>` can't break out.
- The browser opener is called by default but not with `--no-open` or for non-HTML formats.

Then verify for real:
- Clone a couple of large open-source projects (for example Apache commons-lang and Guava) and run all
  output formats. Expect no crashes, thousands of files in seconds, and plausible hotspots.
- Open the HTML in headless Chromium with Playwright:
  - no page or console errors in light or dark mode
  - click every tab and view, a graph node, a matrix cell and "Show in graph"
  - check for horizontal overflow at 390 px on every tab
  - look at screenshots
- Simulate a desktop (`DISPLAY` set plus a fake `xdg-open` on `PATH`) to test the opener, including an
  unreachable display and a missing opener.
