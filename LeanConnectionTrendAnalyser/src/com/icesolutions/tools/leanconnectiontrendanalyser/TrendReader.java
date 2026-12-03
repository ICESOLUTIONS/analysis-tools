package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the {@code <sites>} snapshots of a trend file. The file is appended to, so it is not one XML document:
 * it has a root element per snapshot, stray closing tags, and its end may be in the middle of a snapshot that is
 * being written. The reader therefore scans tags itself and only trusts what it has seen closed.
 */
final class TrendReader {
    private static final Pattern ATTR = Pattern.compile("([A-Za-z_][\\w.:-]*)\\s*=\\s*\"([^\"]*)\"");
    private static final List<DateTimeFormatter> DATES = List.of(
            DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm[:ss]"),
            DateTimeFormatter.ofPattern("uuuu-MM-dd['T'][ ]HH:mm[:ss]"));

    private TrendReader() {}

    static Reader open(Path p) throws IOException {
        CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        return new InputStreamReader(Files.newInputStream(p), dec);
    }

    /** True when the first element of the file is {@code <sites>}, so other kinds of .trend file are left alone. */
    static boolean isSitesFile(Path p) {
        try (Reader r = open(p)) {
            char[] buf = new char[4096];
            int len = 0, n;
            while (len < buf.length && (n = r.read(buf, len, buf.length - len)) > 0) len += n;
            String head = new String(buf, 0, len);
            int i = 0;
            while ((i = head.indexOf('<', i)) >= 0 && i + 1 < head.length()) {
                char c = head.charAt(i + 1);
                if (c == '?' || c == '!') {
                    i++;
                    continue;
                }
                int e = i + 1;
                while (e < head.length() && isNameChar(head.charAt(e))) e++;
                return head.substring(i + 1, e).equals("sites");
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':';
    }

    static List<Snapshot> read(Path p, List<String> warnings) throws IOException {
        Parser ps = new Parser(p.getFileName().toString(), warnings);
        try (Reader r = open(p)) {
            char[] buf = new char[1 << 16];
            StringBuilder tag = new StringBuilder(256);
            boolean inTag = false, inQuote = false, inComment = false;
            int dashes = 0, n;
            while ((n = r.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    char c = buf[i];
                    if (inComment) {
                        if (c == '>' && dashes >= 2) inComment = false;
                        dashes = c == '-' ? dashes + 1 : 0;
                        continue;
                    }
                    if (!inTag) {
                        if (c == '<') {
                            inTag = true;
                            inQuote = false;
                            tag.setLength(0);
                        }
                        continue;
                    }
                    if (inQuote) {
                        if (c == '"') inQuote = false;
                        tag.append(c);
                        continue;
                    }
                    if (c == '>') {
                        inTag = false;
                        ps.tag(tag);
                        continue;
                    }
                    if (c == '<') { // the tag before was cut off: start over with this one
                        tag.setLength(0);
                        continue;
                    }
                    if (c == '"') inQuote = true;
                    tag.append(c);
                    if (tag.length() == 3 && tag.charAt(0) == '!' && tag.charAt(1) == '-' && tag.charAt(2) == '-') {
                        inTag = false;
                        inComment = true;
                        dashes = 0;
                    } else if (tag.length() > 1_000_000) {
                        inTag = false;
                        warnings.add(ps.file + ": skipped a tag longer than a million characters");
                    }
                }
            }
        }
        ps.end();
        return ps.out;
    }

    static LocalDateTime parseDate(String s) {
        if (s == null) return null;
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDateTime.parse(s.trim(), f);
            } catch (DateTimeParseException e) {
                // try the next format
            }
        }
        return null;
    }

    private static final class Parser {
        final String file;
        final List<String> warnings;
        final List<Snapshot> out = new ArrayList<>();
        Snapshot cur;
        String siteId;
        Map<String, Snapshot.Entry> site;
        boolean inList;
        String listName;
        long listObjects, listSize;
        Snapshot.Time listTime;
        int badNumbers;

        Parser(String file, List<String> warnings) {
            this.file = file;
            this.warnings = warnings;
        }

