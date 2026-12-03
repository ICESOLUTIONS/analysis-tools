package com.icesolutions.tools.trendanalyser.report;

import java.util.Arrays;
import java.util.Collection;
import java.util.Map;

/** Minimal JSON writer for maps, lists, arrays, strings, numbers and booleans. NaN is written as null. */
public final class Json {
    private Json() { }

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder(1 << 16);
        value(sb, o);
        return sb.toString();
    }

    private static void value(StringBuilder sb, Object o) {
        if (o == null) sb.append("null");
        else if (o instanceof String s) string(sb, s);
        else if (o instanceof Boolean b) sb.append(b);
        else if (o instanceof Double d) number(sb, d);
        else if (o instanceof Float f) number(sb, f);
        else if (o instanceof Number n) sb.append(n);
        else if (o instanceof double[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); number(sb, a[i]); }
            sb.append(']');
        } else if (o instanceof long[] a) {
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); sb.append(a[i]); }
            sb.append(']');
        } else if (o instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                string(sb, String.valueOf(e.getKey()));
                sb.append(':');
                value(sb, e.getValue());
            }
            sb.append('}');
        } else if (o instanceof Collection<?> c) {
            sb.append('[');
            boolean first = true;
            for (Object x : c) { if (!first) sb.append(','); first = false; value(sb, x); }
            sb.append(']');
        } else if (o instanceof Object[] a) value(sb, Arrays.asList(a));
        else throw new IllegalArgumentException("No JSON for " + o.getClass().getName());
    }

    /** Integers as integers; others rounded to what a chart or table needs. */
    private static void number(StringBuilder sb, double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
        else if (d == Math.rint(d) && Math.abs(d) < 1e15) sb.append((long) d);
        else {
            double a = Math.abs(d);
            sb.append(a >= 100 ? Math.round(d * 10) / 10.0 : a >= 1 ? Math.round(d * 1000) / 1000.0 : Math.round(d * 100000) / 100000.0);
        }
    }

    /** Also escapes &lt; &gt; &amp; so the JSON can sit inside a &lt;script&gt; element. */
    private static void string(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '<' -> sb.append("\\u003c");
                case '>' -> sb.append("\\u003e");
                case '&' -> sb.append("\\u0026");
                default -> { if (c < 0x20 || c == 0x2028 || c == 0x2029) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        sb.append('"');
    }
}
