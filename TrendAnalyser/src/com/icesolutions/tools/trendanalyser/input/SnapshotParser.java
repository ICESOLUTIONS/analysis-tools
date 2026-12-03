package com.icesolutions.tools.trendanalyser.input;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import com.icesolutions.tools.trendanalyser.Settings;
import com.icesolutions.tools.trendanalyser.model.Names;
import com.icesolutions.tools.trendanalyser.model.ObjectPoolInfo;
import com.icesolutions.tools.trendanalyser.model.PoolInfo;
import com.icesolutions.tools.trendanalyser.model.ServiceInfo;
import com.icesolutions.tools.trendanalyser.model.Snapshot;
import com.icesolutions.tools.trendanalyser.model.ThreadInfo;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/**
 * Streams the snapshots of one trend file. A file is a sequence of &lt;info&gt; documents without a common
 * root, so it is wrapped in one; the file is never loaded as a whole.
 */
public final class SnapshotParser {
    private static final byte[] DATE_TAG = "<date timestamp=\"".getBytes(StandardCharsets.US_ASCII);

    private SnapshotParser() { }

    /**
     * Calls {@code sink} for every complete snapshot. A file that ends mid-snapshot (process killed while
     * writing) or is malformed adds a message to {@code problems}; the snapshots before that point are kept.
     * @return the reason in a &lt;shutdown&gt; marker after the last snapshot ("" when it gives none); null without one
     */
    public static String parse(Path file, Consumer<Snapshot> sink, List<String> problems) {
        XMLInputFactory f = XMLInputFactory.newInstance();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        Reader reader = new Reader(sink);
        try (InputStream in = openWrapped(file)) {
            XMLStreamReader r = f.createXMLStreamReader(in, "UTF-8");
            while (r.hasNext()) reader.event(r, r.next());
        } catch (XMLStreamException | IOException e) {
            String where = reader.lastTs < 0 ? "" : " after the snapshot of " + Fmt.time(reader.lastTs);
            String at = e instanceof XMLStreamException x && x.getLocation() != null
                    ? "XML error at line " + x.getLocation().getLineNumber() : String.valueOf(e.getMessage());
            problems.add(file.getFileName() + " ends with an incomplete or malformed snapshot" + where + " (" + at + ").");
        }
        return reader.shutdown;
    }

    /** Timestamp of the first snapshot in a file (scans for the first &lt;date timestamp="..."&gt;), MAX_VALUE if none. */
    public static long firstTimestamp(Path p) {
        try (InputStream in = new BufferedInputStream(openRaw(p), 1 << 16)) {
            int matched = 0, b;
            long read = 0;
            while ((b = in.read()) >= 0 && read++ < 64L * Fmt.MB) {
                if (matched == DATE_TAG.length) {
                    long v = 0;
                    int digits = 0;
                    while (b >= '0' && b <= '9') { v = v * 10 + (b - '0'); digits++; b = in.read(); }
                    return digits > 0 ? v : Long.MAX_VALUE;
                }
                matched = b == DATE_TAG[matched] ? matched + 1 : (b == DATE_TAG[0] ? 1 : 0);
            }
        } catch (IOException ignored) {
        }
        return Long.MAX_VALUE;
    }

