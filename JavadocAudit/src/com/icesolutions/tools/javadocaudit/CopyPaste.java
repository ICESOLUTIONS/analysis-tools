package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds the same description, word for word, on members with different names.
 * <ul>
 * <li>In one file: every copy is reported.</li>
 * <li>Across files: a copy is reported when the text fits the other member's name and not its own.
 * Two files that share several descriptions are parallel classes doing the same job in different
 * contexts, copied on purpose, and are left alone.</li>
 * </ul>
 */
final class CopyPaste {
    /** One description and the members that share it. */
    record Cluster(String text, List<Decl> members) {}

    private static final int MIN_WORDS = 5;
    /** Above this many members in one file a shared text is boilerplate, reported once. */
    private static final int BIG = 8;
    /** Two files sharing this many descriptions are parallel classes. */
    static final int PARALLEL = 2;
    /** A text in more files than this is boilerplate: it doesn't make files parallel. */
    private static final int BOILERPLATE_FILES = 30;

    final List<Cluster> clusters = new ArrayList<>();

    void run(List<SourceFile> files, Set<Decl> skip, Findings out) {
        Map<String, List<Decl>> groups = new LinkedHashMap<>();
        for (SourceFile f : files) {
            if (f.generated) continue;
            for (Decl d : f.decls) {
                if (d.doc == null || d.local || d.kind == Decl.Kind.CONSTRUCTOR || skip.contains(d) || isLogger(d)) continue;
                String norm = normalize(d.doc.text);
                if (norm.split(" ").length < MIN_WORDS) continue;
                groups.computeIfAbsent(norm, k -> new ArrayList<>()).add(d);
            }
        }
        Map<String, Integer> shared = sharedTexts(groups);
        for (Map.Entry<String, List<Decl>> e : groups.entrySet()) {
            List<Decl> group = e.getValue();
            if (group.size() < 2) continue;
            if (constantFamily(group)) continue;
            Map<Decl, String> ids = identities(group);
            if (new LinkedHashSet<>(ids.values()).size() < 2) continue;
            String text = e.getKey();
            int id = clusters.size();
            boolean any = false;

            // when the text fits the name of exactly one of them, that one is the original
            String squashed = text.replace(" ", "");
            Set<String> fitting = new LinkedHashSet<>();
            Decl original = null;
            for (Decl d : group) {
                if (fits(d, text, squashed)) {
                    fitting.add(ids.get(d));
                    if (original == null) original = d;
                }
            }
            Set<Decl> done = new HashSet<>();
            if (fitting.size() == 1) {
                String fit = fitting.iterator().next();
                for (Decl d : group) {
                    if (ids.get(d).equals(fit)) continue;
                    if (d.file != original.file && shared.getOrDefault(pair(d.file, original.file), 0) >= PARALLEL) continue;
                    report(out, d, id, "Same description as " + where(original) + ", which it fits: copied without adapting? "
                            + Words.quote(d.doc.text, 60));
                    done.add(d);
                    any = true;
                }
            }
            // in one file, every copy
            Map<SourceFile, List<Decl>> byFile = new LinkedHashMap<>();
            for (Decl d : group) byFile.computeIfAbsent(d.file, k -> new ArrayList<>()).add(d);
            for (List<Decl> sub : byFile.values()) {
                Set<String> subIds = new HashSet<>();
                for (Decl d : sub) subIds.add(ids.get(d));
                if (subIds.size() < 2) continue;
                // the copies of the original's own file were reported as copies of it
                if (fitting.size() == 1 && sub.get(0).file == original.file) continue;
                if (sub.size() > BIG) {
                    Decl first = sub.get(0);
                    List<String> all = new ArrayList<>();
                    for (Decl d : sub) all.add(where(d));
                    Finding x = report(out, first, id, "The same description is on " + sub.size()
                            + " members with different names, e.g. " + Words.joinSome(all.subList(1, all.size()), 3) + ": "
                            + Words.quote(first.doc.text, 60));
                    if (x != null) x.snippet = first.doc.text + "\n\nOn:\n" + String.join("\n", all);
                    any = true;
                    continue;
                }
                for (Decl d : sub) {
                    if (done.contains(d) || fitting.size() == 1 && ids.get(d).equals(fitting.iterator().next())) continue;
                    List<String> others = new ArrayList<>();
                    for (Decl o : sub) {
                        if (o != d && !ids.get(o).equals(ids.get(d))) others.add(where(o));
                    }
                    if (others.isEmpty()) continue;
                    report(out, d, id, "Same description as " + Words.joinSome(others, 3) + ": " + Words.quote(d.doc.text, 60));
                    any = true;
                }
            }
            if (any) clusters.add(new Cluster(group.get(0).doc.text, group));
        }
    }

