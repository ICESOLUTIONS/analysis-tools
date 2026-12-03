package com.icesolutions.tools.codehealth;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Writes a single self-contained interactive HTML report (no external resources, works offline). */
final class HtmlReport {

    private static final String PLACEHOLDER = "/*__CODEHEALTH_DATA__*/null";

    private HtmlReport() { }

    static String render(List<FileReport> reports, List<PackageGraph> graphs, String root) throws IOException {
        String template;
        try (InputStream in = HtmlReport.class.getResourceAsStream("report.html")) {
            if (in == null) {
                throw new IOException("report template missing from the jar (" + HtmlReport.class.getPackageName().replace('.', '/') + "/report.html)");
            }
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        // Safe to embed inside <script>: no "</script>" or "<!--" can appear in the data.
        String json = ReportPrinter.toJson(reports, graphs, root)
            .replace("</", "<\\/").replace("<!--", "<\\!--")
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        int at = template.indexOf(PLACEHOLDER);
        return template.substring(0, at) + json + template.substring(at + PLACEHOLDER.length());
    }
}
