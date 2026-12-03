# Prompt: build an analyser for a log

Fill in the blocks under Inputs and give the whole text to the agent. Section 7 describes the common kinds of logs; the agent decides which apply.

---

Build a standalone tool that reads a folder of the logs described below and writes one self-contained HTML report, plus the same summary as plain text on the console. The owner uses it in a loop: find a problem, fix it, then check that the fix worked. Every conclusion it shows must be true for the data as it really is. An honest "not known" is better than a guess.

## 1. Understand the data before writing checks
- **What kind of log it is.** Say which kinds in section 7 the log is; one log can mix them. Say how a record is recognised: a line, a block over several lines (a stack trace), an XML element, a JSON object or a CSV row. Recognise files by their content, not by their name: other logs can share the extension.
- **What one record is.** Say what one record holds, and which items it covers and how they nest (process → thread, site → table, request → call). Say which values add up across items and which don't. Sizes and counts add up; averages and maximums don't.
- **A data dictionary.** For every field, say what it measures and in which unit. Say what kind of value it is:
  - a level (the value at one moment);
  - a counter that only grows (since the start, or since the last record);
  - an event (one thing happened, maybe with how long it took);
  - a sample of what was going on;
  - a maximum since the start;
  - a value worked out from others (an average is total ÷ count);
  - an identifier that ties records together (request, session, job, trace).

  Also say whether it is exact or sampled, and whether it can be stale, an upper bound or reset.
- **Check that the names mean what they say.** Check against a real system where you can. In the tools this prompt comes from:
  - a "total" counted *started* requests;
  - a "process load" was the whole machine's load;
  - an "after GC" value could be hours old between certain GCs;
  - a load time had no stated unit.
- **How the log is written, and how complete it is.** Find:
  - the interval between records, or what triggers one;
  - what marks a restart of whatever writes it;
  - whether every event is in the log, or only some: log levels, sampling, rate limits, buffers lost in a crash, files rotated away;
  - which parts can be missing;
  - whether a file is appended to, so its last record can be cut off;
  - whether records can appear twice or out of order, for example in a copied file or from several writers.
- **Ask before you build.** Show the data dictionary, the kinds from section 7, the checks you plan and your open questions, each with your best guess. Ask the owner the questions whose answer changes a result. Record the rest in the README as assumptions.

## 2. Rules for every conclusion
- **Use each value for what it is.** A counter gives an amount over an interval. A level gives the state at one moment. A sample shows *where* something is, never how often it happened or how long it took. Never add up levels over time, or average a counter.
- **Measured beats estimated.** When a counter or complete events measure something, use them for the size, and use samples only to split it. Little's law (in progress = rate × time) connects the two. Counting events gives exact numbers only when every event is in the log.
- **Unknown is not zero.** A missing field, item or record leaves a gap, not a 0.
  - Count amounts from the last record that had them.
  - A total over items is made only from records that hold every item. A record with parts missing keeps its items' own points but is left out of totals and stacked charts.
- **Only facts name a cause.** Something that merely happened at the same time is not a cause. Why something ended or failed is "not known" unless something in the data, or a note from the owner, says so. When the tool suggests a reason, it says it is a possibility.
- **Not found is not gone.** A problem is only absent from a period that could have shown it: long enough, under similar load, and with the fields the check needs. A problem that has come and gone before is settled only when it has stayed away longer than it ever did before, and in at least three such periods.
- **Compare like with like.** Compare per unit of work, not totals: errors per request, time per request, milliseconds per MB, bytes per object. Compare numbers that follow the load only between periods with similar load. Patterns that repeat, such as the time of day, the weekday or a nightly batch, are not growth. Compare the same point in the cycle, or fit over whole cycles.
- **Durations have a tail.** Report percentiles and the longest, not only the mean.
- **Trends.**
  - A trend is a robust fit over a stated window, such as the median of the slopes between pairs of points. It starts after the last sudden change. It needs a minimum number of points over a minimum span.
  - A sudden change and a slow drift are different findings.
  - A projection states the rate and window it uses. It becomes a deadline only against a known limit.
- **Chance is not a finding.** Require enough samples or events. Report a change only when it is clearly larger than the noise of its own series, and show how certain it is. Test every rule on data where nothing is wrong.
- **Time.** Measure intervals with the source's own uptime when it has one, because clocks get set. Show a date without a time zone exactly as it was logged, and allow for clock changes. A writer can stand still. Sources can overlap, for example several processes, servers or installations writing to one folder: keep them apart.
- **Privacy.** Names of people and customers, addresses, tokens and query strings can be masked with one option, so a report can be shared. The owner says which is the default. Raw logs never go into tests or documents.

