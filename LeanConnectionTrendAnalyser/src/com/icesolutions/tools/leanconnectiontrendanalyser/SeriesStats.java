package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.List;

/** What the analysis worked out for one series. */
final class SeriesStats {
    int n;
    long firstT, lastT;
    /** Latest values; load is the median of the last few measurements (a single one is noisy). */
    long objects, size;
    double loadMs = Double.NaN;
    /** Seen in the latest full snapshot (or later). */
    boolean present;

    /** First point of the window, for "change in the last N days". */
    long winT, winObjects, winSize;

    Trend trend;
    Accel accel;
    /** Average object size at the start of the window (aoT) and now. */
    long aoT;
    double aoFrom = Double.NaN, aoTo = Double.NaN;
    LoadTrend loadTrend;
    double msPerMiB = Double.NaN;
    List<Step> steps = List.of();

    /** Fitted growth since the later of the window start and the last sudden change. Rates are per month. */
    record Trend(long fromT, int points, double sizePerMonth, double objPerMonth, double pctPerMonth, double proj12) {}

    /** Size growth per month in the last 30 days and in the months before. */
    record Accel(double recent, double before) {}

    /** Load time change per month in ms, as a share of the typical load time, and that typical time. */
    record LoadTrend(double perMonth, double pctPerMonth, double typical, double sizePctPerMonth) {}

    /** A jump from one snapshot to the next. */
    record Step(long fromT, long toT, long objFrom, long objTo, long sizeFrom, long sizeTo) {}
}