        void tag(CharSequence t) {
            int len = t.length();
            if (len == 0) return;
            char c0 = t.charAt(0);
            if (c0 == '?' || c0 == '!') return;
            if (c0 == '/') {
                close(name(t, 1));
                return;
            }
            boolean self = t.charAt(len - 1) == '/';
            switch (name(t, 0)) {
                case "sites" -> openSites(attrs(t), self);
                case "site" -> openSite(attrs(t), self);
                case "list" -> openList(attrs(t), self);
                case "time" -> {
                    if (inList) listTime = time(attrs(t));
                }
                default -> { }
            }
        }

        private static String name(CharSequence t, int from) {
            int s = from;
            while (s < t.length() && Character.isWhitespace(t.charAt(s))) s++;
            int e = s;
            while (e < t.length() && isNameChar(t.charAt(e))) e++;
            return t.subSequence(s, e).toString();
        }

        private static Map<String, String> attrs(CharSequence t) {
            Map<String, String> a = new HashMap<>();
            Matcher m = ATTR.matcher(t);
            while (m.find()) a.put(m.group(1), unescape(m.group(2)));
            return a;
        }

        private static String unescape(String s) {
            if (s.indexOf('&') < 0) return s;
            return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&apos;", "'").replace("&amp;", "&");
        }

        void close(String name) {
            switch (name) {
                case "list" -> flushList();
                case "site" -> commitSite();
                case "sites" -> {
                    if (cur != null) finish(true);
                }
                default -> { }
            }
        }

        void openSites(Map<String, String> a, boolean self) {
            if (cur != null) finish(false);
            LocalDateTime time = parseDate(a.get("date"));
            if (time == null) {
                warnings.add(file + ": skipped a snapshot without a readable date (" + a.get("date") + ")");
                return;
            }
            cur = new Snapshot(time, (int) number(a.get("sites"), -1), file);
            if (self) finish(true);
        }

        void openSite(Map<String, String> a, boolean self) {
            if (cur == null) return;
            commitSite();
            siteId = a.getOrDefault("id", "");
            site = new LinkedHashMap<>();
            if (self) commitSite();
        }

        void commitSite() {
            flushList();
            if (site != null && cur != null) cur.sites.putIfAbsent(siteId, site);
            site = null;
            siteId = null;
        }

        void openList(Map<String, String> a, boolean self) {
            if (site == null) return;
            flushList();
            listName = a.get("name");
            listObjects = number(a.get("objects"), -1);
            listSize = number(a.get("size"), -1);
            listTime = null;
            inList = true;
            if (self) flushList();
        }

        void flushList() {
            if (inList && site != null && listName != null) {
                if (listObjects >= 0 && listSize >= 0) site.put(listName, new Snapshot.Entry(listObjects, listSize, listTime));
                else badNumbers++;
            }
            inList = false;
            listName = null;
            listTime = null;
        }

        Snapshot.Time time(Map<String, String> a) {
            double count = dbl(a.get("count")), total = dbl(a.get("total")), avg = dbl(a.get("average"));
            if (Double.isNaN(avg) && count > 0) avg = total / count;
            if (Double.isNaN(avg)) return null;
            return new Snapshot.Time(Double.isNaN(count) ? 0 : (long) count, total, avg, dbl(a.get("min")),
                    dbl(a.get("max")), dbl(a.get("short")), dbl(a.get("long")), dbl(a.get("stdev")));
        }

        void finish(boolean closed) {
            if (closed) {
                commitSite();
            } else { // the site being written when the block broke off is not trusted
                site = null;
                siteId = null;
                inList = false;
                warnings.add(file + ": the snapshot of " + cur.time.toString().replace('T', ' ')
                        + " is not closed; the site that was being written is left out");
            }
            cur.complete = closed;
            if (!cur.sites.isEmpty()) out.add(cur);
            cur = null;
        }

        void end() {
            if (cur != null) finish(false);
            if (badNumbers > 0) warnings.add(file + ": skipped " + badNumbers + " tables without readable objects or size");
        }

        private static long number(String s, long dflt) {
            if (s == null) return dflt;
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                double d = dbl(s);
                return Double.isNaN(d) ? dflt : Math.round(d);
            }
        }

        private static double dbl(String s) {
            if (s == null) return Double.NaN;
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
    }
}
