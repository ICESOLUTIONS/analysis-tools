package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small text helpers: splitting names into words, comparing words, edit distance. */
final class Words {
    private Words() {}

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");

    /** Words that say nothing about what a member is: left out when comparing a description with a name. */
    static final Set<String> STOP = Set.of(
            "the", "a", "an", "this", "that", "these", "those", "of", "for", "to", "is", "are", "be", "will", "it",
            "its", "and", "or", "in", "on", "from", "with", "by", "as", "at", "given", "specified", "new", "instance",
            "object", "default", "current", "simple", "helper", "utility", "util", "implementation", "get", "set",
            "return", "create", "construct", "constructor", "class", "interface", "method", "function", "field",
            "variable", "called", "call", "used", "use", "here", "do", "perform", "handle", "routine", "procedure",
            "invoke", "public", "private", "static", "member", "main", "which", "some", "all", "any");

    /** Words too common to show that a text is about a particular property. */
    static final Set<String> GENERIC = Set.of(
            "value", "name", "type", "status", "state", "data", "code", "text", "date", "time", "list", "count",
            "number", "index", "flag", "key", "info", "item", "object", "result", "string", "label", "title",
            "description", "mode", "level", "size", "length", "total", "amount", "user", "file", "path", "id",
            "map", "array", "message", "error", "event", "entry", "element", "field", "parameter", "param");

    /**
     * The text mentions the word, also abbreviated or inside a longer word: "alg" in "algorithm",
     * "width" in "arcWidth", "impl" in "implementation". Words of one or two letters must match a whole word.
     */
    static boolean mentions(String word, Collection<String> textWords, String squashed) {
        return mentions(word, textWords, squashed, false);
    }

    /** Loose: also a word with the same stem, "rotation" for "rotated". */
    static boolean mentions(String word, Collection<String> textWords, String squashed, boolean loose) {
        if (word.length() < 3) return textWords.contains(word);
        if (squashed.contains(word) || squashed.contains(stem(word))) return true;
        for (String t : textWords) {
            if (t.startsWith(word)) return true;
            if (word.length() <= 4 && abbreviates(word, t)) return true;
            // "sequencer" and "sequence", "rotation" and "rotated"
            int common = loose ? commonPrefix(word, t) : 0;
            if (common >= 5 && common * 10 >= Math.min(word.length(), t.length()) * 7) return true;
        }
        // "frc" for "font render context"
        if (word.length() <= 5 && textWords instanceof List<String> list) {
            for (int i = 0; i + word.length() <= list.size(); i++) {
                boolean all = true;
                for (int k = 0; k < word.length() && all; k++) {
                    String t = list.get(i + k);
                    all = !t.isEmpty() && t.charAt(0) == word.charAt(k);
                }
                if (all) return true;
            }
        }
        return false;
    }

    static int commonPrefix(String a, String b) {
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    /** "ctl" for "control", "msg" for "message", "ttl" for "timetolive": same first letter, the rest in order. */
    static boolean abbreviates(String abbr, String word) {
        if (abbr.isEmpty() || word.length() <= abbr.length() || abbr.charAt(0) != word.charAt(0)) return false;
        int i = 1;
        for (int j = 1; j < word.length() && i < abbr.length(); j++) {
            if (word.charAt(j) == abbr.charAt(i)) i++;
        }
        return i == abbr.length();
    }

    /** The first letters of the words: timeToLive into "ttl". */
    static String initials(List<String> words) {
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (!w.isEmpty()) sb.append(w.charAt(0));
        }
        return sb.toString();
    }

    /** The words of a text glued together, lower case: "the arcWidth value" into "thearcwidthvalue". */
    static String squash(Collection<String> words) {
        return String.join("", words);
    }

    /**
     * A name without the prefixes of old naming conventions: m_label, _label, mLabel, fLabel, sLabel,
     * myLabel, theLabel, aLabel and pLabel are all "label" (first letter as it was after the prefix).
     */
    static String baseName(String name) {
        String n = name;
        while (n.length() > 1 && n.charAt(0) == '_') n = n.substring(1);
        for (String p : new String[] {"m_", "s_", "g_", "f_", "my_", "the_"}) {
            if (n.length() > p.length() && n.startsWith(p)) return n.substring(p.length());
        }
        for (String p : new String[] {"m", "f", "s", "g", "my", "the", "a", "an", "p"}) {
            if (n.length() > p.length() + 1 && n.startsWith(p) && Character.isUpperCase(n.charAt(p.length()))
                    && Character.isLowerCase(n.charAt(p.length() + 1))) {
                String rest = n.substring(p.length());
                return Character.toLowerCase(rest.charAt(0)) + rest.substring(1);
            }
        }
        return n;
    }

    /** In {@link #STOP}, as written or stemmed. */
    static boolean isStop(String w) {
        return STOP.contains(w) || STOP.contains(stem(w)) || w.equals("does") || w.equals("was") || w.equals("has");
    }

