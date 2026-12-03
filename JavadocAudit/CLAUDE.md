# JavadocAudit

A Java tool that reads every `.java` file in a folder and writes one self-contained HTML report of javadoc that is wrong, copied, broken, empty, missing or misplaced. It is built for a large company code base with 25 years of history. `README.md` is the user documentation (options, rules, how it works, project layout): read it before changing behaviour, and keep it up to date with every change. `PROMPT.md` is a prompt that builds the whole tool from scratch. Keep it in step too: a new rule, guard, option or ruling of the user goes into it.

## Build and test

No dependencies, not even for the tests. It needs a JDK 17 or later at runtime too, because it uses javac's parser.

- **Layout.** The package is `com.icesolutions.tools.javadocaudit`. It starts directly in `src/` and `test/`, with no `main/java`. The report page (`page.html`, `page.css`, `report.js`) sits in `src/.../report/` next to the classes and is read as a resource. `pom.xml` sets these folders.
- **Maven.** `mvn package` compiles, runs the tests and builds `target/javadoc-audit.jar`. The tests are plain Java: Surefire runs the public `testAll()` of `JavadocAuditTest`, without JUnit.
- **Without Maven.** `build.bat` / `build.sh` build the same `target/javadoc-audit.jar`. `test.bat` / `test.sh` run `JavadocAuditTest.main`. Keep the scripts and the pom in step.
- The tests print "N checks passed, M failed" and run from the project folder, where the sample is.
- Everything compiles with `--release 17`: no language features or APIs newer than Java 17.
- `java -jar target/javadoc-audit.jar samples/legacy-shop --no-config --open` shows the report of the made-up sample. It is written into `samples/legacy-shop` and is git-ignored.

## Conventions

- **Tests.** The tests are plain Java: `check(condition, message)`, no framework. Every change gets a check. Tests write their code into temp folders. They parse settings with an empty "current folder", so a `javadoc-audit.conf` where they run doesn't count.
- **The sample.** `samples/legacy-shop` has every kind of problem planted in it, and the `sample` test lists exactly what it must find. Its `util` package must stay without findings. When a rule changes what the sample gets, change the sample or the list on purpose, never to make the test pass.
- **Rules.** A rule is an entry in `Rule` (name, category, severity, title and a `why` sentence). The checks are in `DocChecks`, `CommentChecks`, `CodeInComments` and `CopyPaste`. The console, the report, `--rules` and `--disable` pick a new rule up by themselves.
- **Settings.** Every option works on the command line and as a line without dashes in `javadoc-audit.conf`. The command line wins. The console and the report say in words what the settings change ("Turned off: X and Y", "Allowed tags: @ice.*"). They never say "Settings from <file>", and say nothing when the settings change nothing.
- **Reports.** The report is one HTML file with no external resources, so it works from disk and offline: `page.html` with the CSS, the script and the data (JSON) put in. The default name is `<project>-javadoc-audit.html`, in the (first) folder that is checked. The project name leads the file name and the browser title, so reports of several projects are easy to tell apart.
- **Writing.** The README and the messages use short, plain sentences. A message says what is wrong and quotes the text.

## False alarms

The user runs the tool on the company code and reports false alarms, usually with a screenshot. Every false alarm costs trust in the report, but missed copy-paste errors matter too. For each one:

1. Find the smallest guard that tells the case apart.
2. Add a test case with **made-up code of the same shape**. Never use the company's code, class names or comment texts in tests, samples, the README or this file, because this repository is on GitHub.
3. Check that the new test fails without the guard.
4. Run the regression corpus before and after the change, and check that the real findings remain.

The user's rulings so far:

- **Copied descriptions.** The same description on members of two parallel classes (the same job in different contexts) is not an error. Copy-paste errors across files still matter: a cross-file copy is reported when the text fits the other member's name and not its own. File pairs that share two or more descriptions are taken to be parallel.
- **Context.** A description that names something else is fine when the context explains it: the class name, the member's type and, for a `@param`, the method name, the return type and the parameter's type. "Not great, but not misleading" is not reported.
- **Company tags.** `@ice.*` tags are company documentation. They are allowed with `tags ice.*` in the settings file, not built into the tool.

## Regression corpus

The rules were tuned on code that is old and real, but not the company's:
- the JDK sources (`lib/src.zip` of a JDK);
- the sources jars from Maven Central of axis 1.4, commons-collections 3.2.2, hibernate-core 3.6.10.Final, jfreechart 1.0.19, log4j 1.2.17 and struts-core 1.3.10.

Keep them outside the repository. `Dump` (in the test sources) prints the findings one per line, for `diff` and `grep`:

```
mvn -q test-compile
java -cp target/classes:target/test-classes com.icesolutions.tools.javadocaudit.Dump <sources folder> --no-config > after.txt
```

On Windows the class path separator is `;`.

Run it on the code before and after a change, and read every finding that appears or disappears.

## Local files that stay out of git

- `javadoc-audit.conf` in this folder is the user's own settings file. It is read when the tool runs from here, and it is git-ignored. Don't change it without asking.
- Reports (`*-javadoc-audit.html`) and `target/` are git-ignored. Reports of the company code name its classes: never publish them or copy them anywhere.
