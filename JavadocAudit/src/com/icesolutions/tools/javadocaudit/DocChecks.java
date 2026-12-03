package com.icesolutions.tools.javadocaudit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The checks of one declaration and its javadoc. */
final class DocChecks {
    static final Set<String> BLOCK_TAGS = Set.of(
            "author", "deprecated", "exception", "hidden", "param", "provides", "return", "see", "serial",
            "serialData", "serialField", "since", "throws", "uses", "version", "spec", "apiNote", "implSpec", "implNote");
    static final Set<String> INLINE_TAGS = Set.of(
            "code", "docRoot", "index", "inheritDoc", "link", "linkplain", "literal", "return", "summary",
            "systemProperty", "value", "snippet");
    /** Tags of the JDK's own build that javac reports as unknown. */
    /** Tags the JDK and IDEs use that the standard doclet doesn't know. */
    private static final Set<String> EXTRA_TAGS = Set.of("apiNote", "implSpec", "implNote", "jls", "jvms", "noinspection");

    /** @todo, @TODO:, @fixme: reported as TODO. */
    private static boolean isTodoTag(String name) {
        String n = name.endsWith(":") ? name.substring(0, name.length() - 1) : name;
        return n.equalsIgnoreCase("todo") || n.equalsIgnoreCase("fixme");
    }

    static final Set<String> HTML = Set.of(
            "a", "abbr", "acronym", "address", "applet", "area", "article", "aside", "b", "base", "basefont", "bdi",
            "bdo", "big", "blink", "blockquote", "body", "br", "button", "caption", "center", "cite", "code", "col",
            "colgroup", "dd", "del", "details", "dfn", "dir", "div", "dl", "dt", "em", "embed", "figcaption", "figure",
            "font", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hr",
            "html", "i", "iframe", "img", "input", "ins", "isindex", "kbd", "label", "legend", "li", "link", "listing",
            "main", "map", "mark", "marquee", "menu", "meta", "nav", "nobr", "noframes", "noscript", "object", "ol",
            "optgroup", "option", "p", "param", "picture", "plaintext", "pre", "q", "s", "samp", "script", "section",
            "select", "small", "source", "spacer", "span", "strike", "strong", "style", "sub", "summary", "sup", "table",
            "tbody", "td", "template", "textarea", "tfoot", "th", "thead", "time", "title", "tr", "track", "tt", "u",
            "ul", "var", "video", "wbr", "xmp");
    private static final Set<String> OBSOLETE_HTML = Set.of(
            "tt", "center", "font", "big", "strike", "acronym", "applet", "basefont", "dir", "frame", "frameset",
            "noframes", "isindex", "blink", "marquee", "xmp", "listing", "plaintext", "nobr", "spacer");
    private static final Set<String> VOID_HTML = Set.of(
            "br", "hr", "img", "wbr", "area", "base", "col", "embed", "input", "link", "meta", "param", "source", "track",
            "basefont", "isindex", "frame", "spacer");
    private static final Set<String> OPTIONAL_END = Set.of(
            "p", "li", "dt", "dd", "tr", "td", "th", "thead", "tbody", "tfoot", "option", "optgroup", "colgroup",
            "caption", "html", "head", "body");
    private static final Set<String> TEST_ANNOTATIONS = Set.of(
            "Test", "Before", "After", "BeforeClass", "AfterClass", "BeforeEach", "AfterEach", "BeforeAll", "AfterAll",
            "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate", "Ignore", "Disabled");

    private static final Pattern CTOR_SUBJECT = Pattern.compile(
            "^(?i:creates|constructs|instantiates|initiali[sz]es|builds|makes)\\s+(?i:a\\s+|an\\s+|the\\s+)?(?i:new\\s+)?"
                    + "(?i:(?:empty|default)\\s+)?(?i:instance\\s+of\\s+(?i:a\\s+|an\\s+|the\\s+)?)?(?i:new\\s+)?([A-Z][A-Za-z0-9_]*)\\b"
                    + "|^(?i:constructor|ctor)\\s+(?i:for|of)\\s+(?i:the\\s+|a\\s+|an\\s+)?([A-Z][A-Za-z0-9_]*)\\b"
                    + "|^(?i:the\\s+|a\\s+)?([A-Z][A-Za-z0-9_]*)\\s+(?i:constructor)\\b");
    private static final Pattern CLASS_SUBJECT = Pattern.compile(
            "^(?:(?i:the|this)\\s+(?:(?i:class|interface)\\s+)?)?([A-Z][A-Za-z0-9_]*)\\b(?!'s|\\s+(?i:that|which|with|of|for)\\b)"
                    + "|^(?i:an?\\s+|the\\s+)?(?i:implementation|subclass|extension|specialization)\\s+(?i:of)\\s+(?i:the\\s+|an?\\s+)?([A-Z][A-Za-z0-9_]*)\\b");

    /** After a class name: the subject is a kind of that class. */
    private static final Pattern KIND_OF = Pattern.compile(
            "(?i)\\s+(implementation|impl|subclass|sub-class|extension|specialization|wrapper|adapter|decorator|proxy|"
                    + "variant|version|based|compatible|factory|provider|delegate|helper|support)\\b");

    private final Settings settings;
    private final Index index;
    private final Findings out;

    DocChecks(Settings settings, Index index, Findings out) {
        this.settings = settings;
        this.index = index;
        this.out = out;
    }

    /** Public API in the visibility the user asked for. */
    boolean inScope(Decl d) {
        return !d.local && !d.file.generated && d.effectiveVisibility().ordinal() <= settings.visibility.ordinal();
    }

    /** Members that need no javadoc of their own. */
    static boolean exempt(Decl d) {
        if (d.override == Boolean.TRUE || d.nonJavadocMarker) return true;
        if (d.kind == Decl.Kind.FIELD && (d.name.equals("serialVersionUID") || d.name.equals("serialPersistentFields"))) {
            return true;
        }
        if (d.kind == Decl.Kind.METHOD) {
            for (String a : d.annotations) {
                if (TEST_ANNOTATIONS.contains(a)) return true;
            }
            Decl t = d.owner;
            if (t != null && t.superclass != null && t.superclass.endsWith("TestCase")
                    && (d.name.startsWith("test") || d.name.equals("setUp") || d.name.equals("tearDown") || d.name.equals("suite"))) {
                return true;
            }
        }
        return false;
    }

