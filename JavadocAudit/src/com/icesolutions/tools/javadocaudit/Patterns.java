package com.icesolutions.tools.javadocaudit;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text patterns: IDE templates, TODOs, version-control keywords, garbled characters, dates. */
final class Patterns {
    private Patterns() {}

    /** A placeholder pattern, tried only when the lower-case text contains its hint (regexes are slow). */
    private record Placeholder(String what, String hint, Pattern pattern) {}

    private static Placeholder p(String what, String hint, String regex) {
        return new Placeholder(what, hint, Pattern.compile(regex));
    }

    /** Text IDEs and code generators put into comments for someone to replace. */
    private static final List<Placeholder> PLACEHOLDERS = List.of(
            p("IDE stub comment", "generated", "(?i)TODO\\s+Auto-?generated\\s+(method|constructor|catch|block|stub)[\\w ]*"),
            p("IDE stub comment", "generated", "(?i)\\bAuto-?generated (method|constructor) stub\\b"),
            p("VisualAge template", "description here", "(?i)Insert the (method|type|class)'s description here"),
            p("VisualAge template", "creation date", "(?i)Creation date: \\("),
            p("NetBeans template", "to change this", "(?i)To change this (template|license header)"),
            p("NetBeans template", "templates", "(?i)choose Tools \\| Templates"),
            p("Eclipse template", "preferences", "(?i)Window\\s*(-|&gt;|>)\\s*Preferences\\s*(-|&gt;|>)\\s*Java"),
            p("Eclipse template", "code templates", "(?i)Code Style\\s*(-|&gt;|>)\\s*Code Templates"),
            p("Eclipse template", "comment for <code>", "Comment for <code>\\w+</code>"),
            p("JBuilder template", "description:", "(?is)Title:\\s*(</p>)?\\s*(<p>)?\\s*Description:"),
            p("generated placeholder", "description of the", "(?m)(^|@\\w+\\s+(\\w+\\s+)?)Description of the (Method|Parameter|Return(ed)? Value"
                    + "|Field|Class|Exception|Constructor)\\b"),
            p("Jalopy placeholder", "document me", "\\bDOCUMENT ME\\b"),
            p("IntelliJ template", "intellij", "(?i)Created (by|with) IntelliJ IDEA"),
            p("unexpanded template variable", "${", "\\$\\{(user|date|time|year|tags|todo|name|type_name|enclosing_type|enclosing_method"
                    + "|file_name|package_name|project_name|see_to_overridden|see_to_target|return_type|filecomment|typecomment"
                    + "|NAME|USER|DATE|PACKAGE_NAME)\\}"),
            p("placeholder text", "", "(?i)\\b(Javadoc goes here|Enter (a )?description here|Add (a )?description here"
                    + "|Insert (a )?description here|(Method|Class|Field|Type) description here|Not yet documented"
                    + "|Lorem ipsum|Write (a )?description here|Your description here|Put your description here"
                    + "|Comment goes here|Description goes here)\\b"),
            p("placeholder @author", "@author", "(?im)@author\\s+(Administrator|Owner|user|admin|unknown|default|xxx+|me|your name"
                    + "|author|nobody|root|Admin|Bruger|Ejer|\\$\\{user\\})\\s*$"));

    /** A description that is nothing but a placeholder. */
    private static final Pattern PLACEHOLDER_ONLY = Pattern.compile(
            "(?i)^\\s*(TBD|TBA|TODO|FIXME|N/?A|\\.{2,}|…|\\?+|-+|_+|x{2,}|description|comment|javadoc|todo:?"
                    + "|(method|class|field|constructor|type) description|tbd\\.?)\\.?\\s*$");

    private static final Pattern TODO = Pattern.compile("\\b(TODO|FIXME)\\b");

    /** $Id$, $Revision: 1.2 $ and friends; $Log$ is a change log the version control system filled in. */
    static final Pattern VCS = Pattern.compile(
            "\\$(Id|Revision|Rev|Date|Author|Header|Source|RCSfile|Log|Name|Locker|State|LastChangedDate"
                    + "|LastChangedRevision|LastChangedBy|HeadURL|URL)\\b(:[^$\\n]{0,200})?\\$");

