package com.icesolutions.tools.codehealth;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Dependency graph between the internal packages of a code base (Java packages, or directories for
 * JavaScript), with two-way dependencies and cycles.
 */
final class PackageGraph {

    /** Where a dependency comes from: file, line and the referenced name. */
    record Evidence(String file, int line, String reference) { }

    static final class Node {
        final String name;
        final Set<String> files = new TreeSet<>();
        int types;
        int abstractTypes;
        final Map<String, Edge> out = new TreeMap<>();
        final Set<String> in = new TreeSet<>();
        int cycleGroup = -1;

        Node(String name) {
            this.name = name;
        }

        int afferent() {
            return in.size();
        }

        int efferent() {
            return out.size();
        }

        /** Ce / (Ca + Ce): 0 = maximally stable, 1 = maximally unstable. */
        double instability() {
            int total = afferent() + efferent();
            return total == 0 ? 0 : (double) efferent() / total;
        }

        double abstractness() {
            return types == 0 ? 0 : (double) abstractTypes / types;
        }

        /** Distance from the main sequence |A + I - 1|. */
        double distance() {
            return Math.abs(abstractness() + instability() - 1);
        }
    }

    static final class Edge {
        static final int MAX_EVIDENCE = 25;
        final String from;
        final String to;
        int references;
        final Set<String> files = new TreeSet<>();
        final List<Evidence> evidence = new ArrayList<>();
        boolean cyclic;

        Edge(String from, String to) {
            this.from = from;
            this.to = to;
        }
    }

    /** A pair of packages that depend on each other directly. */
    record TwoWay(Edge forward, Edge backward) {
        /** The direction with fewer references: usually the cheaper one to remove. */
        Edge weaker() {
            return backward.references < forward.references ? backward : forward;
        }
    }

    /**
     * A strongly connected group of packages (each can reach every other one), with the shortest cycle
     * through it, the two-way pairs inside it, and a cheapest set of dependencies whose removal breaks
     * every cycle in the group.
     */
    record Cycle(List<String> packages, List<String> path, List<TwoWay> twoWay, List<Edge> cuts, int internalEdges) {
        int cutReferences() {
            return cuts.stream().mapToInt(e -> e.references).sum();
        }
    }

    final Language language;
    final Map<String, Node> nodes = new TreeMap<>();
    final List<TwoWay> twoWay = new ArrayList<>();
    final List<Cycle> cycles = new ArrayList<>();

    private PackageGraph(Language language) {
        this.language = language;
    }

    int edgeCount() {
        return nodes.values().stream().mapToInt(Node::efferent).sum();
    }

    long packagesInCycles() {
        return nodes.values().stream().filter(n -> n.cycleGroup >= 0).count();
    }

    /** Builds one graph per language that has at least two packages. */
    static List<PackageGraph> build(List<FileReport> reports) {
        List<PackageGraph> result = new ArrayList<>();
        PackageGraph java = buildJava(reports);
        if (java.nodes.size() > 1) {
            result.add(java);
        }
        PackageGraph js = buildJs(reports);
        if (js.nodes.size() > 1) {
            result.add(js);
        }
        return result;
    }

    // ---------------------------------------------------------------- Java

    private static PackageGraph buildJava(List<FileReport> reports) {
        PackageGraph g = new PackageGraph(Language.JAVA);
        for (FileReport r : reports) {
            if (r.language == Language.JAVA && r.packageName != null && r.error == null) {
                Node node = g.node(r.packageName);
                node.files.add(r.path);
                node.types += r.typeCount;
                node.abstractTypes += r.abstractTypeCount;
            }
        }
        Set<String> internal = g.nodes.keySet();
        for (FileReport r : reports) {
            if (r.language != Language.JAVA || r.packageName == null || r.error != null) {
                continue;
            }
            for (FileReport.Ref ref : r.refs) {
                String target = resolveJava(ref, internal);
                if (target != null && !target.equals(r.packageName)) {
                    g.addDependency(r.packageName, target, new Evidence(r.path, ref.line(), describe(ref)));
                }
            }
        }
        g.analyse();
        return g;
    }

    private static String describe(FileReport.Ref ref) {
        return switch (ref.kind()) {
            case IMPORT -> "import " + ref.target();
            case WILDCARD_IMPORT -> "import " + ref.target() + ".*";
            case STATIC_IMPORT -> "import static " + ref.target();
            case QUALIFIED_NAME -> ref.target();
            case MODULE -> "import '" + ref.target() + "'";
        };
    }