    private static InputStream openRaw(Path p) throws IOException {
        InputStream in = Files.newInputStream(p);
        if (p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gz")) in = new GZIPInputStream(in, 1 << 16);
        return in;
    }

    /** The file without its XML declaration, wrapped in &lt;trend&gt;...&lt;/trend&gt;. */
    private static InputStream openWrapped(Path p) throws IOException {
        BufferedInputStream in = new BufferedInputStream(openRaw(p), 1 << 16);
        in.mark(4096);
        byte[] head = in.readNBytes(4096);
        String h = new String(head, StandardCharsets.ISO_8859_1);
        int skip = head.length >= 3 && head[0] == (byte) 0xEF && head[1] == (byte) 0xBB && head[2] == (byte) 0xBF ? 3 : 0;
        int ws = skip;
        while (ws < h.length() && Character.isWhitespace(h.charAt(ws))) ws++;
        if (h.startsWith("<?xml", ws)) {
            int e = h.indexOf("?>", ws);
            if (e > 0) skip = e + 2;
        }
        in.reset();
        in.skipNBytes(skip);
        return new SequenceInputStream(Collections.enumeration(List.of(
                new ByteArrayInputStream("<trend>".getBytes(StandardCharsets.UTF_8)), in,
                new ByteArrayInputStream("</trend>".getBytes(StandardCharsets.UTF_8)))));
    }

    /** State machine over the StAX events; builds one Snapshot per &lt;info&gt;. */
    private static final class Reader {
        final Consumer<Snapshot> sink;
        final Deque<String> stack = new ArrayDeque<>();
        final StringBuilder text = new StringBuilder();
        Snapshot cur;
        ThreadInfo thread;
        ServiceInfo service;
        PoolInfo pool;
        String gc;   // the collector whose <gc> element is open
        final List<String[]> held = new ArrayList<>();   // the current thread's <holds>: class, identity hash, depth
        long lastTs = -1;
        String shutdown;

        Reader(Consumer<Snapshot> sink) { this.sink = sink; }

        void event(XMLStreamReader r, int ev) {
            switch (ev) {
                case XMLStreamConstants.START_ELEMENT -> start(r);
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (thread != null && "trace".equals(stack.peek())) text.append(r.getText());
                }
                case XMLStreamConstants.END_ELEMENT -> end();
                default -> { }
            }
        }

        private void start(XMLStreamReader r) {
            String n = r.getLocalName();
            String parent = stack.peek();
            stack.push(n);
            // the application's shutdown hook writes it when it stops, after its last snapshot: <shutdown timestamp="…" tz="…">2026/12/02 09:12:03</shutdown>
            if (n.equals("shutdown")) { shutdown = attr(r, "reason") == null ? "" : attr(r, "reason").trim(); return; }
            if (n.equals("info")) { shutdown = null; cur = new Snapshot(); cur.snapshotNanos = num(r, "time", -1); return; }
            if (cur == null) return;
            switch (n) {
                case "summary" -> {
                    if ("threads".equals(parent)) {
                        cur.threadCount = (int) num(r, "count", -1);
                        cur.daemons = (int) num(r, "daemons", -1);
                        cur.peakThreads = (int) num(r, "peak", -1);
                        cur.threadsCreated = num(r, "created", -1);
                    }
                }
                case "thread" -> {
                    if ("threads".equals(parent)) {
                        thread = new ThreadInfo();
                        thread.id = num(r, "id", -1);
                        thread.name = Names.mask(attr(r, "name"));
                        thread.state = attr(r, "state");
                        thread.cpu = num(r, "cpu", -1);
                        thread.blockedCount = num(r, "blocked-count", -1);
                        thread.waitedCount = num(r, "waiting-count", -1);
                        thread.allocated = num(r, "allocated", -1);
                        thread.blockedMs = num(r, "blocked", -1);
                        thread.waitedMs = num(r, "waiting", -1);
                        held.clear();
                    }
                }
                case "holds" -> {
                    if (thread != null) {
                        // the identity hash; early files of the new writer called it "name"
                        String id = attr(r, "hash") != null ? attr(r, "hash") : attr(r, "name");
                        held.add(new String[]{attr(r, "class"), id, attr(r, "depth")});
                        cur.holdsLogged = true;
                    }
                }
                case "lock-wait" -> {
                    if (thread != null) { thread.lockClass = attr(r, "class"); thread.lockId = attr(r, "hash"); }
                }
                case "locked" -> {
                    if (thread != null) {
                        thread.lockOwnerId = num(r, "by", -1);
                        thread.lockOwner = Names.mask(attr(r, "ownername"));
                        String nm = attr(r, "name");
                        if (thread.lockClass == null) thread.lockClass = Names.stripHash(nm);
                        if (thread.lockId == null && nm != null && nm.lastIndexOf('@') > 0) thread.lockId = hexToDecimal(nm.substring(nm.lastIndexOf('@') + 1));
                    }
                }
                case "trace" -> text.setLength(0);
                case "service" -> {
                    if ("server".equals(parent)) { service = new ServiceInfo(); service.name = attr(r, "name"); }
                }
                case "threads" -> {
                    if ("info".equals(parent)) {
                        cur.threadsLogged = true;
                        cur.allocatedTotal = num(r, "allocated-total", -1);   // every thread since the start, ended ones too
                    }
                    if (service != null && "service".equals(parent)) {
                        service.count = (int) num(r, "count", 0);
                        service.idle = (int) num(r, "idle", 0);
                        service.queued = (int) num(r, "queued", 0);
                        service.max = (int) num(r, "max", 0);
                        service.utilization = decimal(r, "utilization-rate");
                        service.utilized = (int) num(r, "utilized", -1);
                        service.ready = (int) num(r, "ready", -1);
                        service.leased = (int) num(r, "leased", -1);
                    }
                }
                // Jetty request statistics inside the service
                case "requests" -> { if (service != null && "statistics".equals(parent)) { service.requests = num(r, "total", -1); service.active = num(r, "active", -1); service.maxActive = num(r, "max", -1); } }
                case "request-timing" -> { if (service != null && "statistics".equals(parent)) { service.requestTimeMs = num(r, "total", -1); service.maxTimeMs = num(r, "max", -1); } }
                case "dispatch-timing" -> { if (service != null && "statistics".equals(parent)) service.dispatchTimeMs = num(r, "total", -1); }
                case "responses" -> {
                    if (service != null && "statistics".equals(parent)) {
                        for (String n2 : new String[]{"no1xx", "no2xx", "no3xx", "no4xx", "no5xx"}) {
                            long k = num(r, n2, -1);
                            if (k >= 0) service.responses = Math.max(0, service.responses) + k;
                        }
                        service.responses4xx = num(r, "no4xx", -1);
                        service.responses5xx = num(r, "no5xx", -1);
                        service.thrown = num(r, "thrown", -1);
                    }
                }
                // the process and the JVM
                case "server" -> { if ("info".equals(parent)) cur.serverLogged = true; }
                case "system" -> {
                    cur.systemLogged = true;
                    cur.cpuCount = (int) num(r, "cpu-count", -1);
                    cur.processCpuNs = num(r, "cpu-processtime", -1);
                    String load = attr(r, "cpu-processload");   // the whole machine's load since the call before (OperatingSystemMXBean.getCpuLoad), 0–1
                    if (load != null) try { cur.machineLoad = Double.parseDouble(load.trim()); } catch (NumberFormatException ignored) { }
                }
                case "runtime" -> {
                    if ("system".equals(parent)) {
                        cur.pid = num(r, "pid", -1);
                        cur.maxMemory = num(r, "max-memory", -1);
                        if (cur.uptime < 0) cur.uptime = num(r, "uptime-ms", -1);
                    }
                }
                case "class-loading" -> {
                    cur.classesLoaded = num(r, "count", -1);
                    cur.classesTotal = num(r, "total", -1);
                    cur.classesUnloaded = num(r, "unloaded", -1);
                }
                case "compilation" -> cur.jitMs = num(r, "time", -1);
                case "vm" -> {
                    if ("system".equals(parent)) cur.vm = (attr(r, "name") == null ? "JVM" : attr(r, "name")) + (attr(r, "version") == null ? "" : " " + attr(r, "version"));
                }
                case "memory" -> {
                    if ("info".equals(parent)) {
                        cur.memoryLogged = true;
                        long up = num(r, "uptime", -1);
                        if (up >= 0) cur.uptime = up;
                    }
                }
                case "heap" -> {
                    if ("memory".equals(parent)) {
                        cur.heapUsed = num(r, "used", -1);
                        cur.heapCommitted = num(r, "committed", -1);
                        cur.heapMax = num(r, "max", -1);
                    }
                }
                case "non-heap" -> { if ("memory".equals(parent)) cur.nonHeapUsed = num(r, "used", -1); }
                case "pool" -> {
                    // <gc …><pool id="G1 Old Gen" last-before="…" last-after="…" /></gc>: the old generation around this collector's last GC
                    if ("gc".equals(parent) && gc != null && attr(r, "last-after") != null && Snapshot.isOldGen(attr(r, "id")))
                        cur.lastGcOld.put(gc, new long[]{num(r, "last-before", -1), num(r, "last-after", -1)});
                    // <threads><object-pools><pool name="pool" active="0" max="16" waiters="0" borrowed="0" longest-wait="0" /></object-pools></threads>
                    if ("object-pools".equals(parent) && attr(r, "name") != null)
                        cur.objectPools.add(new ObjectPoolInfo(attr(r, "name"), num(r, "active", -1), num(r, "max", -1), num(r, "waiters", -1), num(r, "borrowed", -1), num(r, "longest-wait", -1)));
                    if ("memory".equals(parent) && attr(r, "name") != null) {
                        pool = new PoolInfo();
                        pool.name = attr(r, "name");
                        pool.type = attr(r, "type");
                    }
                }
                case "usage", "peak", "current" -> {
                    if (pool != null && "pool".equals(parent) && attr(r, "used") != null) {
                        long used = num(r, "used", -1);
                        int rank = switch (n) { case "current" -> 3; case "usage" -> 2; default -> 1; };
                        if (rank == 3) pool.current = used; else if (rank == 2) pool.afterGc = used; else pool.peak = used;
                        if (rank > pool.sizeFrom) {
                            pool.committed = num(r, "committed", -1);
                            pool.max = num(r, "max", -1);
                            pool.sizeFrom = rank;
                        }
                    }
                }
                case "gc" -> {
                    if ("memory".equals(parent)) {
                        cur.gcs.put(attr(r, "name"), new long[]{num(r, "count", 0), num(r, "time", 0)});
                        long took = num(r, "last-duration", -1);
                        if (took >= 0) cur.lastGcMs.put(attr(r, "name"), took);
                        gc = attr(r, "name");
                    }
                }
                case "buffer" -> {
                    // <buffer name="direct" count="21" used="312326" total="312326" /> in <runtime>
                    if ("runtime".equals(parent) && "direct".equals(attr(r, "name"))) cur.directBytes = num(r, "used", -1);
                }
                case "version" -> {
                    // <system><version version="Shop® 5 " build="20261201234212" company="…" />: another build is another version
                    if ("system".equals(parent)) {
                        String v = attr(r, "version") == null ? null : attr(r, "version").trim(), b = attr(r, "build") == null ? null : attr(r, "build").trim();
                        cur.appVersion = v == null || v.isEmpty() ? b : b == null || b.isEmpty() ? v : v + " (" + b + ")";
                    }
                }
                case "date" -> { if ("info".equals(parent)) cur.ts = num(r, "timestamp", -1); }
                case "histogram" -> {
                    cur.histogram = true;
                    cur.histogramLive = "true".equalsIgnoreCase(attr(r, "live"));
                    cur.histogramTookMs = num(r, "took", -1);
                }
                default -> { }
            }
        }

        private void end() {
            String n = stack.pop();
            switch (n) {
                case "trace" -> { if (thread != null) thread.frames.add(Names.frame(text)); }
                case "thread" -> {
                    if (thread != null && cur != null && "threads".equals(stack.peek())) {
                        if (!held.isEmpty()) {
                            thread.holds = new ArrayList<>(held.size());
                            for (String[] h : held) {
                                int depth = (int) parseLong(h[2], -1);
                                thread.holds.add(new ThreadInfo.Held(h[0], h[1], depth >= 0 && depth < thread.frames.size() ? thread.frames.get(depth) : null));
                            }
                        }
                        for (String f : thread.frames) if (Names.isApp(f)) cur.appFrames.add(f);
                        findAppFrame(thread);
                        cur.threads.add(thread);
                        thread = null;
                    }
                }
                case "service" -> { if (service != null && cur != null) { cur.services.add(service); service = null; } }
                case "pool" -> { if (pool != null && cur != null) { cur.pools.put(pool.name, pool); pool = null; } }
                case "gc" -> gc = null;
                case "info" -> {
                    if (cur != null && cur.ts > 0) {
                        if (cur.threadCount < 0 && cur.threadsLogged) cur.threadCount = cur.threads.size();
                        lastTs = cur.ts;
                        sink.accept(cur);
                    }
                    cur = null;
                }
                default -> { }
            }
        }
    }