    /** UTF-8 read as windows-1252 or Latin-1, the replacement character, and æøå lost to '?'. */
    private static final Pattern MOJIBAKE = Pattern.compile(
            "Ã[\\u0080-\\u00BF\\u2018-\\u201E\\u2020-\\u2022\\u2026\\u2030\\u2039\\u203A\\u20AC\\u2122\\u0152\\u0153\\u0160\\u0161\\u0178\\u017D\\u017E\\u0192\\u02C6\\u02DC]"
                    + "|Â[\\u00A0-\\u00BF]|â€[\\u0080-\\u00BF\\u2018-\\u201E\\u2020-\\u2022\\u2026\\u2030\\u2039\\u203A\\u20AC\\u2122\\u0153\\u009D]"
                    + "|\\uFFFD");
    private static final Pattern LOST_LETTER = Pattern.compile("(?<![\\w./=&?-])\\p{L}+\\?\\p{Ll}{2,}(?![\\w=&/(])");

    /** A line starting with a date: 12.03.2001, 2001-03-12, 12/3/01, 12-mar-2001. */
    static final Pattern DATED_LINE = Pattern.compile(
            "^\\W{0,3}(\\d{1,2}[./-]\\d{1,2}[./-](\\d{2}|\\d{4})|\\d{4}[./-]\\d{1,2}[./-]\\d{1,2}"
                    + "|\\d{1,2}[ -](jan|feb|mar|apr|maj|may|jun|jul|aug|sep|okt|oct|nov|dec)\\w*[ -,]+\\d{2,4}"
                    + "|(Revision|Rev\\.?|Version)\\s+\\d+(\\.\\d+)+)\\b", Pattern.CASE_INSENSITIVE);

    /** What kind of placeholder the text contains, and the matched text; null when none. */
    private static final Pattern PLACEHOLDER_TEXT_HINT = Pattern.compile(
            "here|documented|lorem|goes", Pattern.CASE_INSENSITIVE);

    static String[] placeholder(String text) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        for (Placeholder ph : PLACEHOLDERS) {
            if (ph.hint.isEmpty() ? !PLACEHOLDER_TEXT_HINT.matcher(lower).find() : !lower.contains(ph.hint)) continue;
            Matcher m = ph.pattern.matcher(text);
            if (m.find()) return new String[] {ph.what, m.group().strip()};
        }
        return null;
    }

    static boolean isPlaceholderOnly(String description) {
        return !description.isBlank() && PLACEHOLDER_ONLY.matcher(description).matches();
    }

    static String todo(String text) {
        if (!text.contains("TODO") && !text.contains("FIXME")) return null;
        Matcher m = TODO.matcher(text);
        if (!m.find()) return null;
        int end = text.indexOf('\n', m.start());
        return text.substring(m.start(), end < 0 ? text.length() : end).strip();
    }

    /** The garbled text, or null. */
    static String mojibake(String text) {
        boolean nonAscii = false, question = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x80) nonAscii = true;
            else if (c == '?') question = true;
        }
        if (!nonAscii && !question) return null;
        Matcher m = MOJIBAKE.matcher(text);
        if (m.find()) return around(text, m.start(), m.end());
        Matcher l = LOST_LETTER.matcher(text);
        while (l.find()) {
            String w = l.group();
            // a question in prose ("why?now") or a ternary is unlikely to look like this; a lost æøå is
            if (w.length() >= 4 && w.length() <= 25) return around(text, l.start(), l.end());
        }
        return null;
    }

    private static String around(String text, int start, int end) {
        int s = start, e = end;
        while (s > 0 && !Character.isWhitespace(text.charAt(s - 1)) && start - s < 20) s--;
        while (e < text.length() && !Character.isWhitespace(text.charAt(e)) && e - end < 20) e++;
        return text.substring(s, e);
    }
}
