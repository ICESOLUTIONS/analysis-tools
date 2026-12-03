package com.icesolutions.tools.trendanalyser.analysis;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the owner knows about restarts: a file {@code trend-notes.txt} next to the trend files, one line per restart,
 * the time (or only the date) and what it was:
 * <pre>
 * # restarts
 * 2026-11-16 22:10  Update to 5.3
 * 2026-11-20        Patch day
 * </pre>
 * A note belongs to the restart nearest to its time, when that is within an hour of it; a date alone to every restart
 * of that day that has no note of its own.
 */
public final class RunNotes {
    public static final String FILE = "trend-notes.txt";
    static final long NEAR_MS = 3_600_000;
    private static final Pattern LINE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})(?:[ T](\\d{1,2}:\\d{2})(?::\\d{2})?)?\\s+(\\S.*)");

    private record Note(long at, LocalDate day, String text) { }

    private final List<Note> notes = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private final ZoneId zone;

    public RunNotes(ZoneId zone) { this.zone = zone; }

    /** The notes in the folders (or next to the files) given; none is fine. */
    public static RunNotes read(List<Path> inputs, ZoneId zone) {
        RunNotes n = new RunNotes(zone);
        for (Path p : inputs) {
            Path dir = Files.isDirectory(p) ? p : p.toAbsolutePath().getParent(), file = dir.resolve(FILE);
            if (!Files.isRegularFile(file)) continue;
            try {
                int line = 0;
                for (String l : Files.readAllLines(file)) n.add(l, ++line);
            } catch (IOException e) {
                n.problems.add(FILE + " could not be read: " + e.getMessage());
            }
        }
        return n;
    }

    void add(String line, int number) {
        String l = line.replace("\uFEFF", "").trim();
        if (l.isEmpty() || l.startsWith("#")) return;
        Matcher m = LINE.matcher(l);
        try {
            if (!m.matches()) throw new DateTimeParseException("", l, 0);
            LocalDate day = LocalDate.parse(m.group(1));
            String time = m.group(2);
            long at = time == null ? -1 : LocalDateTime.parse(day + "T" + (time.length() < 5 ? "0" : "") + time).atZone(zone).toInstant().toEpochMilli();
            notes.add(new Note(at, day, m.group(3)));
        } catch (DateTimeParseException e) {
            problems.add(FILE + " line " + number + " is not understood (expected: yyyy-MM-dd HH:mm text): " + l);
        }
    }

    public List<String> problems() { return problems; }

    /** The note about the restart between a run's last sample and the next run's start; null when there is none. */
    public String about(long end, long nextStart) {
        Note best = null;
        long bestDistance = NEAR_MS + 1;
        for (Note n : notes) {
            if (n.at < 0) continue;
            long d = n.at < end ? end - n.at : n.at > nextStart ? n.at - nextStart : 0;
            if (d < bestDistance) { best = n; bestDistance = d; }
        }
        if (best != null) return best.text;
        LocalDate a = day(end), b = day(nextStart);
        for (Note n : notes) if (n.at < 0 && !n.day.isBefore(a) && !n.day.isAfter(b)) return n.text;
        return null;
    }

    private LocalDate day(long t) { return java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate(); }
}
