# JavadocAudit

Standalone Java tool (Java 17+, no dependencies). It reads every `.java` file in a folder and writes one self-contained HTML report of the comments that are wrong, broken, empty, missing or misplaced. It is aimed at old code bases that many people have worked on, where descriptions were copied without being adapted, methods changed and their comments didn't, and IDE templates were never filled in. It prints a summary on the console too.

It only parses the code; nothing is compiled. So it needs no class path, no build and no dependencies, and code that doesn't compile is fine. It uses the parser that comes with the JDK, so it must be run with a **JDK** (17 or later), not a JRE.

## Build and run

Build the jar with Maven, `mvn package`. Without Maven, use `build.bat` (Windows) or `build.sh`; they need only a JDK 17+ on the path. Either way the jar is `target/javadoc-audit.jar`:

```
java -jar target\javadoc-audit.jar C:\path\to\sources --open
```

The report is written to `<project>-javadoc-audit.html` in the folder that is checked (the first one, if you give several), unless you pass `-o`. So each project's report sits with its code, and nothing collects in the tool's folder. The browser title and the page heading start with the project name too, so reports of several projects are easy to tell apart.

The project name comes from the path: it is the nearest folder name that isn't `src`, `main`, `java`, `trunk`, `sources` or the like. For example:
- `C:\work\shop\src\main\java` is `shop`;
- `C:\svn\shop\branches\release-2` is `shop-release-2`.

`--name` sets it yourself. `mvn test`, or `test.bat` / `test.sh` without Maven, compile and run the tests. To see a report, run it on `samples/legacy-shop`, a small made-up code base with every kind of problem planted in it: `java -jar target/javadoc-audit.jar samples/legacy-shop --no-config --open` writes `samples/legacy-shop/legacy-shop-javadoc-audit.html`. Its `util` package is the well-documented part and gets no findings.

| Option | Meaning |
|---|---|
| `-o, --out <file>` | report file (default: `<project>-javadoc-audit.html` in the folder that is checked) |
| `--name <project>` | the project's name in the report and its file name (default: taken from the path) |
| `--open` | open the report in the browser |
| `--visibility <v>` | `public`, `protected` (default), `package` or `private`: which members must have javadoc |
| `--exclude <glob>` | leave out matching paths, e.g. `"**/test/**"` (can be given several times) |
| `--include-generated` | also check generated code (skipped by default) |
| `--tags <a,b>` | your own javadoc tags, which are then not reported as unknown, e.g. `todo,ejb.bean`. A trailing `*` allows a whole family: `ice.*` allows `@ice.owner`, `@ice.since.release` and so on |
| `--disable <rules>` | turn rules off, by name or title, comma-separated: `NO_DESCRIPTION,COMMENTED_OUT_CODE` or `"Tags but no description"` |
| `--enable <rules>` | turn rules back on that the settings file turns off |
| `--encoding <cs>` | read every file in this encoding (default: UTF-8, falling back to windows-1252 per file) |
| `--link <kind>` | where the file links in the report go: `file` (default), `vscode`, `idea`, or a template with `{path}` and `{line}` |
| `--threads <n>` | parser threads (default: the number of processors, at most 8) |
| `--config <file>` | settings file to use (see below) |
| `--no-config` | don't read a settings file |
| `--rules` | list the rules with their explanations and exit |

You can pass several folders, or single files. `.git`, `.svn`, `CVS` and similar folders are skipped.

On a large code base, a good way in is: read the **High** findings first, then **Wrong or stale**. `--disable MISSING_JAVADOC,MISSING_PARAM,MISSING_RETURN,MISSING_THROWS` hides the "missing" rules while you clean up what is wrong. `--exclude "**/test/**"` leaves the tests out.

### Turning rules off

You can turn off a rule you allow for now in two places:

- on the command line, with `--disable`;
- in a settings file, `javadoc-audit.conf`, so it stays off on every run.

The tool looks for the settings file in the current folder first, then in the folder it checks. `--config <file>` names another settings file. The file holds the same options as the command line, one per line, without the dashes:

```
# Allowed for now
disable Tags but no description
disable MISSING_PACKAGE_DOC
exclude **/test/**
tags ejb.bean, todo, ice.*
```

A rule can be given by its name or by the title the report shows. A rule's name stands next to its title on the console and in the report. `--rules` lists them all.

