package com.icesolutions.tools.trendanalyser.model;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.icesolutions.tools.trendanalyser.Settings;

/** Turning raw frames and thread names into the names the analysis groups by. */
public final class Names {
    private static final Map<String, String> FRAMES = new ConcurrentHashMap<>();
    private static final Map<String, String> METHODS = new ConcurrentHashMap<>();
    private static final Map<String, String> GROUPS = new ConcurrentHashMap<>();
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern REQUEST = Pattern.compile("^(.*?): (GET|POST|PUT|DELETE|PATCH|HEAD|OPTIONS) (\\S+)\\s*(.*)$");
    private static final Pattern ENDPOINT = Pattern.compile("^(GET|POST|PUT|DELETE|PATCH|HEAD|OPTIONS) (\\S+)");
    /** "(49:1794571997538)" at the end of a request, or with more after it ("(4:1794564949579)#tab-orders"): its number and start time (epoch ms), written by a newer filter that names the request threads. */
    private static final Pattern REQUEST_ID = Pattern.compile("\\s*\\((\\d+):(\\d{12,14})\\)(#\\S*)?\\s*$");

    /** A request from a thread name: the text without its id, the id ("49:1794571997538", null when none) and the start (-1 when none). */
    public record RequestName(String text, String id, long start) { }

    private Names() { }

    public static boolean isApp(String frame) { return frame.startsWith(Settings.get().appPrefix()); }

    /** "java.base@21.0.5/java.lang.Object.wait(Object.java:366)" -> "java.lang.Object.wait(Object.java:366)", one shared instance. */
    public static String frame(CharSequence raw) {
        String s = raw.toString().trim();
        int paren = s.indexOf('(');
        int slash = s.lastIndexOf('/', paren < 0 ? s.length() - 1 : paren);
        if (slash >= 0) s = s.substring(slash + 1);
        if (FRAMES.size() > 300_000) return s;
        String e = FRAMES.putIfAbsent(s, s);
        return e == null ? s : e;
    }

    /** Frame without the source location: "dk.ice.order.Order.getLines". */
    public static String method(String frame) {
        String m = METHODS.get(frame);
        if (m != null) return m;
        int paren = frame.indexOf('(');
        m = paren > 0 ? frame.substring(0, paren) : frame;
        if (METHODS.size() < 300_000) {
            String e = METHODS.putIfAbsent(frame, m);
            if (e != null) return e;
        }
        return m;
    }

    /** Thread name without numbers, hashes and request details, so pool threads group together: "Jetty.thread-#". */
    public static String group(String name) {
        if (name == null) return "?";
        String g = GROUPS.get(name);
        if (g != null) return g;
        String n = name;
        int c = n.indexOf(": ");
        if (c > 0) n = n.substring(0, c);
        int at = n.indexOf('@');
        if (at > 0) n = n.substring(0, at);
        n = DIGITS.matcher(n).replaceAll("#");
        if (n.length() > 80) n = n.substring(0, 80) + "…";
        if (GROUPS.size() < 100_000 && c < 0) GROUPS.put(name, n); // request names are unique, don't cache them
        return n;
    }

    /** The request part of a thread name ("GET /api/x  user"), null when the thread is not serving a request. */
    public static String request(String threadName) {
        if (threadName == null || !threadName.contains(": ")) return null;
        Matcher m = REQUEST.matcher(threadName);
        return m.matches() ? threadName.substring(threadName.indexOf(": ") + 2) : null;
    }

    /**
     * What a thread works on when its name says so and it is not an HTTP request: "Scheduler-Worker 0: cleanup"
     * -> "cleanup". Numbers are replaced, so a task has one name. Null when the name has no such part.
     */
    public static String task(String threadName) {
        if (threadName == null) return null;
        int c = threadName.indexOf(": ");
        if (c <= 0 || c + 2 >= threadName.length() || request(threadName) != null) return null;
        String t = DIGITS.matcher(threadName.substring(c + 2).trim()).replaceAll("#");
        if (t.isEmpty()) return null;
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    /** Splits the request number and start time off a request, when the name has them. */
    public static RequestName requestName(String request) {
        Matcher m = REQUEST_ID.matcher(request);
        if (!m.find()) return new RequestName(request, null, -1);
        return new RequestName(request.substring(0, m.start()), m.group(1) + ":" + m.group(2), Long.parseLong(m.group(2)));
    }

    /** "GET /api/report/4711/pdf  bob@site" -> "GET /api/report/{id}/pdf" */
    public static String endpoint(String request) {
        Matcher m = ENDPOINT.matcher(request == null ? "" : request);
        return m.find() ? m.group(1) + " " + path(m.group(2)) : String.valueOf(request);
    }

    /** URL path with ids, numbers and UUIDs replaced by {id} and the query left out. */
    public static String path(String path) {
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (seg.isEmpty()) continue;
            sb.append('/');
            if (seg.matches("\\d+") || seg.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                    || (seg.length() >= 16 && seg.matches("[A-Za-z0-9_-]+") && seg.matches(".*\\d.*"))) sb.append("{id}");
            else sb.append(seg);
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    private static final byte[] MASK_KEY = new byte[16];
    static { new java.security.SecureRandom().nextBytes(MASK_KEY); }

    /**
     * A thread name without the user and the query string of its request: "…: GET /api/x?q=abc  bob@site(49:179…)" ->
     * "…: GET /api/x?#3fa1  user-7c1e(49:179…)". The same user and the same query get the same tag throughout one
     * report (so the same request on a thread is still recognised), and another one in the next report. The report is
     * made to be handed on, so this happens where the name is read; {@code --keep-names} turns it off.
     */
    public static String mask(String threadName) {
        if (threadName == null || Settings.get().keepNames()) return threadName;
        Matcher m = REQUEST.matcher(threadName);
        if (!m.matches()) return threadName;
        String path = m.group(3), rest = m.group(4), id = "";
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q) + "?#" + tag(path.substring(q + 1));
        Matcher im = REQUEST_ID.matcher(rest);
        if (im.find()) {
            id = "(" + im.group(1) + ":" + im.group(2) + ")";
            rest = rest.substring(0, im.start()) + (im.group(3) == null ? "" : im.group(3));   // what follows the id is about the user too
        }
        rest = rest.trim();
        return m.group(1) + ": " + m.group(2) + " " + path + (rest.isEmpty() ? "" : "  user-" + tag(rest)) + id;
    }

    /** Four hex digits that stand for a text in this report only. */
    private static String tag(String text) {
        try {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            d.update(MASK_KEY);
            byte[] h = d.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return String.format("%02x%02x", h[0], h[1]);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // every JDK has SHA-256
        }
    }

    /** "dk.ice.order.Order.getLines" -> "Order.getLines" */
    public static String shortMethod(String m) {
        int last = m.lastIndexOf('.');
        if (last <= 0) return m;
        int prev = m.lastIndexOf('.', last - 1);
        return prev < 0 ? m : m.substring(prev + 1);
    }

    /** Short method for application code, unchanged otherwise. */
    public static String shortIfApp(String m) { return isApp(m) ? shortMethod(m) : m; }

    /** "dk.ice.order.PriceCache" -> "PriceCache" */
    public static String simpleName(String cls) {
        int i = cls.lastIndexOf('.');
        return i >= 0 ? cls.substring(i + 1) : cls;
    }

    /** "ReentrantLock$NonfairSync@3d4fbb58" -> "ReentrantLock$NonfairSync" */
    public static String stripHash(String s) {
        if (s == null) return null;
        int at = s.lastIndexOf('@');
        return at > 0 ? s.substring(0, at) : s;
    }
}
