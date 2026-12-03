package com.icesolutions.tools.trendanalyser.report;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Writes the self-contained report: page.html with page.css and the scripts inlined, the all-runs data, and one
 * JSON block per run (parsed by the page only when that run is opened). The page files are resources in
 * this package, next to this class.
 */
public final class HtmlReport {
    /** Scripts in load order; they share one scope, the last one starts the page. */
    private static final List<String> SCRIPTS = List.of("core.js", "charts.js", "tables.js", "calltree.js", "findings.js", "overview.js", "run.js", "summary.js", "main.js");

    private HtmlReport() { }

    public static void write(Path out, String indexJson, List<String> runJsons) throws IOException {
        String page = resource("page.html");
        StringBuilder js = new StringBuilder("(function(){\n'use strict';\n");
        for (String s : SCRIPTS) js.append("// ---- ").append(s).append('\n').append(resource(s)).append('\n');
        js.append("})();\n");
        String[] parts = page.split("<!--DATA-->", 2);
        String head = parts[0].replace("/*CSS*/", resource("page.css"));
        try (Writer w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write(head);
            w.write("<script type=\"application/json\" id=\"trend-data\">");
            w.write(indexJson);
            w.write("</script>\n");
            for (int i = 0; i < runJsons.size(); i++) {
                w.write("<script type=\"application/json\" id=\"rd-" + i + "\">");
                w.write(runJsons.get(i));
                w.write("</script>\n");
            }
            w.write(parts[1].replace("/*JS*/", js));
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = HtmlReport.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing resource " + name + " next to HtmlReport (build with build.sh, build.bat or mvn package)");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