Options on the command line come after the file, so they win. `--enable NO_DESCRIPTION` shows that rule again for one run, and `--no-config` ignores the file.

After a run, the console says in words what the settings changed, for example "Turned off: Tags but no description and No package documentation" or "Left out: **/test/**". The report says the same under its heading, and lists the rules that are off, greyed out, so whoever reads it knows what wasn't checked. A rule that is off produces no findings and isn't counted. Coverage doesn't change, because it only depends on whether a member has javadoc.

## What it finds

There are 34 rules in six groups. `--rules` lists them all, and the report explains each one.

- **Wrong or stale** (the most useful). This group covers several things:
  - A comment copied from a neighbour and never adapted, such as `getLastName()` "Returns the first name", `@param target` "the source file", or `CustomerService` "OrderService handles the orders".
  - The same description, word for word, on members with different names: in one class, or copied from another class without being adapted.
  - `@param` for a parameter that was renamed. The report guesses the new name.
  - Parameters added without documentation, and `@return` on a void method.
  - A void method that "Returns…", a setter that "Gets…".
  - `@throws` a checked exception the method doesn't declare.
  - `{@link}` and `@see` pointing at members that no longer exist.
- **Broken markup.** This is what javadoc on JDK 8 and later rejects or renders wrongly: a bare `<` or `&`, generics written as text, `@link` without braces, misspelled tags (`@parm`, `@returns`), unknown tags (old XDoclet tags), HTML that HTML5 doesn't allow (`<p/>`, `<tt>`), unclosed `<b>` or `<pre>`, and `{@inheritDoc}` where there is nothing to inherit.
- **Empty and placeholder.** This covers IDE and template text nobody replaced:
  - Eclipse, NetBeans, JBuilder, VisualAge, Jalopy and IntelliJ templates.
  - `TODO Auto-generated method stub`, `Description of the Method`, `${user}`, `@author Administrator`.
  - Empty `/** */`, comments that only repeat the name ("Process order." on `processOrder`), tags without text, and TODOs in javadoc.
- **Missing.** Public and protected API without javadoc (see `--visibility`), `@param`/`@return`/`@throws` left out, `@Deprecated` without saying why, and packages without `package-info.java`. Methods that override something are not reported, because they inherit their documentation.
- **Misplaced.** Javadoc that javadoc never sees: written after the annotations, two `/**` in a row, or a description in a `//` or `/* */` comment right above a public method. It also flags `/**` used for ordinary comments inside methods.
- **Housekeeping.** This covers several leftovers:
  - Commented-out code.
  - `$Id$` and `$Log$` keywords, and change logs kept in comments.
  - Summaries that javadoc cuts off at "e.g. " or "i.e. ".
  - Garbled characters ("Ã¸" for "ø", "N?gle"), files that aren't UTF-8, and files that don't parse.

## How it works

- **Reading.** Each file is read as UTF-8. If it isn't valid UTF-8, it is read as windows-1252 and reported once as `NOT_UTF8`.
- **Parsing.** javac's parser (`com.sun.source`) parses the files in parallel. The parser gives the declarations and the structure of each doc comment: tags, links, HTML and syntax errors. A small lexer of its own finds every comment, including the ones javac ignores, and works out where each one sits: before which declaration, after the annotations, inside a method body, or in the file header.
- **Type index.** All the types of the code base are indexed by name. With that index the tool decides:
  - whether a method overrides something, following superclasses and interfaces in the code base plus a list of well-known library interfaces such as `Runnable`, the collections, the servlet API, Swing listeners, EJB and JUnit;
  - whether a link points at a real member;
  - whether an exception is checked.

  When a supertype isn't in the code base and isn't on the list, the tool can't tell, and leaves the method alone. A type the file imports from elsewhere isn't mixed up with a type of the code base that has the same name.
