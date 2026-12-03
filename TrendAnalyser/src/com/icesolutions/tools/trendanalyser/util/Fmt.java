package com.icesolutions.tools.trendanalyser.util;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import com.icesolutions.tools.trendanalyser.Settings;

/** Formatting of times, durations, sizes and percentages for finding texts and the console. */
public final class Fmt {
    public static final long MB = 1024L * 1024L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private Fmt() { }

    /** "2026-09-01 08:00" in the configured time zone. */
    public static String time(long ts) { return TIME.format(Instant.ofEpochMilli(ts).atZone(Settings.get().zone())); }

    /** "2d 3h", "5h 12m", "42m", "30s", "400 ms". */
    public static String dur(long ms) {
        if (ms < 0) return "?";
        if (ms > 0 && ms < 1000) return ms + " ms";
        if (ms < 60_000) return (ms / 1000) + "s";
        long m = Math.round(ms / 60_000.0), d = m / 1440, h = (m % 1440) / 60, mm = m % 60;
        return d > 0 ? d + "d " + h + "h" : h > 0 ? h + "h " + mm + "m" : mm + "m";
    }

    /** CPU or pause time: "12.5 s" below a minute, otherwise a duration. */
    public static String ms(long ms) { return ms >= 60_000 ? dur(ms) : ms >= 1000 ? String.format(Locale.ROOT, "%.1f s", ms / 1000.0) : ms + " ms"; }

    public static String bytes(double b) {
        if (Double.isNaN(b) || b < 0) return "?";
        if (b >= 1024.0 * MB) return String.format(Locale.ROOT, "%.2f GB", b / (1024.0 * MB));
        if (b >= MB) return String.format(Locale.ROOT, b >= 100 * MB ? "%.0f MB" : "%.1f MB", b / MB);
        return String.format(Locale.ROOT, "%.0f KB", b / 1024);
    }

    /** A share (0..1) as "42 %". */
    public static String share(double share) { return String.format(Locale.ROOT, "%.0f %%", share * 100); }

    /** A percentage (0..100): "42 %", "4.2 %", "0.42 %", "0.0042 %"; never "0.0 %" for something that is not nothing. */
    public static String pct1(double pct) {
        double a = Math.abs(pct);
        if (a == 0 || Double.isNaN(a)) return a == 0 ? "0 %" : "?";
        int decimals = a >= 10 ? 0 : a >= 1 ? 1 : a >= 0.1 ? 2 : Math.min(6, 1 - (int) Math.floor(Math.log10(a)));
        return String.format(Locale.ROOT, "%." + decimals + "f %%", pct);
    }

    /** "1 sample", "3 samples". */
    public static String count(long n, String word) { return n + " " + word + (n == 1 ? "" : "s"); }

    public static String f(String format, Object... args) { return String.format(Locale.ROOT, format, args); }
}