## 3. Structure
- No dependencies beyond the standard library of the language named under Inputs. Stream every file, reduce it to compact series, counters and tallies, and keep memory flat however big the logs get. Cap every tally by key, and count what falls outside the cap.
- Write each check as its own unit, with one call per record and one at the end of a run or file. Checks that compare runs, periods or items come after all records. A check declares the fields it needs.
- A finding has:
  - a severity and a title;
  - labelled facts;
  - one next step;
  - what it costs (share of the time, the requests, the size or the load time);
  - a rate, to tell whether it is getting worse;
  - how certain it is;
  - when it was seen;
  - a deadline when something will happen if nothing is done, against a known limit;
  - a subject (an endpoint, a table, an error signature, a job, a lock), so the same problem is recognised later;
  - "is an effect of" another finding, only when it measured that link.
- Decide the summary in code; the page and the console only show it.

## 4. The report
- **Summary first.** A verdict (action needed, attention, healthy, too early to tell, not enough data) with what it rests on. When it is too early, say from when it will be known.
  - Below the verdict comes one row per *open* problem with its next step. Order the rows by severity, then urgency, then cost, then whether it is getting worse.
  - After that come problems that are not settled yet, and what the owner's notes explain.
- **Then the detail.** All data on one time axis, and a way down from the total to each run, item or group. With many items or groups:
  - show the largest few and the rest together;
  - put them in tables that can be sorted and filtered;
  - offer a choice of period.

  Rows in tables behind a finding are marked.
- Every number says what it covers and in which unit. Small values keep their digits. Arrows only appear when a difference is large enough to matter.
- The page follows the light or dark setting and works at phone width.

## 5. Tests and checks
- Write a generator of synthetic logs. Give it a switch for everything that can go wrong. Give it one for every normal pattern that must not be reported too, such as quiet periods, load ramps, nightly batches, weekly rhythms, planned clean-ups, restarts for an update, short histories, records cut off, copied files, records out of order and clock changes.
- Write tests in two groups: "must not be green" (real problems) and "must be green" (the normal patterns).
- Record real behaviour where you can (for example from a real runtime), and keep it as test data.
- Break each rule on purpose, one at a time, and check that a test fails.
- Load every report page in a browser: light, dark and phone width, without errors.
- Run the tool on the real sample, and check a few of its numbers by hand.

## 6. What stays after the build
- A README with how the files are read, the data dictionary, every assumption, and what each check reports and from which threshold.
- `TODO-features.md`: open ideas for the tool. `TODO-logging.md`: what the system should log so guesses become facts, best value first. Each logging entry has the question it answers and a code example that you have compiled and run. Keep both at idea level, with dropped ideas and the reason.
- Point out data the logs have but the tool ignores, and data that is missing.
- The owner can add a file of what they know:
  - what restarts and outages were;
  - known problems and fixes to watch;
  - planned changes (releases, clean-ups, items removed on purpose);
  - limits (disk, memory, load time, error budget);
  - what is not a problem by design.

  The report uses it: a planned change is marked as planned, and a limit turns a projection into a deadline.

## 7. Kinds of logs (use the parts that apply)

### A. State of one running process
Records written at intervals while a process runs, with levels, counters since its start, and maybe samples of what it is doing (thread dumps, stacks).
- A run lasts from start to stop. Mark it by a new file, uptime going backwards or a new process id.
- Leave out a warm-up after the start. Within one run, growth cannot be told from the time of day, so report growth across runs, per unit of work.
- Say how each run ended, and order problems that ended runs before those that did not.

### B. State of many items
Records of many items at a moment, such as sizes, counts and durations per site and table, with no runs.
- A snapshot with clearly fewer items than those on both sides of it is partial. An item that goes away for good is a change in structure, not a gap.
- Per item: growth by a robust fit from the last sudden change, sudden changes grouped per parent and interval, growth that speeds up, and ratios such as bytes per object, so growth in size can be told apart from growth per object.
- Rank items by what matters. List items that came or went.
- A problem is settled when its trend has stayed below the threshold for longer than the window the trend is fitted over.

### C. Events
One record per thing that happened: a request, a job, a login, an error, a message. Often with a duration, a status, a level and an identifier.
- Group by what was done, with the variable parts taken out: `GET /api/order/123` is `GET /api/order/{id}`.
- Count per unit of time and per unit of work: errors per request, failures per job, not raw counts.
- Pair the starts and ends of the same thing by its identifier. A start without an end is still running or lost; say which is possible.
- Find what is in progress at each moment from the starts and ends, and the longest waits.
- Group free-text messages by signature: replace numbers, ids, dates, paths and names by placeholders, and use the first frames of a stack trace that belong to the application. Report signatures that are new, especially after a release, and bursts of one signature.
- Several writers (servers, threads) can log the same thing in parts; keep them apart, or join them by their identifier.

## Inputs
**The log:** {what kind of log, which system writes it}

**How it is collected:** {interval or what triggers a record, rotation and file names, what can be left out}

**What I want to know:** {the questions the report must answer, for example "which sites grow fastest", "which errors are new since the release" or "when does this become a problem"}

**Limits and what I already know:** {sizes, times or error rates that must not be passed, planned changes, what is normal}

**Language and how it runs:** {for example Java 17, a jar run by hand}

**Sample:**
```
{a few records, masked}
```
