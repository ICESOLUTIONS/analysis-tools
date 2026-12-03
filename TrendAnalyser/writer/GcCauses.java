package dk.ice.glacier.managementinfo;

import com.sun.management.GarbageCollectionNotificationInfo;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;
import org.jdom2.Element;

/**
 * Why each GC ran and how long the longest pause was, from the JVM's own notification after every GC:
 * <pre>{@code
 * <gc-causes>
 *     <cause gc="G1 Young Generation" name="G1 Evacuation Pause" count="8" time="44" longest="9" />
 *     <cause gc="G1 Old Generation" name="System.gc()" count="1" time="16" longest="16" />
 * </gc-causes>
 * }</pre>
 * {@code count} and {@code time} (ms) are since {@link #listen()}, {@code longest} is since the snapshot before. The
 * notifications come on the JVM's own thread after the pause, so a GC can be missing from the snapshot right after it.
 */
public final class GcCauses {
    private record Pauses(LongAdder count, LongAdder ms, AtomicLong longest) { }

    private static final Map<String, Pauses> BY_CAUSE = new ConcurrentHashMap<>();   // "collector|cause"

    private GcCauses() { }

    /** Once, when the application starts. */
    public static void listen() {
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans())
            ((NotificationEmitter) gc).addNotificationListener((n, handback) -> {
                if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(n.getType())) return;
                GarbageCollectionNotificationInfo i = GarbageCollectionNotificationInfo.from((CompositeData) n.getUserData());
                Pauses p = BY_CAUSE.computeIfAbsent(i.getGcName() + "|" + i.getGcCause(), k -> new Pauses(new LongAdder(), new LongAdder(), new AtomicLong()));
                p.count().increment();
                p.ms().add(i.getGcInfo().getDuration());
                p.longest().accumulateAndGet(i.getGcInfo().getDuration(), Math::max);
            }, null, null);
    }

    /** In every snapshot. */
    public static Element toElement() {
        Element e = new Element("gc-causes");
        BY_CAUSE.forEach((k, p) -> e.addContent(new Element("cause")
                .setAttribute("gc", k.substring(0, k.indexOf('|'))).setAttribute("name", k.substring(k.indexOf('|') + 1))
                .setAttribute("count", String.valueOf(p.count().sum())).setAttribute("time", String.valueOf(p.ms().sum()))
                .setAttribute("longest", String.valueOf(p.longest().getAndSet(0)))));
        return e;
    }
}
