package com.icesolutions.tools.javadocaudit;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

/** Checks of the comments of a file as text: where they are, and what kind of text they hold. */
final class CommentChecks {
    private final Findings out;

    CommentChecks(Findings out) {
        this.out = out;
    }

    void check(SourceFile f) {
        straysAndPlacement(f);
        commentedOutCode(f);
        text(f);
    }

    /** Javadoc comments javadoc doesn't attach to anything. */
    private void straysAndPlacement(SourceFile f) {
        for (int i = 0; i < f.comments.size(); i++) {
            Comment c = f.comments.get(i);
            if (c.kind != Comment.Kind.JAVADOC || c.attachedTo != null) continue;
            Comment next = i + 1 < f.comments.size() ? f.comments.get(i + 1) : null;
            if (c.afterAnnotationsOf != null) {
                Decl d = c.afterAnnotationsOf;
                String first = d.annotations.isEmpty() ? "the modifiers" : "@" + d.annotations.get(0);
                Finding x = out.add(new Finding(Rule.JAVADOC_IGNORED, f, c.line, d, c, "This javadoc comes after the "
                        + (d.annotations.isEmpty() ? "modifiers" : "annotations") + " of " + d.name
                        + (d.isMethodLike() ? "()" : "") + ", so javadoc ignores it: move it above " + first));
                if (x != null) x.snippet = c.text + "\n" + d.signature;
            } else if (c.beforeJavadoc && next != null && next.attachedTo != null) {
                out.add(Rule.JAVADOC_IGNORED, f, c, "Two javadoc comments in a row: javadoc only uses the second one");
            } else if (c.inBody) {
                if (!c.cleaned().isBlank()) out.add(Rule.STRAY_JAVADOC, f, c, "/** inside a method body or initializer: use /* or //");
            } else if (c.inHeader) {
                if (!f.packageInfo) out.add(Rule.STRAY_JAVADOC, f, c, "File header written as /**: javadoc ignores it, use /*");
            } else if (!c.cleaned().isBlank()) {
                out.add(Rule.STRAY_JAVADOC, f, c, "/** comment that documents nothing (javadoc ignores it): use /* or //");
            }
        }
    }

    /** Runs of // lines and /* blocks that are mostly code. */
    private void commentedOutCode(SourceFile f) {
        List<Comment> run = new ArrayList<>();
        for (Comment c : f.comments) {
            if (c.kind == Comment.Kind.LINE && c.ownLine) {
                if (!run.isEmpty() && c.line != run.get(run.size() - 1).line + 1) {
                    codeRun(f, run);
                    run = new ArrayList<>();
                }
                run.add(c);
                continue;
            }
            if (!run.isEmpty()) {
                codeRun(f, run);
                run = new ArrayList<>();
            }
            if (c.kind == Comment.Kind.BLOCK && c.ownLine) codeRun(f, List.of(c));
        }
        if (!run.isEmpty()) codeRun(f, run);
    }

    private void codeRun(SourceFile f, List<Comment> run) {
        List<String> lines = new ArrayList<>();
        for (Comment c : run) lines.addAll(c.lines());
        List<String> code = CodeInComments.code(lines);
        if (code.isEmpty()) return;
        Comment first = run.get(0);
        String msg = code.size() == 1 ? "Commented-out code: " + Words.quote(code.get(0), 70)
                : code.size() + " lines of commented-out code, starting " + Words.quote(code.get(0), 60);
        Finding x = out.add(new Finding(Rule.COMMENTED_OUT_CODE, f, first.line, null, first, msg));
        if (x != null && run.size() > 1) x.snippet = DocChecks.joinText(run);
    }

    /** Placeholders in plain comments, version-control keywords, change logs and garbled characters. */
    private void text(SourceFile f) {
        Comment vcs = null;
        String vcsText = null;
        int vcsCount = 0;
        for (Comment c : f.comments) {
            if (c.attachedTo == null) {
                String[] ph = Patterns.placeholder(c.cleaned());
                if (ph != null) out.add(Rule.PLACEHOLDER, f, c, ph[0] + ": " + Words.quote(ph[1], 70));
            }
            Matcher m = Patterns.VCS.matcher(c.text);
            while (m.find()) {
                if (vcs == null) {
                    vcs = c;
                    vcsText = m.group();
                }
                vcsCount++;
            }
            if (c.kind != Comment.Kind.LINE) {
                int dated = 0;
                for (String l : c.lines()) {
                    if (Patterns.DATED_LINE.matcher(l).find()) dated++;
                }
                if (dated >= 3) {
                    out.add(Rule.CHANGE_LOG, f, c, "Change history with " + dated + " dated entries in a comment");
                }
            }
            String garbled = Patterns.mojibake(c.text);
            if (garbled != null) out.add(Rule.MOJIBAKE, f, c, "Garbled text " + Words.quote(garbled, 40));
        }
        if (vcs != null) {
            String what = vcsText.length() > 60 ? vcsText.substring(0, 57) + "…$" : vcsText;
            out.add(Rule.VCS_KEYWORD, f, vcs, what + (vcsCount > 1 ? " and " + (vcsCount - 1) + " more keyword"
                    + (vcsCount > 2 ? "s" : "") + " in this file" : "")
                    + (vcsText.startsWith("$Log") ? ": $Log$ keeps a change history in the file" : ""));
        }
    }
}