    void check(Decl d) {
        if (d.doc == null) {
            missing(d);
            return;
        }
        Doc doc = d.doc;
        boolean api = inScope(d);
        if (doc.isEmpty()) {
            out.add(Rule.EMPTY_JAVADOC, d, doc.line, d.describe() + " has an empty javadoc comment");
            return;
        }
        boolean placeholder = placeholders(d, doc);
        todo(d, doc);
        tags(d, doc);
        malformed(d, doc);
        html(d, doc);
        if (d.isMethodLike() && !(d.owner != null && d.owner.kind == Decl.Kind.ANNOTATION)) {
            methodTags(d, doc, api);
        } else if (d.kind.isType()) {
            typeTags(d, doc);
        } else if (!d.isMethodLike() && !doc.tags("return").isEmpty()) {
            out.add(Rule.RETURN_ON_VOID, d, doc.tags("return").get(0).line(), "@return on a " + d.kind.word());
        }
        deprecation(d, doc);
        inheritDoc(d, doc);
        links(d, doc);
        if (!placeholder) {
            contradicts(d, doc);
            describesOther(d, doc);
            namesOtherClass(d, doc);
            if (api) trivial(d, doc);
            summary(d, doc, api);
        }
        if (api && doc.text.isBlank() && !doc.inheritDoc && !doc.inlineReturn && d.override != Boolean.TRUE) {
            out.add(Rule.NO_DESCRIPTION, d, doc.line, d.describe() + " has tags but no description");
        }
    }

    // ---- missing ----

    private void missing(Decl d) {
        if (!inScope(d) || d.kind == Decl.Kind.PACKAGE) return;
        if (d.annotations.contains("Deprecated")) {
            out.add(Rule.DEPRECATION, d, d.line, "@Deprecated without any javadoc: say why and what to use instead");
        }
        if (exempt(d)) return;
        if (!d.above.isEmpty() && looksLikeDescription(d.above)) {
            Comment c = d.above.get(0);
            String kind = c.kind == Comment.Kind.LINE ? "// comment" : "/* comment";
            Finding f = out.add(Rule.NOT_JAVADOC, d, c.line, d.describe() + " is described in a " + kind
                    + " that javadoc ignores: make it /** … */");
            if (f != null) f.snippet = joinText(d.above) + "\n" + d.signature;
            return;
        }
        String msg = d.describe() + " has no javadoc";
        if (d.override == null && d.overrideHint != null) msg += " (may override a method of " + d.overrideHint + ")";
        out.add(Rule.MISSING_JAVADOC, d, d.line, msg);
    }