    /** Finds the internal package a reference points into, using the longest matching package prefix. */
    static String resolveJava(FileReport.Ref ref, Set<String> internal) {
        String[] parts = ref.target().split("\\.");
        int maxPrefix = ref.kind() == FileReport.Ref.Kind.WILDCARD_IMPORT ? parts.length : parts.length - 1;
        for (int len = maxPrefix; len >= 1; len--) {
            String candidate = String.join(".", java.util.Arrays.copyOf(parts, len));
            if (internal.contains(candidate)) {
                if (ref.kind() == FileReport.Ref.Kind.QUALIFIED_NAME) {
                    // a fully qualified name in code must continue with a type name: pkg.Type
                    if (len >= parts.length || !Character.isUpperCase(parts[len].charAt(0))) {
                        return null;
                    }
                }
                return candidate;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- JavaScript

    private static PackageGraph buildJs(List<FileReport> reports) {
        PackageGraph g = new PackageGraph(Language.JAVASCRIPT);
        for (FileReport r : reports) {
            if (r.language == Language.JAVASCRIPT && r.error == null && r.file != null) {
                g.node(directoryOf(r.path)).files.add(r.path);
            }
        }
        for (FileReport r : reports) {
            if (r.language != Language.JAVASCRIPT || r.error != null || r.file == null || r.root == null) {
                continue;
            }
            String from = directoryOf(r.path);
            java.nio.file.Path dir = r.file.toAbsolutePath().getParent();
            java.nio.file.Path root = r.root.toAbsolutePath().normalize();
            for (FileReport.Ref ref : r.refs) {
                String spec = ref.target();
                if (!(spec.startsWith("./") || spec.startsWith("../") || spec.equals(".") || spec.equals(".."))) {
                    continue; // only relative imports are internal
                }
                java.nio.file.Path target = dir.resolve(spec).normalize();
                java.nio.file.Path targetDir = java.nio.file.Files.isDirectory(target) ? target : target.getParent();
                if (targetDir == null || !targetDir.startsWith(root)) {
                    continue;
                }
                String rel = slashes(java.nio.file.Path.of(from).resolve(dir.relativize(targetDir)).normalize().toString());
                String displayDir = rel.isEmpty() ? "." : rel;
                if (!displayDir.equals(from)) {
                    g.addDependency(from, displayDir, new Evidence(r.path, ref.line(), describe(ref)));
                }
            }
        }
        g.analyse();
        return g;
    }

    /** Directory part of a display path; "." for files at the top level. */
    static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash <= 0 ? "." : path.substring(0, slash);
    }

    private static String slashes(String s) {
        return s.replace('\\', '/');
    }

    // ---------------------------------------------------------------- graph algorithms

    private Node node(String name) {
        return nodes.computeIfAbsent(name, Node::new);
    }

    private void addDependency(String from, String to, Evidence evidence) {
        Node source = node(from);
        Edge e = source.out.computeIfAbsent(to, k -> new Edge(from, to));
        e.references++;
        e.files.add(evidence.file());
        if (e.evidence.size() < Edge.MAX_EVIDENCE) {
            e.evidence.add(evidence);
        }
        node(to).in.add(from);
    }

    private void analyse() {
        for (Node a : nodes.values()) {
            for (Edge e : a.out.values()) {
                Edge back = nodes.get(e.to).out.get(a.name);
                if (back != null && a.name.compareTo(e.to) < 0) {
                    twoWay.add(new TwoWay(e, back));
                }
            }
        }
        twoWay.sort((x, y) -> Integer.compare(
            y.forward().references + y.backward().references, x.forward().references + x.backward().references));

        List<List<String>> groups = stronglyConnected();
        groups.removeIf(c -> c.size() < 2);
        groups.sort((x, y) -> y.size() != x.size() ? Integer.compare(y.size(), x.size()) : x.get(0).compareTo(y.get(0)));
        for (int id = 0; id < groups.size(); id++) {
            List<String> members = groups.get(id);
            Collections.sort(members);
            for (String m : members) {
                nodes.get(m).cycleGroup = id;
            }
        }
        for (int id = 0; id < groups.size(); id++) {
            List<String> members = groups.get(id);
            final int gid = id;
            List<TwoWay> pairs = twoWay.stream().filter(tw -> nodes.get(tw.forward().from).cycleGroup == gid).toList();
            List<Edge> internal = new ArrayList<>();
            for (String m : members) {
                for (Edge e : nodes.get(m).out.values()) {
                    if (nodes.get(e.to).cycleGroup == gid) {
                        internal.add(e);
                    }
                }
            }
            cycles.add(new Cycle(members, shortestCycle(members), pairs, breakingCuts(members, internal), internal.size()));
        }
        for (Node a : nodes.values()) {
            for (Edge e : a.out.values()) {
                e.cyclic = a.cycleGroup >= 0 && a.cycleGroup == nodes.get(e.to).cycleGroup;
            }
        }
    }

    /** Tarjan's algorithm, iterative so deep graphs cannot overflow the stack. */
    private List<List<String>> stronglyConnected() {
        List<String> names = new ArrayList<>(nodes.keySet());
        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        Set<String> onStack = new LinkedHashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        List<List<String>> result = new ArrayList<>();
        int counter = 0;

        for (String start : names) {
            if (index.containsKey(start)) {
                continue;
            }
            Deque<Object[]> work = new ArrayDeque<>(); // {node, iterator over successors}
            index.put(start, counter);
            low.put(start, counter++);
            stack.push(start);
            onStack.add(start);
            work.push(new Object[] {start, new ArrayList<>(nodes.get(start).out.keySet()).iterator()});
            while (!work.isEmpty()) {
                Object[] frame = work.peek();
                String v = (String) frame[0];
                @SuppressWarnings("unchecked")
                java.util.Iterator<String> it = (java.util.Iterator<String>) frame[1];
                if (it.hasNext()) {
                    String w = it.next();
                    if (!index.containsKey(w)) {
                        index.put(w, counter);
                        low.put(w, counter++);
                        stack.push(w);
                        onStack.add(w);
                        work.push(new Object[] {w, new ArrayList<>(nodes.get(w).out.keySet()).iterator()});
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                } else {
                    work.pop();
                    if (!work.isEmpty()) {
                        String parent = (String) work.peek()[0];
                        low.put(parent, Math.min(low.get(parent), low.get(v)));
                    }
                    if (low.get(v).equals(index.get(v))) {
                        List<String> component = new ArrayList<>();
                        String w;
                        do {
                            w = stack.pop();
                            onStack.remove(w);
                            component.add(w);
                        } while (!w.equals(v));
                        result.add(component);
                    }
                }
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- breaking cycles

    /**
     * A cheap set of dependencies whose removal makes the group acyclic (a minimum feedback arc set,
     * weighted by references). Exact for small groups, greedy (Eades-Lin-Smyth) for large ones; then any
     * cut that is not actually needed is put back.
     */
    static List<Edge> breakingCuts(List<String> members, List<Edge> internal) {
        List<String> order = members.size() <= 8 ? bestOrder(members, internal) : greedyOrder(members, internal);
        Map<String, Integer> pos = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            pos.put(order.get(i), i);
        }
        // in the chosen order dependencies point "forward"; every backward dependency must go
        List<Edge> cuts = new ArrayList<>();
        Set<Edge> kept = new LinkedHashSet<>();
        for (Edge e : internal) {
            if (pos.get(e.from) > pos.get(e.to)) {
                cuts.add(e);
            } else {
                kept.add(e);
            }
        }
        // put back cuts that no longer close a cycle, most-referenced first (those are the costly ones)
        cuts.sort((a, b) -> Integer.compare(b.references, a.references));
        for (java.util.Iterator<Edge> it = cuts.iterator(); it.hasNext(); ) {
            Edge e = it.next();
            if (!reaches(e.to, e.from, kept)) {
                kept.add(e);
                it.remove();
            }
        }
        cuts.sort((a, b) -> a.references != b.references ? Integer.compare(a.references, b.references)
            : (a.from + a.to).compareTo(b.from + b.to));
        return cuts;
    }

    private static boolean reaches(String from, String to, Set<Edge> edges) {
        Deque<String> todo = new ArrayDeque<>(List.of(from));
        Set<String> seen = new TreeSet<>(todo);
        while (!todo.isEmpty()) {
            String v = todo.poll();
            if (v.equals(to)) {
                return true;
            }
            for (Edge e : edges) {
                if (e.from.equals(v) && seen.add(e.to)) {
                    todo.add(e.to);
                }
            }
        }
        return false;
    }

    /** Exhaustive search over all orderings (Heap's algorithm) minimising references, then cut count. */
    private static List<String> bestOrder(List<String> members, List<Edge> internal) {
        int n = members.size();
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < n; i++) {
            idx.put(members.get(i), i);
        }
        int[][] weight = new int[n][n];
        for (Edge e : internal) {
            weight[idx.get(e.from)][idx.get(e.to)] = e.references;
        }
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) {
            perm[i] = i;
        }
        int[] best = perm.clone();
        long bestCost = cost(perm, weight);
        int[] c = new int[n];
        int i = 0;
        while (i < n) {
            if (c[i] < i) {
                int j = i % 2 == 0 ? 0 : c[i];
                int tmp = perm[j];
                perm[j] = perm[i];
                perm[i] = tmp;
                long cost = cost(perm, weight);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = perm.clone();
                }
                c[i]++;
                i = 0;
            } else {
                c[i] = 0;
                i++;
            }
        }
        List<String> order = new ArrayList<>();
        for (int k : best) {
            order.add(members.get(k));
        }
        return order;
    }

    /** Backward references * 1000 + backward edge count (fewer references first, then fewer edges). */
    private static long cost(int[] perm, int[][] weight) {
        long refs = 0;
        int count = 0;
        for (int a = 0; a < perm.length; a++) {
            for (int b = 0; b < a; b++) {
                int w = weight[perm[a]][perm[b]];
                if (w > 0) {
                    refs += w;
                    count++;
                }
            }
        }
        return refs * 1000 + count;
    }

    /** Eades-Lin-Smyth heuristic: peel off sinks and sources, otherwise take the most "source-like" node. */
    private static List<String> greedyOrder(List<String> members, List<Edge> internal) {
        Set<String> left = new TreeSet<>(members);
        List<String> head = new ArrayList<>();
        Deque<String> tail = new ArrayDeque<>();
        while (!left.isEmpty()) {
            boolean changed = true;
            while (changed) {
                changed = false;
                for (String v : new ArrayList<>(left)) {
                    int[] w = degrees(v, internal, left);
                    if (w[0] == 0) { // sink: uses nothing that remains
                        tail.addFirst(v);
                        left.remove(v);
                        changed = true;
                    } else if (w[1] == 0) { // source
                        head.add(v);
                        left.remove(v);
                        changed = true;
                    }
                }
            }
            if (left.isEmpty()) {
                break;
            }
            String pick = null;
            int bestDelta = Integer.MIN_VALUE;
            for (String v : left) {
                int[] w = degrees(v, internal, left);
                if (w[0] - w[1] > bestDelta) {
                    bestDelta = w[0] - w[1];
                    pick = v;
                }
            }
            head.add(pick);
            left.remove(pick);
        }
        head.addAll(tail);
        return head;
    }

    /** {outgoing references, incoming references} of v within the remaining nodes. */
    private static int[] degrees(String v, List<Edge> internal, Set<String> left) {
        int out = 0;
        int in = 0;
        for (Edge e : internal) {
            if (left.contains(e.from) && left.contains(e.to)) {
                if (e.from.equals(v)) {
                    out += e.references;
                }
                if (e.to.equals(v)) {
                    in += e.references;
                }
            }
        }
        return new int[] {out, in};
    }

    /** Shortest cycle through the first member of a strongly connected group (BFS inside the group). */
    private List<String> shortestCycle(List<String> members) {
        Set<String> group = new TreeSet<>(members);
        String start = members.get(0);
        Map<String, String> parent = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(start);
        parent.put(start, null);
        while (!queue.isEmpty()) {
            String v = queue.poll();
            for (String w : nodes.get(v).out.keySet()) {
                if (!group.contains(w)) {
                    continue;
                }
                if (w.equals(start)) {
                    List<String> path = new ArrayList<>();
                    for (String x = v; x != null; x = parent.get(x)) {
                        path.add(0, x);
                    }
                    path.add(start);
                    return path;
                }
                if (!parent.containsKey(w)) {
                    parent.put(w, v);
                    queue.add(w);
                }
            }
        }
        return List.of(start);
    }
}
