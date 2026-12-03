package com.icesolutions.tools.trendanalyser.checks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.icesolutions.tools.trendanalyser.util.LongList;

/**
 * Call tree of application stacks: root, then endpoint or thread group, then application methods from caller
 * to callee, then the library code the thread was in. One per run, plus one merged over all runs.
 */
public final class CallTree {
    public static final byte GROUP = 0, APP = 1, LIBRARY = 2;

    /** A node; counters are inclusive (the node and everything below it). */
    public static final class Node {
        final int name;
        final byte kind;
        long samples, cpu, waits, alloc;
        HashMap<Integer, Node> kids;

        Node(int name, byte kind) { this.name = name; this.kind = kind; }

        void add(long cpuMs, boolean waiting, long allocBytes) {
            samples++;
            cpu += cpuMs;
            alloc += allocBytes;
            if (waiting) waits++;
        }
    }

    private final Map<String, Integer> nameIdx = new HashMap<>();
    final List<String> names = new ArrayList<>();
    final Node root = new Node(-1, GROUP);
    private final int maxNodes;
    private int nodeCount = 1;

    /** @param maxNodes beyond this many nodes, new branches are not added (counts stay at the parent) */
    public CallTree(int maxNodes) { this.maxNodes = maxNodes; }

    /**
     * Adds one thread sample.
     * @param path application methods, caller first; {@code leaf} the library method it was in (null when in application code)
     * @param allocBytes bytes the thread allocated since the previous sample (0 when unknown)
     */
    public void add(String group, List<String> path, String leaf, long cpuMs, boolean waiting, long allocBytes) {
        Node n = root;
        n.add(cpuMs, waiting, allocBytes);
        n = child(n, group, GROUP);
        for (int k = 0; n != null && k <= path.size(); k++) {
            n.add(cpuMs, waiting, allocBytes);
            if (k < path.size()) n = child(n, path.get(k), APP);
            else if (leaf != null) { n = child(n, leaf, LIBRARY); if (n != null) n.add(cpuMs, waiting, allocBytes); }
        }
    }

    String name(Node n) { return names.get(n.name); }

    private int nameIndex(String s) {
        Integer i = nameIdx.get(s);
        if (i == null) { i = names.size(); names.add(s); nameIdx.put(s, i); }
        return i;
    }

    private Node child(Node n, String name, byte kind) {
        int idx = nameIndex(name);
        if (n.kids == null) n.kids = new HashMap<>();
        Node c = n.kids.get(idx);
        if (c == null) {
            if (nodeCount >= maxNodes) return null;
            c = new Node(idx, kind);
            n.kids.put(idx, c);
            nodeCount++;
        }
        return c;
    }

    /** Adds another tree's counts to this one. */
    public void merge(CallTree other) { mergeNode(root, other.root, other); }

    private void mergeNode(Node dst, Node src, CallTree other) {
        dst.samples += src.samples;
        dst.cpu += src.cpu;
        dst.waits += src.waits;
        dst.alloc += src.alloc;
        if (src.kids == null) return;
        for (Node k : src.kids.values()) {
            Node d = child(dst, other.names.get(k.name), k.kind);
            if (d != null) mergeNode(d, k, other);
        }
    }

    /** Per endpoint or thread group (the first level): {samples, cpu}. */
    public Map<String, long[]> topLevel() {
        Map<String, long[]> out = new HashMap<>();
        if (root.kids != null) for (Node k : root.kids.values()) out.put(names.get(k.name), new long[]{k.samples, k.cpu});
        return out;
    }

    /** Frees the nodes. */
    public void clear() { root.kids = null; }

    /**
     * The tree for the page's flame graph, pruned to about {@code maxNodes} nodes: names, plus 7 numbers per
     * node in preorder (name index, kind, samples, cpu, waits, bytes allocated, number of children). A node is kept
     * when it has at least 1/2000 of the total of any measure; the share doubles until the tree fits.
     */
    public Map<String, Object> toJson(int maxNodes) {
        long[] min = {Math.max(1, root.samples / 2000), Math.max(1, root.cpu / 2000), Math.max(1, root.waits / 2000), Math.max(1, root.alloc / 2000)};
        for (int tries = 0; tries < 20 && count(root, min) > maxNodes; tries++) for (int i = 0; i < min.length; i++) min[i] *= 2;
        LongList out = new LongList();
        Map<Integer, Integer> remap = new HashMap<>();
        List<String> outNames = new ArrayList<>();
        emit(root, min, out, remap, outNames, true);
        return Map.of("names", outNames, "nodes", out.toArray());
    }

    private static boolean keep(Node n, long[] min) { return n.samples >= min[0] || n.cpu >= min[1] || n.waits >= min[2] || n.alloc >= min[3]; }

    private int count(Node n, long[] min) {
        int c = 1;
        if (n.kids != null) for (Node k : n.kids.values()) if (keep(k, min)) c += count(k, min);
        return c;
    }

    private void emit(Node n, long[] min, LongList out, Map<Integer, Integer> remap, List<String> outNames, boolean isRoot) {
        List<Node> kept = new ArrayList<>();
        if (n.kids != null) for (Node k : n.kids.values()) if (keep(k, min)) kept.add(k);
        kept.sort((a, b) -> Long.compare(b.samples, a.samples));
        int nm = isRoot ? -1 : remap.computeIfAbsent(n.name, x -> { outNames.add(names.get(x)); return outNames.size() - 1; });
        out.add(nm); out.add(n.kind); out.add(n.samples); out.add(n.cpu); out.add(n.waits); out.add(n.alloc); out.add(kept.size());
        for (Node k : kept) emit(k, min, out, remap, outNames, false);
    }
}