    static String joinText(List<Comment> comments) {
        StringBuilder sb = new StringBuilder();
        for (Comment c : comments) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(c.text);
        }
        return sb.toString();
    }

    private static boolean looksLikeDescription(List<Comment> comments) {
        List<String> lines = new ArrayList<>();
        for (Comment c : comments) lines.addAll(c.lines());
        String text = String.join(" ", lines);
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("copyright") || lower.contains("license") || lower.contains("licence")
                || lower.contains("all rights reserved") || lower.contains("$non-nls")) {
            return false;
        }
        if (lower.startsWith("todo") || lower.startsWith("fixme") || lower.startsWith("xxx") || lower.startsWith("hack")
                || lower.startsWith("-")) {
            return false;
        }
        if (CodeInComments.codeLines(lines) * 2 >= Math.max(1, nonBlank(lines))) return false;
        int words = 0;
        for (String w : Words.words(text)) {
            if (w.chars().anyMatch(Character::isLetter)) words++;
        }
        boolean block = comments.get(0).kind == Comment.Kind.BLOCK;
        return words >= (block ? 3 : 4);
    }

    private static int nonBlank(List<String> lines) {
        int n = 0;
        for (String l : lines) {
            if (!l.isBlank()) n++;
        }
        return n;
    }

    // ---- placeholders, TODO ----

    private boolean placeholders(Decl d, Doc doc) {
        String raw = d.docComment.cleaned();
        String[] ph = Patterns.placeholder(raw);
        if (ph != null) {
            out.add(Rule.PLACEHOLDER, d, doc.line, ph[0] + ": " + Words.quote(ph[1], 70));
            return true;
        }
        if (Patterns.isPlaceholderOnly(doc.text)) {
            out.add(Rule.PLACEHOLDER, d, doc.line, "The description is just " + Words.quote(doc.text, 40));
            return true;
        }
        return false;
    }

    private void todo(Decl d, Doc doc) {
        String t = Patterns.todo(d.docComment.cleaned());
        boolean tag = false;
        for (Doc.Unknown u : doc.unknown) {
            if (isTodoTag(u.name())) tag = true;
        }
        if (t != null) {
            out.add(Rule.TODO, d, doc.line, Words.quote(t, 90));
        } else if (tag) {
            out.add(Rule.TODO, d, doc.line, "@todo tag in the javadoc");
        }
    }

    // ---- tags ----

    private void tags(Decl d, Doc doc) {
        List<String> unknown = new ArrayList<>();
        int unknownLine = 0;
        boolean annotationLike = false, xdoclet = false;
        for (Doc.Unknown u : doc.unknown) {
            String n = u.name();
            if (EXTRA_TAGS.contains(n) || settings.allowsTag(n) || isTodoTag(n)) continue;
            // a standard tag newer than the JDK running this tool (@snippet, @spec on JDK 17)
            if ((u.inline() ? INLINE_TAGS : BLOCK_TAGS).contains(n)) continue;
            if (!u.inline() && INLINE_TAGS.contains(n)) {
                out.add(Rule.TAG_TYPO, d, u.line(), "@" + n + " must be written inline: {@" + n + " …}");
                continue;
            }
            if (u.inline() && BLOCK_TAGS.contains(n)) {
                out.add(Rule.TAG_TYPO, d, u.line(), "{@" + n + "} is a block tag" + (n.equals("see") ? ": use {@link …}" : ""));
                continue;
            }
            String typo = typo(n, u.inline());
            if (typo != null) {
                out.add(Rule.TAG_TYPO, d, u.line(), "@" + n + ": did you mean @" + typo + "?");
                continue;
            }
            if (!unknown.contains("@" + n)) unknown.add("@" + n);
            if (unknownLine == 0) unknownLine = u.line();
            if (Character.isUpperCase(n.charAt(0))) annotationLike = true;
            if (n.contains(".") || n.contains(":")) xdoclet = true;
        }
        if (!unknown.isEmpty()) {
            String hint = annotationLike ? " (an annotation in example code? write {@literal @}Name)"
                    : xdoclet ? " (XDoclet or similar)" : "";
            out.add(Rule.UNKNOWN_TAG, d, unknownLine, "Unknown " + (unknown.size() == 1 ? "tag " : "tags ")
                    + Words.joinSome(unknown, 4) + hint);
        }
        List<String> empty = new ArrayList<>();
        int emptyLine = 0;
        for (Doc.Tag t : doc.tags) {
            if (!t.text().isBlank()) continue;
            String label = switch (t.name()) {
                case "param" -> "@param " + (t.typeParam() ? "<" + t.arg() + ">" : t.arg());
                case "throws", "exception" -> "@" + t.name() + " " + t.arg();
                case "return", "since", "author", "version" -> "@" + t.name();
                default -> null;
            };
            if (label != null) {
                empty.add(label);
                if (emptyLine == 0) emptyLine = t.line();
            }
        }
        if (!empty.isEmpty()) {
            out.add(Rule.EMPTY_TAG, d, emptyLine, Words.joinSome(empty, 4) + (empty.size() == 1 ? " has" : " have") + " no text");
        }
    }

    private static String typo(String name, boolean inline) {
        Set<String> known = inline ? INLINE_TAGS : BLOCK_TAGS;
        String best = null;
        int bestD = Integer.MAX_VALUE;
        for (String k : known) {
            if (k.equalsIgnoreCase(name)) return k;
            int dist = Words.distance(name.toLowerCase(Locale.ROOT), k.toLowerCase(Locale.ROOT));
            if (dist < bestD) {
                bestD = dist;
                best = k;
            }
        }
        if (name.equalsIgnoreCase("params") || name.equalsIgnoreCase("returns") || name.equalsIgnoreCase("exceptions")) {
            return best;
        }
        int allowed = name.length() <= 3 ? 0 : name.length() <= 6 ? 1 : 2;
        return bestD <= allowed ? best : null;
    }

    private void malformed(Decl d, Doc doc) {
        List<String> issues = new ArrayList<>();
        int line = 0;
        for (Doc.Problem p : doc.problems) {
            issues.add(describe(p));
            if (line == 0) line = p.line();
        }
        Set<String> seen = new HashSet<>();
        for (Doc.Html h : doc.html) {
            String n = h.name().toLowerCase(Locale.ROOT);
            if (HTML.contains(n) || !seen.add(h.name())) continue;
            String tag = "<" + (h.end() ? "/" : "") + h.name() + ">";
            boolean typeLike = Character.isUpperCase(h.name().charAt(0)) || h.name().length() == 1;
            issues.add(tag + " isn't HTML" + (typeLike ? " (generics? write {@code …<" + h.name() + ">})" : ""));
            if (line == 0) line = h.line();
        }
        if (!issues.isEmpty()) out.add(Rule.MALFORMED, d, line, Words.joinSome(new ArrayList<>(new LinkedHashSet<>(issues)), 3));
    }

    private static String describe(Doc.Problem p) {
        String msg = p.message();
        String text = p.text().strip();
        String first = text.isEmpty() ? "" : text.split("\\s+")[0];
        if (msg.contains("malformed HTML") && text.startsWith("<")) return "a bare '<': write &lt; or {@code …}";
        if (msg.contains("bad HTML entity") && text.startsWith("&")) return "a bare '&': write &amp;";
        if (msg.contains("incorrect use of inline tag")) return first + " without braces: write {" + first + " …}";
        if (msg.contains("unterminated inline tag")) return "unterminated " + Words.quote("{" + first, 30) + ": a } is missing";
        if (msg.contains("identifier expected") && text.startsWith("@param")) return "@param without a name";
        if (msg.contains("reference not found") || msg.contains("unexpected text") && text.startsWith("@")) {
            return msg + " after " + first;
        }
        return msg + (text.isEmpty() ? "" : ": " + Words.quote(text, 30));
    }

    private void html(Decl d, Doc doc) {
        List<String> outdated = new ArrayList<>();
        int outdatedLine = 0;
        for (Doc.Html h : doc.html) {
            String n = h.name().toLowerCase(Locale.ROOT);
            String what = null;
            if (!h.end() && h.selfClosing()) what = "<" + h.name() + "/>";
            else if (!h.end() && OBSOLETE_HTML.contains(n)) what = "<" + h.name() + ">";
            if (what != null && !outdated.contains(what)) {
                outdated.add(what);
                if (outdatedLine == 0) outdatedLine = h.line();
            }
        }
        if (!outdated.isEmpty()) out.add(Rule.HTML_OUTDATED, d, outdatedLine, Words.joinSome(outdated, 4));

        for (Doc.Unknown u : doc.unknown) {
            // an annotation at the start of a line in <pre> splits the comment; the unknown tag says why
            if (Character.isUpperCase(u.name().charAt(0))) return;
        }
        if (!doc.problems.isEmpty()) return; // an unterminated tag swallows end tags
        List<String> issues = new ArrayList<>();
        int line = 0;
        Map<Integer, Deque<Doc.Html>> stacks = new HashMap<>();
        for (Doc.Html h : doc.html) {
            String n = h.name().toLowerCase(Locale.ROOT);
            if (!HTML.contains(n)) continue;
            Deque<Doc.Html> stack = stacks.computeIfAbsent(h.section(), k -> new ArrayDeque<>());
            String issue = null;
            if (!h.end()) {
                if (!h.selfClosing() && !VOID_HTML.contains(n)) stack.push(h);
            } else if (VOID_HTML.contains(n)) {
                issue = "</" + h.name() + "> isn't allowed";
            } else {
                boolean found = false;
                for (Doc.Html open : stack) {
                    if (open.name().equalsIgnoreCase(n)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    issue = "</" + h.name() + "> without <" + h.name() + ">";
                } else {
                    while (!stack.isEmpty()) {
                        Doc.Html top = stack.pop();
                        String tn = top.name().toLowerCase(Locale.ROOT);
                        if (tn.equals(n)) break;
                        if (!OPTIONAL_END.contains(tn)) {
                            issues.add("<" + top.name() + "> not closed");
                            if (line == 0) line = top.line();
                        }
                    }
                }
            }
            if (issue != null) {
                issues.add(issue);
                if (line == 0) line = h.line();
            }
        }
        for (Deque<Doc.Html> stack : stacks.values()) {
            for (Doc.Html open : stack) {
                if (!OPTIONAL_END.contains(open.name().toLowerCase(Locale.ROOT))) {
                    issues.add("<" + open.name() + "> not closed");
                    if (line == 0) line = open.line();
                }
            }
        }
        if (!issues.isEmpty()) out.add(Rule.HTML_UNBALANCED, d, line, Words.joinSome(new ArrayList<>(new LinkedHashSet<>(issues)), 3));
    }

    // ---- @param, @return, @throws ----

    private void methodTags(Decl d, Doc doc, boolean api) {
        Set<String> params = new LinkedHashSet<>(d.params);
        Set<String> seen = new HashSet<>();
        Set<String> documented = new LinkedHashSet<>();
        List<Doc.Tag> unknown = new ArrayList<>();
        for (Doc.Tag t : doc.tags("param")) {
            String name = t.arg();
            if (name.isEmpty()) continue;
            if (!seen.add((t.typeParam() ? "<" : "") + name)) {
                out.add(Rule.DUPLICATE_TAG, d, t.line(), "@param " + name + " appears twice");
                continue;
            }
            if (t.typeParam()) {
                if (HTML.contains(name.toLowerCase(Locale.ROOT)) && !d.typeParams.contains(name)) {
                    out.add(Rule.MALFORMED, d, t.line(), "@param <" + name + ">…: javadoc reads <" + name
                            + "> as a type parameter; write the parameter name without HTML");
                } else if (!d.typeParams.contains(name)) {
                    out.add(Rule.PARAM_UNKNOWN, d, t.line(), "@param <" + name + ">: there is no type parameter " + name
                            + (d.typeParams.isEmpty() ? "" : " (type parameters: " + Words.join(d.typeParams) + ")"));
                }
            } else if (params.contains(name)) {
                documented.add(name);
            } else {
                unknown.add(t);
            }
        }
        Set<String> undocumented = new LinkedHashSet<>(params);
        undocumented.removeAll(documented);
        if (!unknown.isEmpty()) {
            if (params.isEmpty()) {
                out.add(Rule.PARAM_UNKNOWN, d, unknown.get(0).line(), "@param " + names(unknown) + ", but " + d.name
                        + "() has no parameters");
            } else if (documented.isEmpty() && unknown.size() >= 2 && unknown.size() >= params.size()
                    && renames(unknown, undocumented) == 0) {
                out.add(Rule.PARAM_UNKNOWN, d, unknown.get(0).line(), "None of the @param names (" + names(unknown)
                        + ") match the parameters (" + Words.join(params) + "): the comment belongs to another method?");
                undocumented.clear();
            } else {
                for (Doc.Tag u : unknown) {
                    String guess = Words.closest(u.arg(), undocumented);
                    if (guess == null && unknown.size() == 1 && undocumented.size() == 1) guess = undocumented.iterator().next();
                    String msg = "@param " + u.arg() + ": no such parameter";
                    if (guess != null) {
                        undocumented.remove(guess);
                        msg += " (renamed to " + guess + "?)";
                    } else if (params.size() <= 6) {
                        msg += " (parameters: " + Words.join(params) + ")";
                    }
                    out.add(Rule.PARAM_UNKNOWN, d, u.line(), msg);
                }
            }
        }
        // a malformed comment (an unterminated {@link, @link without braces) may have swallowed tags
        boolean inherits = d.override == Boolean.TRUE || doc.inheritDoc || d.nonJavadocMarker || !doc.problems.isEmpty();
        if (!undocumented.isEmpty() && !inherits) {
            if (!documented.isEmpty() || !unknown.isEmpty()) {
                out.add(Rule.PARAMS_STALE, d, doc.line, "Documents " + (documented.isEmpty() ? "other parameters" : Words.join(documented))
                        + " but not " + Words.join(undocumented));
            } else if (api && !doc.text.isBlank()) {
                out.add(Rule.MISSING_PARAM, d, doc.line, "No @param for " + Words.join(undocumented));
            }
        }

        boolean isVoid = d.kind == Decl.Kind.CONSTRUCTOR || "void".equals(d.type);
        List<Doc.Tag> returns = doc.tags("return");
        if (returns.size() > 1) out.add(Rule.DUPLICATE_TAG, d, returns.get(1).line(), "@return appears " + returns.size() + " times");
        if (isVoid && (!returns.isEmpty() || doc.inlineReturn)) {
            int line = returns.isEmpty() ? doc.line : returns.get(0).line();
            String what = returns.isEmpty() || returns.get(0).text().isBlank() ? "" : ": " + Words.quote(returns.get(0).text(), 50);
            out.add(Rule.RETURN_ON_VOID, d, line, "@return on a " + (d.kind == Decl.Kind.CONSTRUCTOR ? "constructor" : "void method") + what);
        } else if (!isVoid && returns.isEmpty() && !doc.inlineReturn && !inherits && api && !doc.text.isBlank()) {
            String first = Words.firstWord(doc.text);
            if (!Set.of("return", "returns", "get", "gets").contains(first)) {
                out.add(Rule.MISSING_RETURN, d, doc.line, "No @return: what does the " + Words.simpleType(d.type) + " it returns mean?");
            }
        }

        List<Doc.Tag> thrown = doc.tags("throws", "exception");
        Set<String> documentedEx = new LinkedHashSet<>();
        for (Doc.Tag t : thrown) {
            String x = t.arg();
            if (x.isEmpty()) continue;
            documentedEx.add(x);
            if (d.throwsTypes.contains(x)) continue;
            boolean related = false;
            for (String y : d.throwsTypes) {
                if (index.isSubclass(x, y) || index.isSubclass(y, x)) related = true;
            }
            if (!related && index.isUnchecked(x) == Boolean.FALSE) {
                out.add(Rule.THROWS_NOT_DECLARED, d, t.line(), "@" + t.name() + " " + x + ", but " + d.name + "() doesn't declare it"
                        + (d.throwsTypes.isEmpty() ? "" : " (it throws " + Words.join(d.throwsTypes) + ")"));
            }
        }
        if (!inherits && api && !doc.text.isBlank()) {
            List<String> missing = new ArrayList<>();
            for (String y : d.throwsTypes) {
                boolean ok = false;
                for (String x : documentedEx) {
                    if (x.equals(y) || index.isSubclass(y, x) || index.isSubclass(x, y)) ok = true;
                }
                if (!ok) missing.add(y);
            }
            if (!missing.isEmpty()) {
                out.add(Rule.MISSING_THROWS, d, doc.line, "No @throws for " + Words.join(missing) + ": when is it thrown?");
            }
        }
    }

    private static String names(List<Doc.Tag> tags) {
        List<String> n = new ArrayList<>();
        for (Doc.Tag t : tags) n.add(t.arg());
        return Words.join(n);
    }

    private static int renames(List<Doc.Tag> unknown, Set<String> undocumented) {
        int n = 0;
        for (Doc.Tag u : unknown) {
            if (Words.closest(u.arg(), undocumented) != null) n++;
        }
        return n;
    }

    private void typeTags(Decl d, Doc doc) {
        Set<String> seen = new HashSet<>();
        for (Doc.Tag t : doc.tags("param")) {
            String name = t.arg();
            if (name.isEmpty()) continue;
            if (!seen.add((t.typeParam() ? "<" : "") + name)) {
                out.add(Rule.DUPLICATE_TAG, d, t.line(), "@param " + name + " appears twice");
            } else if (t.typeParam()) {
                if (!d.typeParams.contains(name)) {
                    out.add(Rule.PARAM_UNKNOWN, d, t.line(), "@param <" + name + ">: " + d.name + " has no type parameter " + name
                            + (d.typeParams.isEmpty() ? "" : " (it has " + Words.join(d.typeParams) + ")"));
                }
            } else if (d.kind == Decl.Kind.RECORD) {
                if (!d.recordComponents.contains(name)) {
                    String guess = Words.closest(name, d.recordComponents);
                    out.add(Rule.PARAM_UNKNOWN, d, t.line(), "@param " + name + ": the record has no component " + name
                            + (guess != null ? " (renamed to " + guess + "?)" : ""));
                }
            } else {
                out.add(Rule.PARAM_UNKNOWN, d, t.line(), "@param " + name + " on a " + d.kind.word()
                        + ": only type parameters (<T>) can be documented here");
            }
        }
        if (!doc.tags("return").isEmpty()) {
            out.add(Rule.RETURN_ON_VOID, d, doc.tags("return").get(0).line(), "@return on a " + d.kind.word());
        }
    }

    // ---- deprecation, inheritDoc ----

    private void deprecation(Decl d, Doc doc) {
        boolean annotated = d.annotations.contains("Deprecated");
        List<Doc.Tag> dep = doc.tags("deprecated");
        if (dep.size() > 1) out.add(Rule.DUPLICATE_TAG, d, dep.get(1).line(), "@deprecated appears " + dep.size() + " times");
        if (annotated && dep.isEmpty()) {
            out.add(Rule.DEPRECATION, d, doc.line, "@Deprecated, but no @deprecated tag says why or what to use instead");
        } else if (!dep.isEmpty() && dep.get(0).text().isBlank()) {
            out.add(Rule.DEPRECATION, d, dep.get(0).line(), "@deprecated without text: why, and what to use instead?");
        } else if (!dep.isEmpty() && !annotated && d.kind != Decl.Kind.PACKAGE) {
            out.add(Rule.DEPRECATION, d, dep.get(0).line(), "@deprecated tag without the @Deprecated annotation");
        }
    }

    private void inheritDoc(Decl d, Doc doc) {
        if (!doc.inheritDoc) return;
        String why = switch (d.kind) {
            case CONSTRUCTOR -> "constructors don't inherit documentation";
            case FIELD, ENUM_CONSTANT -> "fields don't inherit documentation";
            case PACKAGE -> "packages don't inherit documentation";
            case METHOD -> d.isStatic() ? "static methods don't inherit documentation"
                    : d.modifiers.contains("private") ? "private methods don't override anything"
                    : d.override == Boolean.FALSE ? d.name + "() doesn't override anything in the code base" : null;
            default -> null;
        };
        if (why != null) out.add(Rule.INHERITDOC_MISUSE, d, doc.line, "{@inheritDoc}, but " + why);
    }

    // ---- links ----

    private void links(Decl d, Doc doc) {
        Map<String, Boolean> done = new HashMap<>();
        for (Doc.Ref r : doc.refs) {
            String sig = r.signature();
            int hash = sig.indexOf('#');
            if (hash < 0 || done.containsKey(sig)) continue;
            done.put(sig, true);
            String cls = sig.substring(0, hash).strip();
            String member = sig.substring(hash + 1);
            int paren = member.indexOf('(');
            String name = (paren >= 0 ? member.substring(0, paren) : member).strip();
            if (name.isEmpty() || name.startsWith("#")) continue; // Foo##anchor points into the page
            List<Decl> targets;
            boolean own = cls.isEmpty();
            if (own) {
                Decl t = d.type();
                if (t == null || t.anonymous) continue;
                targets = List.of(t);
            } else {
                targets = index.types(Words.simpleName(cls));
                if (targets.isEmpty()) continue;
                if (cls.contains(".") && Character.isLowerCase(cls.charAt(0))) {
                    List<Decl> match = new ArrayList<>();
                    for (Decl t : targets) {
                        if (cls.equals(qualifiedName(t))) match.add(t);
                    }
                    if (match.isEmpty()) continue;
                    targets = match;
                }
            }
            boolean ctor = false;
            for (Decl t : targets) {
                if (t.name.equals(name)) ctor = true;
            }
            if (ctor) continue;
            Index.Members m = index.members(targets, own);
            if (m.names().contains(name) || !m.complete()) continue;
            String guess = Words.closest(name, m.names());
            String tag = r.tag().equals("see") ? "@see " + sig : "{@" + r.tag() + " " + sig + "}";
            String where = own ? targets.get(0).name : Words.simpleName(cls);
            out.add(Rule.BROKEN_LINK, d, r.line(), tag + ": " + where + " has no member " + name
                    + (guess != null ? " (" + guess + "?)" : ""));
        }
    }

    private static String qualifiedName(Decl t) {
        StringBuilder sb = new StringBuilder(t.name);
        for (Decl o = t.owner; o != null; o = o.owner) sb.insert(0, o.name + ".");
        return t.file.pkg.isEmpty() ? sb.toString() : t.file.pkg + "." + sb;
    }

    // ---- what the text says ----

    private void contradicts(Decl d, Doc doc) {
        if (d.kind != Decl.Kind.METHOD) return;
        String first = Words.firstWord(doc.text);
        if (first.isEmpty()) return;
        if (d.isSetter() && Set.of("returns", "return", "gets", "get", "retrieves", "fetches").contains(first)
                && !GETS_CALLED.matcher(doc.text).lookingAt()) {
            out.add(Rule.CONTRADICTS, d, doc.line, "Setter " + d.name + "() is described as a getter: " + Words.quote(doc.firstSentence, 60));
        } else if (d.isGetter() && Set.of("sets", "set", "assigns", "stores").contains(first)
                && !doc.text.matches("(?is)^sets?\\s+of\\b.*")) {
            out.add(Rule.CONTRADICTS, d, doc.line, "Getter " + d.name + "() is described as a setter: " + Words.quote(doc.firstSentence, 60));
        } else if ("void".equals(d.type) && Set.of("returns", "return").contains(first) && doc.tags("return").isEmpty()
                && !hasOutParameter(d) && !RETURNS_TO.matcher(doc.firstSentence).find()) {
            out.add(Rule.CONTRADICTS, d, doc.line, "Void method, but the comment says " + Words.quote(doc.firstSentence, 60));
        }
    }

    /** "Gets called by Hibernate": not a getter. */
    private static final Pattern GETS_CALLED = Pattern.compile(
            "(?i)gets?\\s+(called|invoked|used|executed|fired|triggered|run|notified|passed)\\b");

    /** "Returns the stream pointer to its previous position": returning something somewhere, not a result. */
    private static final Pattern RETURNS_TO = Pattern.compile("(?i)^returns?\\s+(\\S+\\s+){0,4}?(to|back)\\b");

    /** An array or a collection a void method may fill: it "returns" through that. */
    private static boolean hasOutParameter(Decl d) {
        for (String t : d.paramTypes) {
            String s = Words.simpleType(t);
            if (s.endsWith("]") || s.endsWith("...") || s.contains("List") || s.contains("Collection") || s.contains("Map")
                    || s.contains("Set") || s.contains("Buffer") || s.contains("Builder") || s.contains("Holder")
                    || s.contains("Point") || s.contains("Rectangle") || s.contains("Dimension")) {
                return true;
            }
        }
        return false;
    }

    private void describesOther(Decl d, Doc doc) {
        String prop = d.property();
        Decl type = d.owner;
        boolean serial = d.name.equals("serialPersistentFields") || d.name.equals("serialVersionUID");
        // constants are values of some other property: "Value of the MONTH field indicating August"
        boolean constant = d.kind == Decl.Kind.ENUM_CONSTANT
                || d.kind == Decl.Kind.FIELD && d.modifiers.contains("static") && d.modifiers.contains("final");
        if (prop != null && type != null && !d.local && !serial && !constant) {
            Map<String, List<String>> siblings = new LinkedHashMap<>();
            for (Decl m : type.members) {
                String p = m.property();
                if (p != null) siblings.putIfAbsent(p.toLowerCase(Locale.ROOT).replace("_", ""), Words.split(p));
            }
            Set<String> context = classWords(d);
            context.addAll(typeWords(d.type));
            String other = otherSubject(Words.split(prop), siblings, doc.firstSentence, d.kind == Decl.Kind.FIELD, context);
            if (other != null) {
                out.add(Rule.DESCRIBES_OTHER, d, doc.line, d.name + (d.kind == Decl.Kind.FIELD ? "" : "()") + " is described as "
                        + Words.quote(doc.firstSentence, 60) + ": that sounds like " + other);
            }
        }
        if (d.isMethodLike() && d.params.size() >= 2) {
            for (Doc.Tag t : doc.tags("param")) {
                if (t.typeParam() || !d.params.contains(t.arg()) || t.text().isBlank()) continue;
                // "@param listener the Runnable whose run() …" names the type, not the parameter runnable
                String ownType = Words.simpleType(d.paramTypes.get(d.params.indexOf(t.arg()))).toLowerCase(Locale.ROOT);
                Map<String, List<String>> siblings = new LinkedHashMap<>();
                for (String p : d.params) {
                    if (!p.equalsIgnoreCase(ownType)) siblings.put(p.toLowerCase(Locale.ROOT), Words.split(p));
                }
                Set<String> context = classWords(d);
                context.addAll(Words.stems(Words.split(d.name)));
                context.addAll(typeWords(d.type));
                context.addAll(typeWords(d.paramTypes.get(d.params.indexOf(t.arg()))));
                String other = otherSubject(Words.split(t.arg()), siblings, t.text(), false, context);
                if (other != null) {
                    out.add(Rule.DESCRIBES_OTHER, d, t.line(), "@param " + t.arg() + " is described as " + Words.quote(t.text(), 50)
                            + ": that sounds like parameter " + other);
                }
            }
        }
    }

    /** The words of the names of the member's class and the classes around it. */
    private static Set<String> classWords(Decl d) {
        Set<String> out = new HashSet<>();
        for (Decl o = d.owner; o != null; o = o.owner) out.addAll(Words.stems(Words.split(o.name)));
        return out;
    }

    /** The words of the names in a type: Map<String, LookupTable<Condition>> has map, string, lookup, table and condition. */
    static Set<String> typeWords(String type) {
        Set<String> out = new HashSet<>();
        if (type == null) return out;
        for (String id : type.split("[^A-Za-z0-9_$]+")) {
            if (!id.isEmpty()) out.addAll(Words.stems(Words.split(id)));
        }
        return out;
    }

    /** Every telling word of the sibling's name is in the class's name, the type or the method: it is context, not a mix-up. */
    private static boolean inContext(List<String> sibling, Set<String> context) {
        int telling = 0;
        for (String w : sibling) {
            if (Words.isStop(w) || NAME_PREFIXES.contains(w)) continue;
            telling++;
            if (!context.contains(Words.stem(w))) return false;
        }
        return telling > 0;
    }

    /** Words after the sibling's name that make it a reference, not the subject: "the model's extent". */
    private static final Set<String> REFERS = Set.of("s", "field", "property", "attribute", "column", "constant",
            "parameter", "param", "argument", "variable", "member", "setting", "option", "flag", "bit", "mask",
            "implementation", "impl");
    /** Names that say where, not what: getFirst(), hasNext(), head. */
    private static final Set<String> POSITIONAL = Set.of("first", "last", "next", "previous", "prev", "head", "tail",
            "top", "bottom", "front", "back", "current", "oldest", "newest", "latest", "earliest", "lowest", "highest");

    /** Words that start a clause: what comes after them isn't the subject. */
    private static final Set<String> CLAUSE = Set.of("that", "which", "who", "whose", "will", "to", "when", "if", "by",
            "where", "while", "after", "before", "during", "because", "since", "used", "called");
    /** Naming habits that say nothing about the member: myName, m_name, fName, theName. */
    private static final Set<String> NAME_PREFIXES = Set.of("my", "m", "f", "i", "the", "our", "its", "p", "a", "an", "_");

    /** Words that may come before the subject of a description: "Returns the value of the …". */
    private static final Set<String> LEAD = Set.of("value", "specifies", "indicates", "holds", "contains", "stores",
            "represents", "denotes", "defines", "describes", "retrieves", "fetches", "s");

    /**
     * The sibling a text is about instead of the subject: the text starts (after "Returns the" and the like)
     * with the sibling's words, and doesn't mention the words that set the subject apart from it.
     */
    private static String otherSubject(List<String> subjectWords, Map<String, List<String>> siblings, String text,
            boolean field, Set<String> context) {
        // ios, g, out: too short to tell what they stand for
        if (subjectWords.size() == 1 && subjectWords.get(0).length() <= 3) return null;
        // a field named data or list, getFirst(), hasNext(): the name says nothing to compare with
        if (subjectWords.size() == 1 && (field && Words.GENERIC.contains(Words.stem(subjectWords.get(0)))
                || POSITIONAL.contains(subjectWords.get(0)))) {
            return null;
        }
        List<String> words = Words.words(text);
        int start = 0;
        while (start < words.size() && (Words.isStop(words.get(start)) || LEAD.contains(words.get(start)))) {
            // "the object that will perform the action": the sibling isn't the subject of the sentence
            if (CLAUSE.contains(words.get(start))) return null;
            start++;
        }
        if (start >= words.size()) return null;
        Set<String> written = new HashSet<>();
        for (String token : text.split("[^A-Za-z0-9_]+")) {
            if (token.indexOf('_') > 0) written.add(token.toLowerCase(Locale.ROOT).replace("_", ""));
        }
        Set<String> textWords = Words.stems(words);
        String squashed = Words.squash(words);
        Set<String> subject = Words.stems(subjectWords);
        String subjectKey = String.join("", subjectWords);
        String best = null;
        int bestSize = 0;
        for (Map.Entry<String, List<String>> e : siblings.entrySet()) {
            if (e.getKey().equals(subjectKey)) continue;
            List<String> q = e.getValue();
            if (q.isEmpty() || start + q.size() > words.size() || subject.containsAll(Words.stems(q))) continue;
            boolean phrase = true;
            for (int i = 0; i < q.size(); i++) {
                if (!Words.stem(words.get(start + i)).equals(Words.stem(q.get(i)))) phrase = false;
            }
            if (!phrase) continue;
            String one = q.get(0);
            if (q.size() == 1 && (one.length() < 4 || Words.GENERIC.contains(one) || Words.isStop(one))) continue;
            // "The command translation" in CommandSnapshot, "The conditions per prefix" on a Map of
            // Condition: the class, the type or the method says what the words refer to
            if (inContext(q, context)) continue;
            // "the model's extent", "the MONTH field": the sibling owns or names what is described
            int after = start + q.size();
            if (after < words.size() && REFERS.contains(words.get(after))) continue;
            // "Used for WHEN_FOCUSED bindings": a constant named as code is a reference
            if (written.contains(e.getKey())) continue;
            // arcWidth described as "the width of the arc": a kind of the sibling
            if (subjectKey.contains(e.getKey())) continue;
            // getTTL described as "the time-to-live", g as "the Graphics": an abbreviation of the sibling
            String siblingKey = String.join("", q);
            // rangeAxes and rangeAxis
            int shorter = Math.min(subjectKey.length(), siblingKey.length());
            if (Words.distance(subjectKey, siblingKey) <= 2 && Words.commonPrefix(subjectKey, siblingKey) * 10 >= shorter * 7) {
                continue;
            }
            if (subjectKey.equals(Words.initials(q)) || (subjectKey.length() <= 4 && Words.abbreviates(subjectKey, siblingKey))
                    || (subjectKey.length() <= 2 && siblingKey.startsWith(subjectKey))) {
                continue;
            }
            Set<String> own = new HashSet<>(subject);
            own.removeAll(Words.stems(q));
            own.removeIf(w -> Words.isStop(w) || NAME_PREFIXES.contains(w));
            if (own.isEmpty()) continue;
            boolean mentionsOwn = false;
            for (String w : own) {
                if (textWords.contains(w) || Words.mentions(w, words, squashed, true)) mentionsOwn = true;
            }
            if (mentionsOwn) continue;
            if (q.size() > bestSize) {
                bestSize = q.size();
                best = toCamel(q);
            }
        }
        return best;
    }

    private static String toCamel(List<String> words) {
        StringBuilder sb = new StringBuilder(words.get(0));
        for (int i = 1; i < words.size(); i++) {
            String w = words.get(i);
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    private void namesOtherClass(Decl d, Doc doc) {
        if (!d.kind.isType() && d.kind != Decl.Kind.CONSTRUCTOR) return;
        Decl type = d.type();
        if (type == null || type.anonymous || type.local) return;
        Matcher m = (d.kind == Decl.Kind.CONSTRUCTOR ? CTOR_SUBJECT : CLASS_SUBJECT).matcher(doc.firstSentence);
        if (!m.find()) return;
        String x = null;
        for (int g = 1; g <= m.groupCount() && x == null; g++) x = m.group(g);
        String own = type.name;
        if (x == null || x.equals(own) || !index.isType(x)) return;
        // "HashMap.Node subclass", "Foo.bar() calls this", "KeyGenerator implementation for …": not the subject
        String after = doc.firstSentence.substring(m.end());
        List<String> next = Words.words(after.length() > 40 ? after.substring(0, 40) : after);
        if (!after.startsWith(".") && !next.isEmpty() && Words.split(own).contains(Words.stem(next.get(0)))) return;
        if (after.startsWith(".") && after.length() > 1 && !Character.isWhitespace(after.charAt(1)) || after.startsWith("#")
                || KIND_OF.matcher(after).lookingAt()) {
            return;
        }
        if (own.contains(x) || x.contains(own)) return;
        if ((d.kind.isType() || m.group(3) != null) && Words.humps(x) < 2) return;
        if (doc.text.contains(own) || mentionsAll(Words.split(own), doc.text)) return;
        if (index.supertypeNames(type).contains(x)) return;
        for (Decl o = type.owner; o != null; o = o.owner) {
            if (o.name.equals(x)) return;
        }
        for (Decl member : type.members) {
            if (member.name.equals(x)) return;
        }
        String what = d.kind == Decl.Kind.CONSTRUCTOR ? "Constructor of " + own : own;
        out.add(Rule.NAMES_OTHER_CLASS, d, doc.line, what + " is described as " + Words.quote(doc.firstSentence, 60)
                + ": that is " + x + ", another class");
    }

    /** The text mentions every telling word of a name: "KeyGenerator implementation for TLS master secrets" fits TlsMasterSecretGenerator. */
    private static boolean mentionsAll(List<String> nameWords, String text) {
        List<String> words = Words.words(text);
        String squashed = Words.squash(words);
        int telling = 0;
        for (String w : nameWords) {
            if (Words.isStop(w) || NAME_PREFIXES.contains(w) || w.length() < 2) continue;
            telling++;
            if (!Words.mentions(w, words, squashed)) return false;
        }
        return telling > 0;
    }

    private void trivial(Decl d, Doc doc) {
        if (d.kind == Decl.Kind.FIELD || d.kind == Decl.Kind.ENUM_CONSTANT || d.kind == Decl.Kind.PACKAGE) return;
        if (d.kind == Decl.Kind.METHOD && (d.isAccessor() || d.override == Boolean.TRUE)) return;
        String text = doc.text.replace("{@inheritDoc}", " ").strip();
        List<String> words = Words.words(text);
        if (words.isEmpty() || words.size() > 10) return;
        if (d.kind == Decl.Kind.CONSTRUCTOR && words.size() > 3) return;
        Set<String> name = Words.stems(Words.split(d.kind == Decl.Kind.CONSTRUCTOR ? d.owner.name : d.name));
        for (String w : words) {
            if (Words.isStop(w) || name.contains(Words.stem(w)) || name.contains(w)) continue;
            return;
        }
        out.add(Rule.TRIVIAL, d, doc.line, Words.quote(text, 60) + " only repeats the name " + d.name);
    }

    /** Abbreviations that end with a period: English, Latin and Danish. */
    private static final Set<String> ABBREVIATIONS = Set.of(
            "e.g", "i.e", "etc", "vs", "cf", "approx", "ca", "resp", "incl", "excl", "esp", "min", "max", "no", "nr",
            "fig", "ref", "mr", "mrs", "ms", "dr", "st", "jr", "sr", "inc", "ltd", "co", "dept", "est", "misc", "ver",
            "vol", "viz", "al", "et al", "f.eks", "fx", "bl.a", "dvs", "evt", "inkl", "pga", "mht", "osv", "iht", "jf",
            "kr", "stk", "vedr", "m.m", "o.l", "ift", "mv", "m.v", "el", "ang", "tlf", "hhv", "ifm", "iflg", "nb",
            "z.b", "d.h", "bzw", "usw", "ggf", "u.a");

    static boolean endsWithAbbreviation(String sentence) {
        if (!sentence.endsWith(".")) return false;
        String s = sentence.substring(0, sentence.length() - 1);
        int i = s.length();
        while (i > 0 && !Character.isWhitespace(s.charAt(i - 1)) && s.charAt(i - 1) != '(') i--;
        String last = s.substring(i).toLowerCase(Locale.ROOT);
        return ABBREVIATIONS.contains(last);
    }

    private void summary(Decl d, Doc doc, boolean api) {
        String first = doc.firstSentence;
        if (doc.restStartsLowercase && endsWithAbbreviation(first)) {
            String tail = first.length() > 24 ? "…" + first.substring(first.length() - 24) : first;
            out.add(Rule.SUMMARY_CUT, d, doc.line, "The summary stops at " + Words.quote(tail, 30)
                    + ": the rest of the sentence is cut off in the overview");
        } else if (api && first.length() > 250 && !first.endsWith(".") && !first.endsWith(":")) {
            out.add(Rule.SUMMARY_LONG, d, doc.line, "No period ends the first sentence, so the summary is "
                    + first.length() + " characters long");
        }
    }
}
