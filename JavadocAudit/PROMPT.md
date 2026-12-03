# Prompt: build JavadocAudit

Give the whole text to the agent, in an empty folder. It describes the tool as it is today, including the lessons that took several rounds to learn. Nothing needs filling in.

---

Build **JavadocAudit**: a standalone Java tool that reads every `.java` file in a folder and writes one self-contained HTML report of the javadoc that is wrong, copied, broken, empty, missing or misplaced. It prints the same summary on the console.

It is meant for a large company code base with 25 years of development by many people. Descriptions were copied and never adapted, methods changed and their comments didn't, and IDE templates were never filled in. Someone who knows the code reads the report, and **every false alarm costs trust in it**. Missed copy-paste errors matter just as much. So every rule must be tuned on real old code until it finds real bugs and little else.

## 1. The project

- **Platform.** Java 17 or later, compiled with `--release 17`. No dependencies, not even for the tests. It parses with the JDK's own javac (`com.sun.source`: `JavacTask.parse`, `DocTrees`, `TreePathScanner`, `DocTreeScanner`), so it needs a JDK at runtime, not a JRE. Nothing is compiled: it needs no class path, and code that doesn't compile is fine.
- **Layout.** The package `com.icesolutions.tools.javadocaudit` starts directly in `src/` and `test/`, with no `main/java`. The report page (`page.html`, `page.css`, `report.js`) sits in `src/com/icesolutions/tools/javadocaudit/report/` and is read as a resource.
- **Maven.** `pom.xml` has group `com.icesolutions.tools`, artifact `javadoc-audit` and final name `javadoc-audit`. It sets `sourceDirectory` to `src` and `testSourceDirectory` to `test`. Its resources come from `src`, without the `*.java` files. The jar manifest names the main class, and plugin versions are pinned. `mvn package` gives `target/javadoc-audit.jar`.
- **Tests without JUnit.** Surefire runs the public `test*` methods of a plain class. So the test class has a public `testAll()` that runs every check and throws an `AssertionError` when any failed. Its `main` does the same for the scripts. The tests run from the project folder, where the sample is.
- **Scripts without Maven.** `build.bat` / `build.sh` build the same `target/javadoc-audit.jar`, and `test.bat` / `test.sh` compile and run the tests. They need nothing but a JDK.
- **Git files.**
  - `.gitignore` covers `target/`, IDE files, reports (`*-javadoc-audit.html` and any `*.html` in the project folder) and the personal `javadoc-audit.conf`.
  - `.gitattributes` keeps `*.sh` with LF and `*.bat` with CRLF.
- **Classes**, one job each:
  - `Main` and `Settings`: the command line, finding the files.
  - `SourceText`, `CommentLexer` and `Comment`: reading a file and finding every comment.
  - `Extractor` and `DocExtractor`: javac's parser, giving declarations and doc comments.
  - `SourceFile`, `Decl` and `Doc`: what is read.
  - `Index`: types by name, overrides, members and exceptions.
  - `DocChecks`: the rules on each declaration's javadoc.
  - `CommentChecks` and `CodeInComments`: misplaced javadoc, commented-out code and VCS keywords.
  - `CopyPaste`: the same description on different members.
  - `Patterns` and `Words`: template texts, dates, mojibake, and word helpers.
  - `Rule`, `Finding` and `Findings`: the rules and what they find.
  - `Auditor`: runs everything and counts coverage and statistics.
  - `Report`, `Json` and `ConsoleReport`: the page data and the console summary.
  - In `test/`: `JavadocAuditTest`, and `Dump`, which prints the findings one per line as "File.java:line RULE [member] message" for `diff`.

## 2. Command line and settings

`java -jar target/javadoc-audit.jar <folders or files> [options]`. Several inputs are allowed. `.git`, `.svn`, `.hg`, `CVS`, `.idea`, `.gradle` and `node_modules` are skipped.

