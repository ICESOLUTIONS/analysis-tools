# Feature TODO

Open items in the analyser. What the application should log is in [TODO-logging.md](TODO-logging.md) (L numbers). What the tool does today is in [README.md](README.md).

**How to keep this file.** One entry per idea: what it is about, why it matters, what the tool does today, and what is undecided. Enough for someone new to understand the idea when it comes up again; no notes on how to build it. Delete an entry when it is done (the README describes what is). Turned-down ideas go to the last section with the reason, so they are not proposed again. Keep the numbers; new entries get the next free one (F23).

Paths are below `src/com/icesolutions/tools/trendanalyser/` unless they say otherwise.

---

## Waiting for a decision by the owner

### F1 Your note against a measured end
When a note in `trend-notes.txt` says "Update to 5.3" and the same run also ended with a full heap, the note wins and the measurement is not shown as the end. The UX review wanted both shown, with the measurement deciding the end mark in the run map. The condition ("once the heap figure is right") is now met. Today: `checks/RestartCheck.java`.

### F2 Requests that are open on purpose
Long polls and event streams are open for minutes by design. Today they are reported as "Long-running requests" and "Requests wait in …" in every run, as warnings, and push real problems down. Ideas that came up: a list of such endpoints kept by the owner; taking an endpoint that is open all day in every run as normal; the web server's own number of suspended requests, which the files already have (F13). Undecided: which of these. Today: `checks/RequestCheck.java`, `checks/WaitCheck.java`.

### F3 The lock alert that started the lock rework
The owner was sure that a quick lock was reported as very contended, in files from after mid-November. The old formula explains it only partly. Not known: whether that lock is `synchronized` or a `ReentrantLock` (which the JVM does not measure). If the alert shows again, its text and the date of the run are needed. Today: `checks/LockCheck.java`.

### F4 When is little enough to ignore?
One full GC of 1.5 s in a run, or a thread pool that was full in a single sample, makes the summary say "Attention". Both are true and neither may be worth a warning. Needs the owner's view of what is normal there. Today: `checks/FullGcCheck.java`, `checks/PoolCheck.java`.

### F5 Thresholds have never met a real day
All rules were set and tested on synthetic runs, six heaps recorded from a test JVM and two real files of four minutes each. One real day, better a week, would show which rules are too loud or too quiet. Depends on F6.

---

## Next

### F6 A masked copy of the files, to share
The raw files hold user names and query strings. The report replaces them (`Names.mask`), but a file cannot be handed on. An option that writes a copy of the folder with the same replacement would make real files usable as test cases.

### F21 Temporary analysers for one specific question
The tool is used in a loop: find a problem, make a fix, watch whether the fix works. Some problems are very specific and only there for a while, so no built-in check fits them and a permanent one would be clutter once the problem is gone. Wish: a way to make an analyser for one question, keep it while the fix is being watched, and drop it afterwards. Examples, the owner's with the names made up:
- "What is the time spent on in the formatting for calls to orders/search requests?"
- "How often is the nightly price export called?"

Two kinds of question are in there:
- **Where does the time go, within one kind of work?** The samples can answer it when they catch the work often enough: the sightings of one endpoint, inside one method, divided over what is below it. The older real file has one such stack (names made up here): `GET /api/orders/search`, in `OrderFormatter.toMap`, was in `Order.getLines` by way of `JsonWriter.accept` and `LineFilter.accepts`. Today one can search the call tree for the method and read the shares, for one run or for all runs together, but by hand, anew for every report, and without the server's time, a number per run, or a before and after.
- **How often, and how long each time?** The samples cannot answer it. A call of 20 s is caught by one snapshot in nine when they are three minutes apart, and a short one practically never. Only what the thread name carries can be told apart (a request with its number, a named task), and only if it happens to be running. This needs a count from the application, which can be as temporary as the analyser: L13.

What would make an answer useful for the loop: the same figure for every run, the moment of the fix marked (a note, or the version and build in the files), before against after, and how many sightings it rests on, so that "better" is not chance. "Not seen any more" is not the same as "fixed" when there were only a few sightings to begin with.

Undecided: whether the owner writes a question in a file next to `trend-notes.txt`, or a small piece of Java kept outside the tool; whether it shows in the normal report or in one of its own; how it is told that the problem counts as solved; and whether "watch this fix" should also exist for the problems the built-in checks find (today a problem is settled after three or more runs that could have shown it, whatever was done about it). Today: `checks/CallTree.java`, `checks/CodeProfileCheck.java`, "Adding a check" in the README (a check is compiled into the tool).

### F22 A file of what the owner knows: about the analysis and about findings
The tool only knows what the trend files say. The owner knows more: which application and environment a folder is, which problems are known and have a ticket, which fix went in when, and what is not a problem by design. Today the only such file is `trend-notes.txt`, and it only says what restarts were ("What you know about restarts" in the README; `analysis/RunNotes.java`).

What it could hold, as examples:
- **About the analysis:** the name of the application and the environment, shown at the top of the report and in the copied summary, so a report that is handed on says what it is about.
- **About a finding:** "known, ticket 1234"; "fixed in 5.3 on 2026-11-20, watch it"; "by design, not a problem" (long polls, F2); "mute until 2026-12-15".
- **Questions to follow** while a fix is watched (F21).
- **What restarts were**, as today.

What the report would do with it: show the note next to the finding; in the summary, tell new problems from known ones and from ones being fixed; after a fix, say whether the problem is still seen, gone, or not seen often enough to tell. Muting must not hide that a problem got worse or ended a run.

