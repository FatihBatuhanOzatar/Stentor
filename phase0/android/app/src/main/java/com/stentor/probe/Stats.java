package com.stentor.probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Bir ölçüm bölümünün (ör. "UNP:Açık") çerçevelerini biriktirir; medyan ve yüzdelikleri hesaplar. */
final class Stats {
    private final List<Double> level = new ArrayList<>();
    private final List<Double> snr = new ArrayList<>();
    private int detected;
    private double clipMax;

    void add(Features f) {
        level.add(f.minLevel());
        snr.add(f.minSnr());
        if (f.detected()) detected++;
        clipMax = Math.max(clipMax, f.clip);
    }

    int count() {
        return level.size();
    }

    /** minL'nin p yüzdeliği (p = 0..1; 0.5 = medyan). */
    double level(double p) {
        return percentile(level, p);
    }

    double snr(double p) {
        return percentile(snr, p);
    }

    /** Tek satırlık özet: n, minL medyan [p10..p90], minSNR medyan [p10..p90], imza %, en yüksek kırpılma %. */
    String row(String key) {
        return String.format(Locale.US, "%-14s %5d %6.1f [%6.1f .. %6.1f] %6.1f [%6.1f .. %6.1f] %5.1f %5.1f",
                key, count(), level(0.5), level(0.1), level(0.9), snr(0.5), snr(0.1), snr(0.9),
                100.0 * detected / Math.max(1, count()), 100 * clipMax);
    }

    static double median(List<Double> values) {
        return percentile(values, 0.5);
    }

    static double percentile(List<Double> values, double p) {
        if (values.isEmpty()) return Double.NaN;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get((int) Math.round(p * (sorted.size() - 1)));
    }
}
