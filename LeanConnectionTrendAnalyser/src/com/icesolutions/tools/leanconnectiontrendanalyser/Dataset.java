package com.icesolutions.tools.leanconnectiontrendanalyser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All snapshots in time order, which of them are partial, and the series built from them. */
final class Dataset {
    /** A snapshot with fewer sites than this share of the snapshots around it is partial. */
    static final double PARTIAL_SHARE = 0.8;
    /** How far around a snapshot to look for its neighbours, in minutes. */
    static final long NEIGHBOURS = 14 * 1440L;

    final List<Snapshot> snapshots;
    final List<Snapshot> full;
    /** Site totals and tables. */
    final List<Series> series;
    final Map<String, Series> sites = new LinkedHashMap<>();
    final Series total = new Series("", "");
    final long firstFullT, lastFullT;
    final int duplicates;

    private Dataset(List<Snapshot> snapshots, int duplicates) {
        this.snapshots = snapshots;
        this.duplicates = duplicates;
        markPartial(snapshots);
        List<Snapshot> f = snapshots.stream().filter(s -> s.partial == null).toList();
        this.full = f.isEmpty() ? snapshots : f; // nothing but partial ones: use what there is
        this.firstFullT = full.get(0).t();
        this.lastFullT = full.get(full.size() - 1).t();

        Map<String, Series> map = new LinkedHashMap<>();
        for (Snapshot s : snapshots) {
            long t = s.t();
            long to = 0, tz = 0;
            double tl = 0;
            boolean anyLoad = false;
            for (var se : s.sites.entrySet()) {
                String site = se.getKey();
                long so = 0, sz = 0;
                double sl = 0;
                boolean siteLoad = false;
                for (var le : se.getValue().entrySet()) {
                    Snapshot.Entry e = le.getValue();
                    double l = e.loadMs();
                    map.computeIfAbsent(site + '\u0001' + le.getKey(), k -> new Series(site, le.getKey()))
                            .add(t, e.objects(), e.size(), l);
                    so += e.objects();
                    sz += e.size();
                    if (!Double.isNaN(l)) {
                        sl += l;
                        siteLoad = true;
                    }
                }
                sites.computeIfAbsent(site, k -> new Series(site, "")).add(t, so, sz, siteLoad ? sl : Double.NaN);
                to += so;
                tz += sz;
                if (siteLoad) {
                    tl += sl;
                    anyLoad = true;
                }
            }
            if (s.partial == null || full == snapshots) total.add(t, to, tz, anyLoad ? tl : Double.NaN);
        }
        List<Series> all = new ArrayList<>(sites.values());
        all.addAll(map.values());
        this.series = all;
    }

    static Dataset build(List<Snapshot> in) {
        if (in.isEmpty()) throw new IllegalArgumentException("no snapshots");
        List<Snapshot> sorted = new ArrayList<>(in);
        sorted.sort(Comparator.comparingLong(Snapshot::t).thenComparing(s -> -s.sites.size()));
        List<Snapshot> snaps = new ArrayList<>();
        int dup = 0;
        for (Snapshot s : sorted) {
            if (!snaps.isEmpty() && snaps.get(snaps.size() - 1).t() == s.t()) {
                dup++; // the same moment in two files (a copy): keep the one with the most sites
                continue;
            }
            snaps.add(s);
        }
        return new Dataset(snaps, dup);
    }

    static void markPartial(List<Snapshot> s) {
        int n = s.size();
        for (int i = 0; i < n; i++) {
            Snapshot x = s.get(i);
            int cnt = x.sites.size();
            long t = x.t();
            int before = -1, after = -1, prevFull = -1, next = -1;
            for (int j = i - 1; j >= 0 && t - s.get(j).t() <= NEIGHBOURS; j--) {
                int c = s.get(j).sites.size();
                before = Math.max(before, c);
                if (prevFull < 0 && s.get(j).partial == null) prevFull = c;
            }
            for (int j = i + 1; j < n && s.get(j).t() - t <= NEIGHBOURS; j++) {
                after = Math.max(after, s.get(j).sites.size());
                if (next < 0) next = s.get(j).sites.size();
            }
            // Both sides must have more sites: a site count that drops for good is not a partial snapshot. At the
            // ends only one side is known, so compare with the nearest snapshot there: then the latest snapshot
            // after sites were removed for good is not taken for a partial one.
            int ref = before >= 0 && after >= 0 ? Math.min(before, after) : before >= 0 ? prevFull : next;
            if (!x.complete && x.declaredSites > cnt) x.partial = cnt + " of " + x.declaredSites + " sites: the file ends inside it";
            else if (ref > 0 && cnt < PARTIAL_SHARE * ref) x.partial = cnt + " of about " + ref + " sites";
            else if (!x.complete) x.partial = "not closed in the file";
        }
    }

    Series site(String id) {
        return sites.get(id);
    }
}
