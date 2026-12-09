package com.stentor.probe;

/**
 * Tek bir 50 ms'lik çerçeveden çıkan skaler ölçümler.
 * Diske ve (ileride) ağa yalnızca bunlar gider; ham ses asla.
 */
final class Features {
    final double l1, snr1;   // F1 tonunun seviyesi (dBFS) ve yerel tabana göre üstünlüğü (dB)
    final double l2, snr2;   // F2 tonu için aynısı
    final double lb;         // yedek alarm frekansındaki (FB) seviye, dBFS — kendini duyma testi için
    final double rms;        // tüm çerçevenin ham RMS seviyesi, dBFS — YALNIZCA bilgi, kararda kullanılmaz
    final double clip;       // kırpılmış (tam ölçeğe dayanmış) örnek oranı, 0..1

    Features(double l1, double snr1, double l2, double snr2, double lb, double rms, double clip) {
        this.l1 = l1;
        this.snr1 = snr1;
        this.l2 = l2;
        this.snr2 = snr2;
        this.lb = lb;
        this.rms = rms;
        this.clip = clip;
    }

    /** İki tondan zayıf olanın seviyesi: imza ancak en zayıf halkası kadar güçlüdür. */
    double minLevel() {
        return Math.min(l1, l2);
    }

    double minSnr() {
        return Math.min(snr1, snr2);
    }

    /** İmza var mı? İki ton da aynı anda yerel tabanın belirgin şekilde üstünde olmalı. */
    boolean detected() {
        return minSnr() >= Config.DETECT_SNR_DB;
    }
}