    /** For each pair of files, how many descriptions they share. */
    private static Map<String, Integer> sharedTexts(Map<String, List<Decl>> groups) {
        Map<String, Integer> out = new HashMap<>();
        for (List<Decl> group : groups.values()) {
            Set<SourceFile> in = new LinkedHashSet<>();
            for (Decl d : group) in.add(d.file);
            if (in.size() < 2 || in.size() > BOILERPLATE_FILES) continue;
            List<SourceFile> list = new ArrayList<>(in);
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) out.merge(pair(list.get(i), list.get(j)), 1, Integer::sum);
            }
        }
        return out;
    }

    private static String pair(SourceFile a, SourceFile b) {
        return a.rel.compareTo(b.rel) < 0 ? a.rel + "\n" + b.rel : b.rel + "\n" + a.rel;
    }

    private static Finding report(Findings out, Decl d, int cluster, String message) {
        Finding x = out.add(Rule.COPIED_DESCRIPTION, d, d.doc.line, message);
        if (x != null) x.cluster = cluster;
        return x;
    }

    private static String where(Decl d) {
        return d.label() + " (" + d.file.rel.substring(d.file.rel.lastIndexOf('/') + 1) + ":" + d.doc.line + ")";
    }

    /** Lower case words and operators, without {@inheritDoc}: "(this + val)" and "(this - val)" stay apart. */
    static String normalize(String text) {
        String t = text.replace("{@inheritDoc}", " ").toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            } else if ("+-*/%<>=&|^~!".indexOf(c) >= 0 && i > 0 && t.charAt(i - 1) == ' ' && i + 1 < t.length()
                    && t.charAt(i + 1) == ' ') {
                sb.append(' ').append(c).append(' ');
            } else {
                sb.append(' ');
            }
        }
        return Words.collapse(sb);
    }

    /**
     * Members with the same identity may share a description: getName, setName and name; overloads;
     * getActionCommand and getActionCommandImpl; generateSecret and engineGenerateSecret.
     */
    private static Map<Decl, String> identities(List<Decl> group) {
        int n = group.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        String[] ids = new String[n];
        String[] names = new String[n];
        String[] initials = new String[n];
        for (int i = 0; i < n; i++) {
            Decl d = group.get(i);
            ids[i] = identity(d);
            names[i] = Words.baseName(d.name).toLowerCase(Locale.ROOT);
            List<String> words = Words.split(d.property() != null ? d.property() : d.name);
            initials[i] = words.size() >= 2 ? Words.initials(words) : null;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                boolean same = related(ids[i], ids[j]) || related(names[i], names[j]) || variant(names[i], names[j])
                        || ids[i].equals(initials[j]) || ids[j].equals(initials[i]);
                if (same) parent[find(parent, j)] = find(parent, i);
            }
        }
        Map<Decl, String> out = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) out.put(group.get(i), ids[find(parent, i)]);
        return out;
    }

    /** The same, or one inside the other: name and getName, getIV and engineGetIV. */
    private static boolean related(String a, String b) {
        if (a.equals(b)) return true;
        String shorter = a.length() <= b.length() ? a : b;
        String longer = shorter == a ? b : a;
        return shorter.length() >= 4 && longer.contains(shorter);
    }

    /** Long names a few letters apart: powerOfTwoD and powerOfTwoF, checkObjFieldValueTypes and checkObjectFieldValueTypes. */
    private static boolean variant(String a, String b) {
        int len = Math.min(a.length(), b.length());
        return len >= 8 && Words.distance(a, b) <= Math.max(1, len / 6);
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) i = parent[i] = parent[parent[i]];
        return i;
    }

    static String identity(Decl d) {
        String p = d.property();
        if (p != null) return p.toLowerCase(Locale.ROOT).replace("_", "");
        return switch (d.kind) {
            case CONSTRUCTOR -> "<init>";
            case ENUM_CONSTANT -> d.name.toLowerCase(Locale.ROOT).replace("_", "");
            case PACKAGE -> "<package>" + d.name;
            case METHOD -> d.name.toLowerCase(Locale.ROOT);
            default -> "<type>" + d.name;
        };
    }

    /** The text mentions every telling word of the member's name. */
    private static boolean fits(Decl d, String text, String squashed) {
        String name = d.property() != null ? d.property() : d.name;
        int telling = 0;
        Set<String> tokens = new LinkedHashSet<>(List.of(text.split(" ")));
        for (String w : Words.split(name)) {
            if (w.length() > 1 && Words.isStop(w) || w.equals("is") || w.equals("has")) continue;
            telling++;
            boolean found = Words.mentions(w, tokens, squashed);
            if (!found) return false;
        }
        return telling > 0;
    }

    /** Constants of one class that share the first word of their names: a group described once, on purpose. */
    private static boolean constantFamily(List<Decl> group) {
        Decl owner = group.get(0).owner;
        String first = null;
        for (Decl d : group) {
            boolean constant = d.kind == Decl.Kind.ENUM_CONSTANT
                    || d.kind == Decl.Kind.FIELD && d.modifiers.contains("static") && d.modifiers.contains("final");
            if (!constant || d.owner != owner) return false;
            List<String> w = Words.split(d.name);
            if (w.isEmpty()) return false;
            if (first == null) first = w.get(0);
            else if (!first.equals(w.get(0))) return false;
        }
        return true;
    }

    private static boolean isLogger(Decl d) {
        if (d.kind != Decl.Kind.FIELD || d.type == null) return false;
        String t = Words.simpleType(d.type);
        return t.endsWith("Logger") || t.equals("Log") || t.equals("Category");
    }
}