- **Copied descriptions.** Descriptions are compared word for word across the whole code base, with case and punctuation ignored and operators kept.
  - Members that belong together may share a text: `getName`, `setName` and `name`; overloads; `getTTL` and `getTimeToLive`; constants of one group. Naming prefixes are ignored, so `m_label`, `fLabel` and `label` count as one name.
  - When the text fits the name of only one of the members, that one is taken to be the original and only the others are reported.
  - **In one class** (one file), every copy is reported. A text on more than 8 members of a class is boilerplate and gets one finding with the full list.
  - **Across files**, a copy is reported only when the text fits the other member's name and not its own. An example is `getClose()` with "Returns the y-value", copied from `getY()`.
  - **Parallel classes are left alone.** Two files that share two or more descriptions are taken to be classes that do the same job in different contexts, with the descriptions copied on purpose. An example is `ReportFile.m_rollover` and `ReportMail.m_reportDateFormat`, both "The date format appended to the report file".
- **Reading the text.** A comment that "describes another property" is found by comparing the start of the text with the names of the other fields, getters and parameters. The finding is only made when the text doesn't also mention the member's own name, its abbreviations or acronyms. Words that the context explains are not counted as another subject either: the class name, the member's type and, for a parameter, the method name, the return type and the parameter's type. "Returns all the buttons that are participating in this group" on `ButtonGroup.getElements()` is fine, and so is "the command XML DOM" on an `Element` parameter of a method that returns a command parser. These rules are heuristics, tuned on the JDK sources and on old versions of Axis, Hibernate, Struts, Log4j, JFreeChart and Commons Collections. They still find real copy-paste bugs there, with few false alarms.
- **Generated code** is skipped. It is recognised by "DO NOT EDIT" headers, "generated by" with a known tool (JAXB, JAX-WS, Axis, JavaCC and others), or `@Generated`. Use `--include-generated` to check it anyway.
- **Coverage** in the report is the share of API members (within `--visibility`) that have a non-empty javadoc. Overrides are not counted.
- **Parser version.** The parser is the one of the JDK that runs the tool. Pre-Java-5 code that uses `enum` as a name is reported as a parse error, and the rest of that file is still checked as far as possible. Javadoc syntax newer than the running JDK can show up as malformed.

## The page

- **Tiles.** Code lines and files, API documented (with a meter), and the number of High, Medium and Low findings. Click a severity to show only its findings.
- **Project.** This card counts:
  - packages and files;
  - code, comment, javadoc and blank lines;
  - classes, interfaces, enums, records and annotation types;
  - methods, constructors and fields.

  Generated code is left out. A line with any code counts as a code line, and a line with only a comment as a comment line, as line counters usually do. Anonymous classes aren't counted as classes, but their methods count as methods.
- **Rules.** Every rule with its count and name, grouped. Rules that are off are listed greyed out. Click a rule to show only its findings.
- **Packages.** Files, code lines, API, coverage and findings per package. It is sortable and filterable; click a package to filter on it.
- **Copied descriptions.** The texts that appear on the most members.
- **Findings.** These are filtered by severity, group, rule and package, plus a free-text search. Click a row to see the comment and the declaration, and why the rule matters. The location links open the file (see `--link`).
- The page follows the light or dark setting. The severity filter is remembered in the browser.

## Project layout

```
pom.xml                                Maven build: no dependencies, packages straight under src/ and test/
PROMPT.md                              a prompt that builds this tool from scratch
CLAUDE.md                              notes for Claude Code: conventions, false alarms, the user's rulings
src/com/icesolutions/tools/javadocaudit/
  Main, Settings                       command line, finding the files
  SourceText, CommentLexer, Comment    reading a file, finding every comment
  Extractor, DocExtractor              javac's parser: declarations and doc comments
  SourceFile, Decl, Doc                what is read
  Index                                types by name, overrides, members, exceptions
  DocChecks                            the rules on each declaration's javadoc
  CommentChecks, CodeInComments        misplaced javadoc, commented-out code, VCS keywords
  CopyPaste                            the same description on different members
  Patterns, Words                      template texts, TODO, mojibake; word helpers
  Rule, Finding, Findings              the rules and what they find
  Auditor                              runs everything, counts coverage
  Report, Json, ConsoleReport          the page data and the console summary
src/com/icesolutions/tools/javadocaudit/report/
  page.html, page.css, report.js       the report page, read as resources next to the classes
test/com/icesolutions/tools/javadocaudit/
  JavadocAuditTest                     lexer, words, options, encodings, false-alarm guards, the sample end to end
  Dump                                 the findings one per line, to compare two versions of the rules with diff
samples/legacy-shop/                   made-up legacy code with planted problems (util/ is clean)
```
