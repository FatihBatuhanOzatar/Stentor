package com.stentor.probe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/** Dsp'nin sentetik sinyallerle doğrulanması (telefon gerekmez; bilgisayarda çalışır). */
public class DspTest {

    private static final int FS = 48000;
    private static final int N = FS * Config.FRAME_MS / 1000;  // 2400 örnek
    private final Dsp dsp = new Dsp(FS, N);

    /** Her biri `amp` genlikli sinüslerin toplamı + `noiseRms` beyaz gürültü, 16 bit'e kırpılmış. */
    private static short[] signal(double amp, double noiseRms, long seed, double... freqs) {
        Random rnd = new Random(seed);
        short[] s = new short[N];
        for (int i = 0; i < N; i++) {
            double v = noiseRms * rnd.nextGaussian();
            for (double f : freqs) v += amp * Math.sin(2 * Math.PI * f * i / FS);
            s[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768)));
        }
        return s;
    }

    @Test
    public void sineLevelIsMeasuredInDbfs() {
        Features f = dsp.analyze(signal(0.1, 0, 1, Config.F1));
        assertEquals(-20.0, f.l1, 0.3);  // genlik 0.1 = -20 dBFS
    }

    @Test
    public void dualToneInNoiseIsDetected() {
        Features f = dsp.analyze(signal(0.02, 0.01, 2, Config.F1, Config.F2));
        assertTrue("snr1=" + f.snr1, f.snr1 > 20);
        assertTrue("snr2=" + f.snr2, f.snr2 > 20);
        assertTrue(f.detected());
    }

    @Test
    public void whiteNoiseAloneIsNotDetected() {
        for (long seed = 0; seed < 20; seed++) {
            Features f = dsp.analyze(signal(0, 0.05, seed));
            assertFalse("seed=" + seed + " minSnr=" + f.minSnr(), f.detected());
        }
    }

    @Test
    public void singleToneIsNotASignature() {
        Features f = dsp.analyze(signal(0.05, 0.001, 3, Config.F1));
        assertTrue(f.snr1 > 20);
        assertFalse(f.detected());  // F2 yok → imza yok
    }

    @Test
    public void gainChangeMovesLevelButNotSnr() {
        short[] loud = signal(0.04, 0.004, 4, Config.F1, Config.F2);
        short[] quiet = new short[N];
        for (int i = 0; i < N; i++) quiet[i] = (short) Math.round(loud[i] * 0.25);  // -12.04 dB
        Features a = dsp.analyze(loud);
        Features b = dsp.analyze(quiet);
        assertEquals(-12.04, b.l1 - a.l1, 0.2);  // seviye kazançla birlikte değişir...
        assertEquals(a.snr1, b.snr1, 0.5);       // ...SNR bir oran olduğu için değişmez
    }

    @Test
    public void mainsHumHarmonicsAreNotDetected() {
        for (double f0 : new double[]{50, 100}) {  // şebeke (50 Hz) ve trafo/balast (100 Hz) uğultusu
            int count = (int) (5000 / f0);
            double[] harmonics = new double[count];
            for (int h = 1; h <= count; h++) harmonics[h - 1] = h * f0;
            Features f = dsp.analyze(signal(0.005, 0.0005, 5, harmonics));
            assertFalse("f0=" + f0 + " minSnr=" + f.minSnr(), f.detected());
        }
    }

    @Test
    public void glidingVoiceLikeSignalIsRarelyDetected() {
        // Konuşmaya benzer: temel frekansı 1 s'de 100 → 250 Hz kayan, 40 harmonikli sinyal (20 çerçeve)
        int frames = 20;
        double[] phase = new double[40];
        Random rnd = new Random(6);
        int hits = 0;
        for (int k = 0; k < frames; k++) {
            short[] s = new short[N];
            for (int i = 0; i < N; i++) {
                double progress = (k * N + i) / (double) (frames * N);
                double f0 = 100 + 150 * progress;
                double v = 0.0005 * rnd.nextGaussian();
                for (int h = 1; h <= phase.length; h++) {
                    phase[h - 1] += 2 * Math.PI * h * f0 / FS;
                    v += 0.01 / h * Math.sin(phase[h - 1]);  // üst harmonikler zayıflar, konuşmadaki gibi
                }
                s[i] = (short) Math.round(v * 32768);
            }
            if (dsp.analyze(s).detected()) hits++;
        }
        assertTrue("imza sanılan çerçeve sayısı: " + hits, hits <= 2);
    }

    @Test
    public void clipFractionCountsSaturatedSamples() {
        assertEquals(0.0, Dsp.clipFraction(signal(0.5, 0, 7, 1000)), 0.0);
        assertTrue(Dsp.clipFraction(signal(1.5, 0, 7, 1000)) > 0.3);
    }
}
