package com.icesolutions.tools.javadocaudit;

import java.util.List;

/**
 * Prints the findings one per line, "File.java:line RULE [member] message", for comparing two versions of
 * the rules with diff. Takes the same arguments as the tool; give it {@code --no-config}.
 */
public final class Dump {
    private Dump() {}

    public static void main(String[] args) throws Exception {
        Settings s = Settings.parse(args);
        List<SourceFile> files = new Extractor(s).extract(Main.find(s), n -> {});
        Auditor.Result r = new Auditor(s).run(files);
        for (Finding f : r.findings) {
            System.out.println(f.path.replaceAll(".*/", "") + ":" + f.line + " " + f.rule + " [" + f.member() + "] "
                    + f.message);
        }
    }
}
