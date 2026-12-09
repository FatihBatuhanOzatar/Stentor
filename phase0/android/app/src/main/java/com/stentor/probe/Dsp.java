package com.stentor.probe;

import java.util.Arrays;

/**
 * Saf Java sinyal işleme. Android'e bağımlı değildir; bilgisayarda JUnit ile test edilir.
 *
 * levelDb(f): f frekansındaki tonun seviyesi (dBFS; 0 dBFS = tam ölçekli sinüs).
 *   Goertzel algoritması kullanır: tek bir frekans için DFT. Tüm spektruma (FFT) gerek yok.
 * floorDb(f): f'nin komşu frekanslarındaki seviyelerin medyanı = yerel gürültü tabanı.
 * SNR = seviye − taban: ton, hemen çevresindeki gürültüden kaç dB yukarıda?
 */
public final class Dsp {

    /** Yerel gürültü tabanı için bakılan komşu frekans kaymaları (Hz). */
    static final int[] NEIGHBOR_OFFSETS = {-450, -350, -250, -150, 150, 250, 350, 450};

    private static final double MIN_DB = -140.0;  // log(0) yerine kullanılan alt sınır

    private final int sampleRate;
    private final double[] window;  // Hann penceresi: çerçeve kenarlarını yumuşatır, frekans sızıntısını azaltır
    private final double sineRef;   // genliği 1 olan sinüsün Goertzel genliği → dBFS referansı
    private final double[] x;       // pencerelenmiş çerçeve; her çerçevede üzerine yazılır

    public Dsp(int sampleRate, int frameSize) {
        this.sampleRate = sampleRate;
        window = new double[frameSize];
        double sum = 0;
        for (int i = 0; i < frameSize; i++) {
            window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (frameSize - 1));
            sum += window[i];
        }
        sineRef = sum / 2;
        x = new double[frameSize];
    }

    /** Bir çerçeveyi analiz eder. Ham ses bu metottan dışarı çıkmaz; yalnızca sayılar döner. */
    public Features analyze(short[] frame) {
        for (int i = 0; i < x.length; i++) {
            x[i] = frame[i] / 32768.0 * window[i];
        }
        double l1 = levelDb(Config.F1);
        double l2 = levelDb(Config.F2);
        return new Features(
                l1, l1 - floorDb(Config.F1),
                l2, l2 - floorDb(Config.F2),
                levelDb(Config.FB), rmsDb(frame), clipFraction(frame));
    }

    /** Son yüklenen çerçevede `freq` frekansındaki tonun seviyesi (dBFS). */
    double levelDb(double freq) {
        double coeff = 2 * Math.cos(2 * Math.PI * freq / sampleRate);
        double s1 = 0, s2 = 0;
        for (double v : x) {
            double s0 = v + coeff * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        double power = s1 * s1 + s2 * s2 - coeff * s1 * s2;  // = |X(f)|²
        return toDb(Math.sqrt(Math.max(power, 0)) / sineRef);
    }

    /** `freq` çevresindeki yerel gürültü tabanı: 8 komşu frekans seviyesinin medyanı (dBFS). */
    double floorDb(double freq) {
        double[] levels = new double[NEIGHBOR_OFFSETS.length];
        for (int i = 0; i < levels.length; i++) {
            levels[i] = levelDb(freq + NEIGHBOR_OFFSETS[i]);
        }
        Arrays.sort(levels);
        int mid = levels.length / 2;
        return (levels[mid - 1] + levels[mid]) / 2;  // çift sayıda değer: ortadaki ikisinin ortalaması
    }

    /** Tüm çerçevenin ham RMS seviyesi (dBFS). Yalnızca bilgi amaçlı; karar için kullanılmaz. */
    static double rmsDb(short[] frame) {
        double sum = 0;
        for (short s : frame) {
            double v = s / 32768.0;
            sum += v * v;
        }
        return toDb(Math.sqrt(sum / frame.length));
    }

    /** Kırpılmış (tam ölçeğe dayanmış) örneklerin oranı, 0..1. */
    static double clipFraction(short[] frame) {
        int clipped = 0;
        for (short s : frame) {
            if (s >= 32700 || s <= -32700) clipped++;
        }
        return (double) clipped / frame.length;
    }

    static double toDb(double amplitude) {
        return amplitude > 0 ? Math.max(20 * Math.log10(amplitude), MIN_DB) : MIN_DB;
    }
}
