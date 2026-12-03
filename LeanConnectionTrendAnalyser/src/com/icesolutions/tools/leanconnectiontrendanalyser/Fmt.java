package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Number and date texts, the same way the page writes them. */
final class Fmt {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
    private static final String[] UNITS = {"B", "KB", "MB", "GB", "TB"};

    private Fmt() {}

    static String bytes(double b) {
        if (Double.isNaN(b)) return "–";
        String sign = b < 0 ? "−" : "";
        b = Math.abs(b);
        int i = 0;
        while (b >= 1024 && i < UNITS.length - 1) {
            b /= 1024;
            i++;
        }
        String v = i == 0 ? String.valueOf(Math.round(b)) : b >= 100 ? fixed(b, 0) : b >= 10 ? fixed(b, 1) : fixed(b, 2);
        return sign + v + " " + UNITS[i];
    }

    static String bytesSigned(double b) {
        return (b > 0 ? "+" : "") + bytes(b);
    }

    static String num(double n) {
        if (Double.isNaN(n)) return "–";
        DecimalFormat f = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        return (n < 0 ? "−" : "") + f.format(Math.abs(Math.round(n)));
    }

    /** A share as a signed percentage: 0.123 → "+12 %". */
    static String pct(double p) {
        if (Double.isNaN(p) || Double.isInfinite(p)) return "–";
        double v = Math.abs(p * 100);
        String s = v >= 10 ? fixed(v, 0) : fixed(v, 1);
        if (s.equals("0.0") || s.equals("0")) return "0 %";
        return (p > 0 ? "+" : "−") + s + " %";
    }

    static String ms(double ms) {
        if (Double.isNaN(ms)) return "–";
        String sign = ms < 0 ? "−" : "";
        ms = Math.abs(ms);
        if (ms < 10) return sign + fixed(ms, 1) + " ms";
        if (ms < 1000) return sign + fixed(ms, 0) + " ms";
        if (ms < 60_000) return sign + fixed(ms / 1000, ms < 10_000 ? 2 : 1) + " s";
        long s = Math.round(ms / 1000);
        return sign + (s / 60) + " min " + (s % 60) + " s";
    }

    static String msSigned(double ms) {
        return (ms > 0 ? "+" : "") + ms(ms);
    }

    static String date(long tMinutes) {
        return LocalDateTime.ofEpochSecond(tMinutes * 60, 0, ZoneOffset.UTC).format(DATE);
    }

    private static String fixed(double v, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", v);
    }
}