| Option | Meaning |
|---|---|
| `-o, --out <file>` | report file. Default: `<project>-javadoc-audit.html` in the (first) folder that is checked, so each report sits with its code |
| `--name <project>` | the project name in the report and its file name |
| `--open` | open the report in the browser |
| `--visibility <v>` | `public`, `protected` (default), `package` or `private`: which members must have javadoc |
| `--exclude <glob>` | leave out matching paths, e.g. `"**/test/**"`; repeatable |
| `--include-generated` | also check generated code |
| `--tags <a,b>` | the user's own tags, which are then not unknown. A trailing `*` allows a family: `ice.*` allows `@ice.owner` and `@ice.since.release` |
| `--disable <rules>` / `--enable <rules>` | turn rules off or back on, by name or by title, comma-separated |
| `--encoding <cs>` | read every file in this encoding |
| `--link <kind>` | where file links go: `file` (default), `vscode`, `idea`, or a template with `{path}` and `{line}` |
| `--threads <n>` | parser threads (default: the number of processors, at most 8) |
| `--config <file>` / `--no-config` | use this settings file, or none |
| `--rules` | list the rules with their explanations and exit |

- **Settings file.** `javadoc-audit.conf` is found in the current folder first, then in the first folder checked.
  - It holds the same options, one per line, without dashes. `#` starts a comment, and `=` or `:` may separate an option from its value.
  - The command line comes after the file, so it wins.
  - An error names the file line. A folder path in the file gets the message "folders go on the command line, not in the settings file".
- **Rule names.** Rules are matched by name, ignoring case and with spaces or dashes counting as `_`, or by title, with quotes stripped.
- **Settings in words.** The console and the report say what the settings change, for example "Turned off: Tags but no description and No package documentation", "Left out: **/test/**", "Allowed tags: @ice.*", "Generated code is checked too" or "All files read as …". They never say "Settings from <file>". When the settings change nothing, they say nothing.
- **Project name.** It is the nearest folder name that is not generic: src, source, sources, main, java, test, tests, code, trunk, head, master, workspace, repo, repos, repository, git, svn or checkout.
  - A folder under `branches` or `tags` gives `project-branch`, e.g. `shop-release-2`.
  - Several inputs are joined with " + ", at most 3 and then "+ N more".
  - In the file name, anything other than letters, digits and `._-` becomes `-`.
  - The project name leads the file name and the browser title, so reports of several projects are easy to tell apart.

## 3. Reading the code

- **Encoding.** Read UTF-8. When a file isn't valid UTF-8, read it as windows-1252 and report `NOT_UTF8` once for that file.
- **Two phases.** First every file is extracted, in parallel. Then the checks that need the whole code base run, using an index of all types.
- **Parsing.**
  - Parse in parallel batches, with a big thread stack: old code has very long string concatenations.
  - When javac gives up on a batch, redo its files one by one, so the others still count.
  - javac wraps the file objects, so match files by URI.
  - Keep javac's `<error>` names out of the checks.
- **Own comment lexer.** javac only keeps the doc comments it attaches. A small lexer of its own finds every comment and works out where it sits:
  - right before which declaration;
  - after the annotations;
  - inside a method body;
  - in the file header;
  - as a plain comment directly above a declaration, with no blank line between.
- **Generated code** is skipped, and `--include-generated` checks it anyway. It is recognised by:
  - "DO NOT EDIT";
  - "generated by" with a known tool (JAXB, JAX-WS, Axis, JavaCC, protobuf, EMF and others) in the comments before the first type;
  - a `@Generated` top-level type.
- **Statistics.** Count lines the way line counters do: a line with any code is a code line, a line with only a comment is a comment line, and a javadoc line is any line a javadoc touches. A final line break doesn't start a new line.
  - Count classes, interfaces, enums, records, annotation types, methods, constructors, fields and enum constants.
  - Anonymous classes are not counted, but their methods are. Generated files are not counted.
- **Coverage** is the share of API members (within `--visibility`) with a non-empty javadoc. Overrides are not counted.

## 4. The type index

