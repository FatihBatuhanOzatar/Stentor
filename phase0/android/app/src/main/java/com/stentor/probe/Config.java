package com.stentor.probe;

/** Faz 0 sabitleri. F1/F2, PC'deki tone.py'nin varsayılanlarıyla aynı olmalı. */
final class Config {
    private Config() {}

    /** Ana test sinyalinin iki tonu (Hz). 50'nin katı değiller: şebeke uğultusu harmonikleri üstlerine düşmez. */
    static final int F1 = 2430, F2 = 3570;

    /** Telefonun yerel yedek alarm tonu (Hz). Faz 0'da yalnızca kendini duyma testinde çalar. */
    static final int FB = 1000;

    /** Bir analiz çerçevesinin süresi (ms). */
    static final int FRAME_MS = 50;

    /** "İmza var" eşiği: iki ton da yerel gürültü tabanından en az bu kadar yüksek olmalı (dB). Faz 0 sonrası kilitlenecek. */
    static final double DETECT_SNR_DB = 10.0;

    /** Etiket değişince ilk 1 s (20 çerçeve) sayılmaz: örtü konurken/kalkarken ölçüm kirlenmesin. */
    static final int SETTLE_FRAMES = 20;
}