    /** customerName, CUSTOMER_NAME and getHTTPHeader into lower-case words. */
    static List<String> split(String name) {
        List<String> out = new ArrayList<>(4);
        int n = name.length();
        int start = -1;
        for (int i = 0; i < n; i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '$') {
                if (start >= 0) out.add(name.substring(start, i).toLowerCase(Locale.ROOT));
                start = -1;
                continue;
            }
            if (start >= 0 && i > start) {
                char p = name.charAt(i - 1);
                boolean boundary = (Character.isUpperCase(c) && (Character.isLowerCase(p) || Character.isDigit(p)))
                        || (Character.isUpperCase(c) && Character.isUpperCase(p) && i + 1 < n && Character.isLowerCase(name.charAt(i + 1)))
                        || (Character.isDigit(c) && Character.isLetter(p));
                if (boundary) {
                    out.add(name.substring(start, i).toLowerCase(Locale.ROOT));
                    start = i;
                }
            }
            if (start < 0) start = i;
        }
        if (start >= 0 && start < n) out.add(name.substring(start).toLowerCase(Locale.ROOT));
        return out;
    }

    /** The words of a text (letters and digits), lower case. */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        int n = text.length();
        int start = -1;
        for (int i = 0; i <= n; i++) {
            boolean w = i < n && Character.isLetterOrDigit(text.charAt(i));
            if (w && start < 0) {
                start = i;
            } else if (!w && start >= 0) {
                out.add(text.substring(start, i).toLowerCase(Locale.ROOT));
                start = -1;
            }
        }
        return out;
    }

    /** Whitespace runs into one space, trimmed. */
    static String collapse(CharSequence s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                space = sb.length() > 0;
            } else {
                if (space) sb.append(' ');
                space = false;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** A crude stem, so that "names" matches "name" and "entries" matches "entry". */
    static String stem(String w) {
        if (w.length() > 4 && w.endsWith("ies")) return w.substring(0, w.length() - 3) + "y";
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) return w.substring(0, w.length() - 1);
        return w;
    }

    static Set<String> stems(Collection<String> words) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : words) out.add(stem(w));
        return out;
    }

    /** The first word of a text, lower case, or "". */
    static String firstWord(String text) {
        Matcher m = WORD.matcher(text);
        return m.find() ? m.group().toLowerCase(Locale.ROOT) : "";
    }

    /** Edit distance where swapping two neighbouring letters counts as one edit: "praam" is 1 from "param". */
    static int distance(String a, String b) {
        int[] prev2 = new int[b.length() + 1];
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    cur[j] = Math.min(cur[j], prev2[j - 2] + 1);
                }
            }
            int[] t = prev2;
            prev2 = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /** The candidate closest to the name, if it is close enough to be a typo or a small rename. */
    static String closest(String name, Collection<String> candidates) {
        String best = null;
        int bestD = Integer.MAX_VALUE;
        for (String c : candidates) {
            if (c.equalsIgnoreCase(name)) return c;
            int d = distance(name.toLowerCase(Locale.ROOT), c.toLowerCase(Locale.ROOT));
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        if (best == null) return null;
        int allowed = Math.max(1, Math.min(name.length(), best.length()) / 3);
        if (bestD <= allowed) return best;
        // a shortened or lengthened name: custId / customerId, id / customerId
        String n = name.toLowerCase(Locale.ROOT);
        String b = best.toLowerCase(Locale.ROOT);
        for (String c : candidates) {
            String cl = c.toLowerCase(Locale.ROOT);
            if (n.length() >= 3 && cl.length() >= 3 && (cl.startsWith(n) || n.startsWith(cl) || cl.endsWith(n) || n.endsWith(cl))) {
                return c;
            }
        }
        return b.equals(n) ? best : null;
    }

    /** java.util.List<String> into List, String[] into String[]. */
    static String simpleType(String type) {
        String t = type;
        int lt = t.indexOf('<');
        String suffix = "";
        if (lt >= 0) {
            int gt = t.lastIndexOf('>');
            suffix = gt >= 0 ? t.substring(gt + 1) : "";
            t = t.substring(0, lt);
        }
        int dot = t.lastIndexOf('.');
        if (dot >= 0) t = t.substring(dot + 1);
        return t + suffix;
    }

    /** The last segment of a dotted name. */
    static String simpleName(String name) {
        int lt = name.indexOf('<');
        if (lt >= 0) name = name.substring(0, lt);
        int dot = name.lastIndexOf('.');
        return (dot >= 0 ? name.substring(dot + 1) : name).strip();
    }

    /** Shortens a text for a message, in quotes. */
    static String quote(String text, int max) {
        String t = text.strip().replaceAll("\\s+", " ");
        if (t.length() > max) t = t.substring(0, max - 1).strip() + "…";
        return "\"" + t + "\"";
    }

    static String join(Collection<String> items) {
        return String.join(", ", items);
    }

    /** "a, b and 3 more". */
    static String joinSome(List<String> items, int max) {
        if (items.size() <= max) return String.join(", ", items);
        return String.join(", ", items.subList(0, max)) + " and " + (items.size() - max) + " more";
    }

    static String plural(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** Upper-case humps in a class name: OrderService has 2. */
    static int humps(String name) {
        int n = 0;
        for (int i = 0; i < name.length(); i++) {
            if (Character.isUpperCase(name.charAt(i)) && (i == 0 || !Character.isUpperCase(name.charAt(i - 1)))) n++;
        }
        return n;
    }
}