- **Lookup.** Types are indexed by simple name, and the lookup respects imports. A type the file imports from outside the code base is never mixed up with a code-base type of the same name. A supertype written with its package counts as an import.
- **Overrides** are TRUE, FALSE or *unknown*.
  - Follow the superclasses and interfaces in the code base.
  - Add a list of well-known library types and their methods: `Object`, `Runnable`, `Comparable`, the collections, the I/O streams, the servlet and JSP tag API, Swing listeners and models, SAX handlers, EJB, JUnit, Spring and Struts.
  - When a supertype is outside the code base and not on the list, the answer is unknown. Then leave the method alone.
- **Members.** Know each type's members, including inherited ones, and whether that list is complete. A link is reported as broken only when the list is complete.
- **Exceptions** are checked, unchecked (`RuntimeException`, `Error` and their subclasses, from the code base or a list of well-known ones) or unknown.

## 5. The rules

34 rules in six groups. Each rule has a NAME, a group, a severity, a short title, and a `why` sentence that the report and `--rules` show.

| Group | Name | Sev. | Title | What it catches |
|---|---|---|---|---|
| Wrong or stale | PARAM_UNKNOWN | High | @param for a parameter that doesn't exist | renamed or removed; guess the new name |
| | PARAMS_STALE | Med | Parameter added without docs | some parameters documented, others not |
| | RETURN_ON_VOID | High | @return on a void method | |
| | CONTRADICTS | High | Description contradicts the method | void "Returns…", setter "Gets…", getter "Sets…" |
| | DESCRIBES_OTHER | Med | Describes another property or parameter | `getFirstName()` "Returns the last name" |
| | NAMES_OTHER_CLASS | Med | Names another class | class or constructor comment about another class of the code base |
| | THROWS_NOT_DECLARED | Med | @throws for an exception that isn't thrown | checked exception, not declared |
| | COPIED_DESCRIPTION | Med | Copied description | see section 7 |
| | BROKEN_LINK | Med | Link to a member that doesn't exist | `{@link #x}`, `@see` |
| | DUPLICATE_TAG | Med | Same tag twice | two `@param x`, two `@return` |
| Broken markup | MALFORMED | Med | Malformed javadoc | bare `<` or `&`, `List<String>` as text, unterminated `{@link`, `@link` without braces |
| | TAG_TYPO | Med | Misspelled tag | `@parm`, `@returns`, `@Param`: one edit from a known tag |
| | UNKNOWN_TAG | Low | Unknown tag | XDoclet tags, annotations at a line start in example code |
| | HTML_OUTDATED | Low | Outdated HTML | `<p/>`, `<br/>`, `<tt>`, `<center>`, `<font>` |
| | HTML_UNBALANCED | Low | Unclosed or stray HTML tag | `<b>`, `<pre>` |
| | INHERITDOC_MISUSE | Low | {@inheritDoc} with nothing to inherit | constructors, static methods, fields, methods that override nothing |
| Empty and placeholder | PLACEHOLDER | Med | IDE template text | Eclipse, NetBeans, JBuilder, VisualAge, Jalopy, IntelliJ, `TODO Auto-generated method stub`, `Description of the Method`, `${user}`, `@author Administrator` |
| | EMPTY_JAVADOC | Med | Empty javadoc | `/** */`; counts as missing in coverage |
| | TRIVIAL | Low | Only repeats the name | "Process order." on `processOrder`; not for getters, setters and fields |
| | EMPTY_TAG | Low | Tags without text | |
| | TODO | Low | TODO in javadoc | including `@todo`, `@TODO:`, `@fixme` |
| Missing | MISSING_JAVADOC | Low | No javadoc | API within `--visibility`; overrides left out |
| | NO_DESCRIPTION | Low | Tags but no description | |
| | MISSING_PARAM | Low | No @param | described, but no parameter is |
| | MISSING_RETURN | Low | No @return | not when the description starts with "Returns" or "Gets" |
| | MISSING_THROWS | Low | No @throws | declared but not documented |
| | DEPRECATION | Low | Deprecated without explanation | `@Deprecated` without `@deprecated`, or the other way round |
| | MISSING_PACKAGE_DOC | Low | No package documentation | neither a `package-info.java` with javadoc nor a `package.html` |
| Misplaced | JAVADOC_IGNORED | Med | Javadoc that javadoc ignores | `/**` after the annotations; two `/**` in a row |
| | NOT_JAVADOC | Med | Plain comment where javadoc belongs | `/* */` or `//` right above undocumented API |
| | STRAY_JAVADOC | Low | /** used for an ordinary comment | in a method body, as a file header, before nothing |
| Housekeeping | SUMMARY_CUT | Low | Summary cut short | "e.g. ", "i.e. ", "f.eks. " end javadoc's first sentence |
| | SUMMARY_LONG | Low | No period ends the summary | a whole paragraph becomes the summary |
| | COMMENTED_OUT_CODE | Low | Commented-out code | |
| | VCS_KEYWORD | Low | CVS/SVN keyword | `$Id$`, `$Revision$`, `$Log$`; once per file |
| | CHANGE_LOG | Low | Change history in a comment | lines starting with a date: 12.03.2001, 2001-03-12, 12/3/01, 12-mar-2001 |
| | MOJIBAKE | Med | Garbled characters | "Ã¸" for "ø", the replacement character, æøå lost to "?" |
| | NOT_UTF8 | Low | File isn't UTF-8 | |
| | PARSE_ERROR | Low | File doesn't parse | e.g. `enum` as a name in pre-Java-5 code; keep checking the rest |

Group explanations:
- Wrong or stale: "The comment says something the code doesn't do: copy-paste, or a change that never reached the comment."
- Broken markup: "Javadoc (JDK 8 and later) rejects these, or the text renders wrongly."
- Empty and placeholder: "Looks documented, but says nothing."
- Missing: "API without documentation."
- Misplaced: "Documentation javadoc never sees, or javadoc syntax used for ordinary comments."
- Housekeeping: "Old habits and leftovers."

## 6. Reading the text: the guards

These guards keep the heuristics honest. Each one came from a false alarm on real code.

- **Words of a name.** Split camelCase, underscores and digits. Use a crude stem ("names" matches "name", "entries" matches "entry"). Keep lists of stop words and generic words. Ignore naming prefixes: `m_`, `_`, `fX`, `mX`, `myX`, `theX`, `aX`, `pX`, `s_`, `g_`.
- **When a text mentions a name**, it matches in any of these ways:
  - the same word or stem;
  - a prefix;
  - an abbreviation with the same first letter and the rest in order: `ctl`/control, `msg`/message;
  - initials: `ttl`/timeToLive;
  - the text glued together: "the arc width" contains `arcwidth`.

  The loose form (a long common prefix, as in "rotation" and "rotated") is used only for DESCRIBES_OTHER.
- **DESCRIBES_OTHER** compares the start of the description with the names of the sibling fields, getters and parameters. It skips lead words such as "Returns the value of the". It reports only when the text doesn't also mention the member's own name. Then it is *not* a finding when:
  - **the context explains the words**: the words of the class name and its enclosing classes, the member's type and, for a `@param`, the method name, the return type and the parameter's type. "Returns all the buttons that are participating in this group" on `ButtonGroup.getElements()` is fine. So is "the command XML DOM" on an `Element` parameter of a method that returns a `CommandParser`. Not great, but not misleading.
  - the sibling owns or names what is described: "the model's extent", "the MONTH field";
  - a constant written as code is a reference: "Used for WHEN_FOCUSED bindings";
  - it is a kind of the sibling (`arcWidth` described as "the width of the arc"), or an abbreviation of it (`getTTL` "the time-to-live", `g` "the Graphics");
  - singular and plural are the same subject (`rangeAxes` and `rangeAxis`);
  - the sibling's name says where, not what (`getFirst()`, `hasNext()`, `head`), or is too short to tell (`ios`, `g`, `out`);
  - the sibling comes after a word that starts a clause ("the object that will perform the action");
  - the parameter is named by its type ("@param listener the Runnable whose run() …");
  - constants are values of another property: "Value of the MONTH field indicating August";
  - a single generic word is a match only for fields.
- **CONTRADICTS** has exceptions. "Gets called by Hibernate" is not a getter. "Returns the stream pointer to its previous position" returns nothing to the caller. A void method may "return" through an array or collection parameter that it fills.
- **NAMES_OTHER_CLASS.** "HashMap.Node subclass", "Foo.bar() calls this" and "KeyGenerator implementation for TLS master secrets" (on `TlsMasterSecretGenerator`) are not about another class. A name followed by a kind of it is not another subject.
- **PARAM_UNKNOWN** guesses the new name. It uses an edit distance where swapping two neighbouring letters counts as one edit ("praam" is 1 from "param"), plus shortened or lengthened names (`custId`/`customerId`).
- **Tags.** These count as known:
  - standard tags newer than the JDK that runs the tool, such as `@snippet` and `@spec` on JDK 17;
  - the JDK's own tags: `@apiNote`, `@implSpec`, `@implNote`, `@jls`, `@jvms`;
  - `@noinspection`;
  - anything allowed by `--tags`.

  An annotation at the start of a line inside `<pre>` splits the comment, and the unknown-tag finding says why. A malformed comment may have swallowed tags, so don't report missing tags in it.
- **COMMENTED_OUT_CODE** looks at runs of `//` lines and `/* */` blocks where at least half the lines look like Java. Prose that happens to end in ";" is not code.
- **MOJIBAKE.** A question in prose ("why?now") or a ternary is not a lost "æ".
- **Speed.** Try each placeholder regex only when the lower-case text contains a cheap hint string, because regexes are slow on a big code base.

## 7. Copied descriptions

- **Comparing.** Compare descriptions word for word across the whole code base. Lower-case them, drop punctuation and `{@inheritDoc}`, and keep operators, so "(this + val)" and "(this - val)" stay apart.
- **What is compared.** Only texts of at least 5 words. Constructors, local classes, logger fields and generated files are left out.
- **Members that may share a text** count as one identity (union-find):
  - one property (`getName`, `setName`, `name`);
  - overloads;
  - one name inside the other, of at least 4 letters (`getIV`, `engineGetIV`);
  - long names a few letters apart (length 8 or more, distance at most a sixth of the length);
  - initials (`getTTL`, `getTimeToLive`);
  - after naming prefixes are dropped (`m_label`, `fLabel`, `label`).

  Constants of one class that share the first word of their names are a family described once, on purpose.
- **The original.** A text *fits* a member when it mentions every telling word of its name. One-letter words count, so `getX` and `getY` are told apart. When the text fits exactly one identity, that one is the original, and only the others are reported: "Same description as X, which it fits: copied without adapting?"
- **In one file**, every copy is reported. More than 8 members with one text is boilerplate: report it once, with the full list.
- **Across files**, a copy is reported only when the text fits the other member's name and not its own (`getClose()` "Returns the y-value", copied from `getY()`).
- **Parallel classes are left alone.** Two files that share 2 or more descriptions do the same job in different contexts, and copied on purpose. A text found in more than 30 files is boilerplate and doesn't count toward that.
- **Clusters.** Keep the shared texts as clusters for the report.

## 8. The report page

- **One file.** `page.html` has the placeholders `{{TITLE}}`, `{{PROJECT}}`, the CSS, the JS and the data. Replace the title and the project first.
  - The data is JSON in `<script type="application/json">`, with `<` written as `<` and U+2028/2029 escaped, so no text can break out.
  - There are no external resources, so the page works from disk and offline.
  - The page follows the light or dark setting.
- **Heading.** The title is "<project> · Javadoc audit". The `<h1>` is the project name, with "Javadoc audit" muted after it. Below it are the checked folders and the date, then the settings in words.
- **Tiles.** Code lines (with the number of files, syntax errors and files that aren't UTF-8), API documented (with a meter), and the High, Medium and Low counts. Clicking a severity filters on it.
- **Project card.** Packages, files, code, comment, javadoc and blank lines, classes, interfaces, enums (with their constants), records, annotation types, methods (per class), constructors and fields. Enums, records and annotation types appear only when there are any. A note says how many generated files were left out.
- **Rules.** Every rule, grouped, with its count and its NAME in small monospace. Rules that are off are greyed out, sorted last and marked "off". The tooltip says how to turn a rule off. Clicking a rule filters on it.
- **Packages.** Files, code lines, API, coverage and findings per severity. The table is sortable and filterable, and clicking a package filters on it.
- **Copied descriptions.** The texts on the most members.
- **Findings.**
  - Filters: severity chips (remembered in `localStorage`, inside try/catch), group, rule, package and a text search.
  - A row opens to show the comment (indentation fixed) and the declaration, at most 24 lines or 2400 characters, plus the `why` and the rule name.
  - Location links follow `--link`.
  - The data is kept compact: files and snippets are stored once in tables, and each finding is an array.

## 9. The console

- **Summary.**
  - "Checked <project>: N files, N packages, N generated files left out, … in X s".
  - "Lines: N code, N comment (N in javadoc), N blank".
  - "Declared: N classes, N interfaces, …, N methods, N constructors, N fields".
- **Rule table.** Category rows with counts, then a row per rule: severity, title, NAME and count.
- **Closing lines.** The settings in words, then 'Turn a rule off with --disable NAME, or with a line "disable NAME" in javadoc-audit.conf', then "Report: <path>".

## 10. Tests and the sample

- **Harness.** Plain Java: `check(condition, message)`, printing "FAILED: …" lines and "N checks passed, M failed".
- **Settings in tests.** Tests write their code into temp folders. They parse settings with an empty "current folder", so a real `javadoc-audit.conf` where they run never counts.
- **Sample.** `samples/legacy-shop` is made-up legacy code with at least one planted finding for every rule, and a generated file. The `sample` test lists exactly which rule hits which member. Its `util` package is well documented and must get no findings.
- **Groups.**
  - lexer, words, excludes, settings (with the `ice.*` wildcard), settings file, project name and report path, line counts (including CRLF and empty files), statistics;
  - JSON safe in a script tag, the sample, the sample's report page, encodings;
  - visibility and overrides (including an imported type with the same name as a code-base type);
  - no false alarms: good comments, with `@ice.*` tags allowed, give zero findings;
  - copied descriptions: `getX`/`getY`, parallel classes, a lone cross-file copy;
  - wrong descriptions.
- **Guards are proven.** Every guard from section 6 or 7 gets a test case that fails without the guard.
- **No company code.** Never put the company's code, class names or comment texts in tests, samples or docs. Use made-up code of the same shape.

## 11. Proving it on real code

Before calling it done, run it on old, real code that isn't the company's:
- the JDK sources (`lib/src.zip`);
- the sources jars from Maven Central of axis 1.4, commons-collections 3.2.2, hibernate-core 3.6.10.Final, jfreechart 1.0.19, log4j 1.2.17 and struts-core 1.3.10.

Read a sample of every rule's findings. Use `Dump` and `diff` to compare runs before and after each change.

- **It must find** real copy-paste bugs, such as:
  - Hibernate's `BulkAccessor.getGetters()` "Returns the setter names of properties." and `getSetters()` "Returns the getter names";
  - JFreeChart's `RectangleConstraint.getHeightRange()` "Returns the width range.";
  - `ContourPlot.setRangeCrosshairValue()` "Sets the domain crosshair value.";
  - `AbstractCategoryItemRenderer.baseItemURLGenerator` "The base item label generator.".
- **It must not report**:
  - `ButtonGroup.getElements()` "Returns all the buttons that are participating in this group";
  - `MultipleGradientPaint.fractions` "Gradient keyframe values in the range 0 to 1.";
  - `XYShapeAnnotation`'s `@param outlinePaint` "the shape color".

## 12. Documentation

- **README.md**, in short plain sentences:
  - what it is and why;
  - build and run (Maven and the scripts), the options table, and turning rules off with a sample settings file;
  - what it finds, by group;
  - how it works: reading, parsing, the type index, copied descriptions, reading the text, generated code, coverage, the parser version;
  - the page;
  - the project layout.
- **CLAUDE.md**, for the next agent:
  - build and test commands, the layout and conventions;
  - the steps for a false alarm: the smallest guard, a made-up test that fails without it, then the regression corpus before and after;
  - the user's rulings so far: parallel classes, context, company tags allowed through the settings file, settings described in words, the project name in the file name and title, reports in the checked folder;
  - which local files stay out of git.