    /** Sets the first application frame; keeps the stack only for application threads that are not ignored. */
    private static void findAppFrame(ThreadInfo th) {
        List<String> fr = th.frames;
        if (!fr.isEmpty()) th.topFrame = fr.get(0);
        for (String f : fr) {
            if (Names.isApp(f)) {
                for (String ig : Settings.get().ignorePrefixes()) if (f.startsWith(ig)) th.ignored = true;
                if (!th.ignored) th.appFrame = f;
                break;
            }
        }
        if (th.appFrame == null) th.frames = null;
    }

    private static String attr(XMLStreamReader r, String n) { return r.getAttributeValue(null, n); }

    /** Attribute as a decimal number (point or comma); -1 when missing or unreadable. */
    private static double decimal(XMLStreamReader r, String n) {
        String v = attr(r, n);
        try { return v == null ? -1 : Double.parseDouble(v.trim().replace(',', '.')); } catch (NumberFormatException e) { return -1; }
    }

    private static long parseLong(String v, long def) {
        try { return v == null ? def : Long.parseLong(v.trim()); } catch (NumberFormatException e) { return def; }
    }

    /** "74396d8e" -> "1949920654", so the lock name's hash matches the decimal hashes of &lt;lock-wait&gt; and &lt;holds&gt;. */
    private static String hexToDecimal(String hex) {
        try { return Long.toString(Long.parseLong(hex, 16)); } catch (NumberFormatException e) { return hex; }
    }

    /** Attribute as a number; tolerates decimals with a comma; {@code def} when missing or unreadable. */
    private static long num(XMLStreamReader r, String n, long def) {
        String v = attr(r, n);
        if (v == null || v.isBlank()) return def;
        try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) {
            try { return (long) Double.parseDouble(v.trim().replace(',', '.')); } catch (NumberFormatException e2) { return def; }
        }
    }
}
