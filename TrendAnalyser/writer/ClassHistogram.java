package dk.ice.glacier.managementinfo;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.management.JMException;
import javax.management.ObjectName;
import org.jdom2.Element;

/**
 * A class histogram of the heap (objects and bytes per class), the same as {@code jcmd <pid> GC.class_histogram},
 * as a JDOM2 element for the trend file:
 *
 * <pre>{@code
 * <histogram live="true" took="135" instances="16050953" bytes="755481232">
 *     <class name="[B" instances="8012302" bytes="544684752" />
 *     <class name="dk.ice.order.OrderIndex$Entry" instances="4000000" bytes="96000000" />
 * </histogram>
 * }</pre>
 *
 * {@code instances} and {@code bytes} on {@code <histogram>} are the totals of the whole heap; {@code took} is in ms.
 * <p>
 * Taking one pauses the JVM. With {@code live = true} it runs a full GC first, so only objects still in use are
 * counted; that GC shows up in the "G1 Old Generation" counters, and {@code live="true"} tells the analyser to
 * discount it. With {@code live = false} ({@code -all}) there is no GC, but garbage is counted too. Take one an hour
 * (or when the old generation after GC passes a threshold, with a cooldown), not with every snapshot.
 */
public final class ClassHistogram {

    /** One class: how many objects and how many bytes (shallow size: the objects themselves, not what they refer to). */
    public record Row(String className, long instances, long bytes) { }

    private static final Pattern ROW = Pattern.compile("^\\s*\\d+:\\s+(\\d+)\\s+(\\d+)\\s+(\\S+)");
    private static final Pattern TOTAL = Pattern.compile("^Total\\s+(\\d+)\\s+(\\d+)");
    /** Hidden classes such as lambdas get a new address in their name in every JVM: "Foo$$Lambda/0x000071a0c4001234". */
    private static final Pattern HIDDEN_SUFFIX = Pattern.compile("/0x[0-9a-fA-F]+$");

    public final boolean live;
    public final long tookMs, totalInstances, totalBytes;
    /** Largest first. */
    public final List<Row> rows;

    public ClassHistogram(boolean live, long tookMs, long totalInstances, long totalBytes, List<Row> rows) {
        this.live = live;
        this.tookMs = tookMs;
        this.totalInstances = totalInstances;
        this.totalBytes = totalBytes;
        this.rows = List.copyOf(rows);
    }

    /**
     * Takes a histogram of this JVM.
     * @param live true: full GC first, only objects in use; false: no GC, garbage included
     */
    public static ClassHistogram take(boolean live) throws JMException {
        ObjectName dcmd = new ObjectName("com.sun.management:type=DiagnosticCommand");
        String[] args = live ? new String[0] : new String[]{"-all"};
        long start = System.nanoTime();
        String text = (String) ManagementFactory.getPlatformMBeanServer()
                .invoke(dcmd, "gcClassHistogram", new Object[]{args}, new String[]{String[].class.getName()});
        return parse(text, live, (System.nanoTime() - start) / 1_000_000);
    }

    /**
     * Parses the text GC.class_histogram prints. Module suffixes such as " (java.base@21.0.5)" are left out, and
     * hidden classes (lambdas) are added up under one name without their address, so they can be compared between
     * JVMs.
     */
    public static ClassHistogram parse(String text, boolean live, long tookMs) {
        Map<String, long[]> byClass = new LinkedHashMap<>();
        long totalInstances = -1, totalBytes = -1;
        for (String line : text.split("\\R")) {
            Matcher m = ROW.matcher(line);
            if (m.find()) {
                String name = HIDDEN_SUFFIX.matcher(m.group(3)).replaceFirst("");
                long[] v = byClass.computeIfAbsent(name, k -> new long[2]);
                v[0] += Long.parseLong(m.group(1));
                v[1] += Long.parseLong(m.group(2));
            } else if ((m = TOTAL.matcher(line)).find()) {
                totalInstances = Long.parseLong(m.group(1));
                totalBytes = Long.parseLong(m.group(2));
            }
        }
        List<Row> rows = new ArrayList<>(byClass.size());
        byClass.forEach((name, v) -> rows.add(new Row(name, v[0], v[1])));
        rows.sort(Comparator.comparingLong(Row::bytes).reversed());
        return new ClassHistogram(live, tookMs, totalInstances, totalBytes, rows);
    }

    /**
     * The element for the trend file: the {@code top} largest classes, plus the {@code topApp} largest classes of the
     * application (name starting with {@code appPrefix}, e.g. "dk.ice."; arrays of them count too). The largest
     * classes are nearly always byte[], String and collections; the application classes show who holds them.
     */
    public Element toElement(int top, String appPrefix, int topApp) {
        Element e = new Element("histogram")
                .setAttribute("live", String.valueOf(live))
                .setAttribute("took", String.valueOf(tookMs))
                .setAttribute("instances", String.valueOf(totalInstances))
                .setAttribute("bytes", String.valueOf(totalBytes));
        int app = 0;
        for (int i = 0; i < rows.size() && (i < top || app < topApp); i++) {
            Row r = rows.get(i);
            boolean isApp = elementType(r.className()).startsWith(appPrefix);
            if (i < top || (isApp && app < topApp)) e.addContent(toElement(r));
            if (isApp) app++;
        }
        return e;
    }

    private static Element toElement(Row r) {
        return new Element("class")
                .setAttribute("name", r.className())
                .setAttribute("instances", String.valueOf(r.instances()))
                .setAttribute("bytes", String.valueOf(r.bytes()));
    }

    /** Reads a {@code <histogram>} element back; missing or unreadable numbers become -1. */
    public static ClassHistogram fromElement(Element e) {
        List<Row> rows = new ArrayList<>();
        for (Element c : e.getChildren("class"))
            rows.add(new Row(c.getAttributeValue("name"), num(c, "instances"), num(c, "bytes")));
        return new ClassHistogram(Boolean.parseBoolean(e.getAttributeValue("live")), num(e, "took"),
                num(e, "instances"), num(e, "bytes"), rows);
    }

    /** "[Ldk.ice.Foo;" and "[[Ldk.ice.Foo;" -> "dk.ice.Foo"; anything else unchanged. */
    static String elementType(String className) {
        int k = 0;
        while (k < className.length() && className.charAt(k) == '[') k++;
        if (k > 0 && k < className.length() && className.charAt(k) == 'L') k++;
        return className.substring(k);
    }

    private static long num(Element e, String attribute) {
        String v = e.getAttributeValue(attribute);
        if (v == null) return -1;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException x) {
            return -1;
        }
    }
}