Undecided: one file that extends `trend-notes.txt` or a second one; how a note names a finding so that it still matches in the next report (the report already recognises the same problem in other runs by its kind and subject, such as the method, lock, endpoint or pool, and could show that name to copy); whether notes expire; whether the file belongs to one folder or is shared by several; and how a note weighs against a measurement (F1). Ties together F1, F2 and F21.

### F7 Show fewer charts when nothing happened
The all-runs view shows some 36 charts even when nothing changed. A reader cannot tell which of them matter. Idea: lead with the ones that changed or stand behind a finding, and fold the rest. (Review: U14)

### F8 Evidence that shows nothing
Some findings come with a sparkline or chart that is only noise, so it looks like proof and is none. Idea: evidence only when it shows the claim. (Review: U15)

### F9 One time zone
Charts use the browser's time zone, texts the zone given with `--zone`. The page says so, but the same moment can appear with two times on one page. (Review: U16)

### F10 One XML error loses the rest of the file
A damaged spot in a file ends reading it, and everything after that is lost. The files are sequences of independent `<info>` elements, so reading could go on at the next one. Today: `input/SnapshotParser.java`. (Review: A16)

### F11 Compare versions
"Which version made requests dearer?" Runs are compared in the order they started; a step is reported with the run it started at. The files have the version and build since 2026-12-01, so the runs of one version can be put together: cost per request, errors, pauses and memory per version, next to each other.

---

## Waits for data

### F12 Which class leaks (class histograms)
Compare histograms taken hours apart and name the classes that keep growing. The writer side exists (L12); the owner said "not now".

### F13 Use what is already logged and ignored
In the files but not read: suspended and expired asynchronous requests (`<async waiting … max …>`), dispatches in flight (`<dispatchs>`), the spread of request times (`stdev`), user against system CPU per thread (`user`), memory-mapped buffers (`<buffer name="mapped">`), committed virtual memory (`committed-vm`), and the time in `<shutdown>`, which says when a run really stopped and so how long the gap before the next one was. JIT compile time is read and not used. Undecided: what each of them would answer. The asynchronous numbers belong to F2.

### F14 The exact heap
Since 2026-12-02 the files have the old generation before and after each collector's last GC. Full GCs use it: what each one freed is exact. Still open: the young collector's values show mixed GCs (the old generation shrinks), whose "after" is lower than `<usage>` after a concurrent cycle. That could give the leak trend readings closer to the live data, and more of them. Needs heaps recorded from a real JVM with these values, like those in `test/com/icesolutions/tools/trendanalyser/heap`, before the heap rules change. Today: `checks/HeapCheck.java`, `checks/OldGenReadings.java`.

### F15 Why the JVM stood still
With GC causes (L5) and the longest standstill (L7): who asks for full GCs, the real longest pause, and "GC or something outside" for every slow spell. Today one long pause among many short ones in the same three minutes can be missed. Today: `checks/GcCheck.java`, `checks/GapCheck.java`.

### F16 Endpoints by counters instead of sightings
With counters per endpoint (L6): slowest, costliest and failing endpoints, per run and over the runs, exact. Temporary counts for one question are L13 and F21. The table "Endpoints occupying threads" then becomes the explanation (where the time goes), not the measure. Today: `checks/RequestCheck.java`.

### F17 Waits and the pool behind them
Since 2026-12-02 the object pools are read: a finding when threads wait for one, too small or held too long. "Where requests wait" (`checks/WaitCheck.java`) finds requests parked in `borrowObject` or `getConnection`, but does not yet say which pool that is or show both as one problem. Undecided: how a wait site is matched to a pool when there are several.
---

## Later

### F18 Leaks too slow for one run
A leak has to add a tenth of the limit within one run to be reported, because G1 leaves that much uncollected. A slower one only shows when many runs are put together by uptime (the chart "Old generation after GC by uptime" shows it to the eye). Today: `checks/HeapCheck.java`.

### F19 Several JVMs in one folder
The report says when runs overlap and no longer takes one for the restart of the other. It does not tell the JVMs apart: they are still compared with each other as if they were one application after the other. Today: `checks/RestartCheck.java`.

### F20 Size of the report with many snapshots
Each run's page holds every sample of every series. With a snapshot every few seconds the report gets large and slow. Only matters if the writer ever does that (dropped for now, see the logging TODO).

### Housekeeping
- `example-report.html` is from an old version and shows findings that no longer exist.
- The per-run and cross-run method table still shows "Change" in share of working time, which moves with the time of day. The finding uses time per request; the column could too.

---

## Considered and dropped

- **"Method's share grows within a run" as a finding.** It fired on nightly batches, fading traffic and deadlocks. The share over the run is still shown. Growth from run to run, per request, is a finding.
- **"Running around the full GCs".** Among many endpoints something always stands out by chance. Only work that certainly ran through the GC is listed.
- **A mean GC pause as an alert.** It hides the one long pause and invents pauses that never happened.
- **Trend tiles ("better", "worse").** They compared thirds of runs of any length and time of day.
- **"Ended in trouble".** One sign in the last samples became a cause. A cause is only given when something says so.
- **"Full" = the level at which earlier runs ended.** Circular.
- **A list of native methods that wait,** kept by hand. The stack marks native frames itself.
- **Settled when chance alone would be unlikely.** Settled when away longer than ever before, at least three runs: fits in one sentence.
