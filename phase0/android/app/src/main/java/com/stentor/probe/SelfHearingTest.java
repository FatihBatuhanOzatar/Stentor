package com.stentor.probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Kendini duyma testi: telefon kendi yedek alarm tonunu çalar, durdurur ve mikrofonun
 * ne kadar sürede "temiz" ölçüme döndüğünü çerçeve sayarak ölçer.
 *
 * Bir tur (50 ms'lik çerçevelerle): 2 s taban (sessiz) → 2 s çal → 3 s dinle. Toplam 5 tur.
 * Android'e bağımlı değildir: yalnızca hangi çerçevede çalmanın başlayıp duracağını söyler,
 * hoparlörü MainActivity yönetir. Bu sayede bilgisayarda JUnit ile test edilebilir.
 */
final class SelfHearingTest {

    enum Action { NONE, START_PLAY, STOP_PLAY, DONE }

    static final int SKIP = 10;    // tabanın ilk 0,5 s'si atlanır (önceki turun kuyruğu sönsün)
    static final int BASE = 40;    // 2 s taban: telefon sessiz
    static final int PLAY = 40;    // 2 s yedek ton çalar
    static final int AFTER = 60;   // durdurma komutundan sonra 3 s dinlenir
    static final int TRIALS = 5;
    static final double OWN_MARGIN_DB = 3.0;  // telefonun kendi tonu tabana bu kadar yaklaşınca "sustu" sayılır
    static final double REC_TOL_DB = 2.0;     // ana ton seviyesi tabana bu kadar dönünce "toparlandı" sayılır
    static final int HOLD = 3;                // koşul art arda bu kadar çerçeve sürmeli (tek çerçevelik şans elenir)

    /** Bir turun sonucu. ownMs/recMs: durdurma komutundan sonra geçen süre; -1 = 3 s içinde olmadı. */
    static final class Trial {
        int ownMs = -1, recMs = -1;
        double clipMax;    // çalarken en yüksek kırpılma oranı
        double baseSnr;    // çalmadan önce ana tonun SNR'ı (PC tonu açık mıydı?)
        double playSnr;    // çalarken ana tonun SNR'ı (frekans ayrımı tek başına yeter miydi?)
        double playShift;  // çalarken ana ton seviyesindeki kayma, dB (telefonun alarmı ana tonlara sızıyor mu?)
    }

    final List<Trial> trials = new ArrayList<>();

    private Trial cur = new Trial();
    private int t;  // tur içindeki çerçeve sırası
    private final List<Double> baseLevel = new ArrayList<>(), baseOwn = new ArrayList<>(), baseSnr = new ArrayList<>();
    private final List<Double> playLevel = new ArrayList<>(), playSnr = new ArrayList<>();
    private double refLevel, refOwn;
    private int ownRun, recRun;

    int trialNumber() {
        return trials.size() + 1;
    }

    String phase() {
        return t < BASE ? "taban" : t < BASE + PLAY ? "cal" : "sonra";
    }

    /** Her çerçevede bir kez çağrılır; hoparlöre ne yapılacağını döndürür. */
    Action onFrame(Features f) {
        int i = t++;

        if (i < BASE) {  // 1) Taban: telefon sessiz, referans seviyeleri toplanır
            if (i >= SKIP) {
                baseLevel.add(f.minLevel());
                baseOwn.add(f.lb);
                baseSnr.add(f.minSnr());
            }
            if (i < BASE - 1) return Action.NONE;
            refLevel = Stats.median(baseLevel);
            refOwn = Stats.median(baseOwn);
            cur.baseSnr = Stats.median(baseSnr);
            return Action.START_PLAY;
        }

        if (i < BASE + PLAY) {  // 2) Çalma: kırpılma ve ana tonun ne kadar bozulduğu izlenir
            cur.clipMax = Math.max(cur.clipMax, f.clip);
            playLevel.add(f.minLevel());
            playSnr.add(f.minSnr());
            if (i < BASE + PLAY - 1) return Action.NONE;
            cur.playSnr = Stats.median(playSnr);
            cur.playShift = Stats.median(playLevel) - refLevel;
            return Action.STOP_PLAY;
        }

        // 3) Durdurma komutundan sonra: telefonun kendi tonu ne zaman sustu, ana ton ne zaman tabana döndü?
        int after = i - (BASE + PLAY);
        ownRun = f.lb <= refOwn + OWN_MARGIN_DB ? ownRun + 1 : 0;
        if (cur.ownMs < 0 && ownRun == HOLD) cur.ownMs = (after - HOLD + 1) * Config.FRAME_MS;
        recRun = Math.abs(f.minLevel() - refLevel) <= REC_TOL_DB ? recRun + 1 : 0;
        if (cur.recMs < 0 && recRun == HOLD) cur.recMs = (after - HOLD + 1) * Config.FRAME_MS;
        if (after < AFTER - 1) return Action.NONE;

        trials.add(cur);
        startNextTrial();
        return trials.size() == TRIALS ? Action.DONE : Action.NONE;
    }

    private void startNextTrial() {
        cur = new Trial();
        t = 0;
        ownRun = 0;
        recRun = 0;
        baseLevel.clear();
        baseOwn.clear();
        baseSnr.clear();
        playLevel.clear();
        playSnr.clear();
    }

    String report(String source, String alarmVolume) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Kendini duyma testi (%s, yedek %d Hz, alarm sesi %s, %d tur)\n",
                source, Config.FB, alarmVolume, TRIALS));
        sb.append(" tur  t_own  t_rec  clip%  tabanSNR  calarkenSNR  calarkenDL\n");
        int worst = 0;
        boolean missing = false, noTone = false;
        for (int i = 0; i < trials.size(); i++) {
            Trial r = trials.get(i);
            sb.append(String.format(Locale.US, "%4d %6s %6s %6.1f %9.1f %12.1f %+11.1f\n",
                    i + 1, ms(r.ownMs), ms(r.recMs), 100 * r.clipMax, r.baseSnr, r.playSnr, r.playShift));
            if (r.ownMs < 0 || r.recMs < 0) missing = true;
            else worst = Math.max(worst, Math.max(r.ownMs, r.recMs));
            if (r.baseSnr < Config.DETECT_SNR_DB) noTone = true;
        }
        if (noTone) sb.append("UYARI: tabanda PC tonu algılanmadı → t_rec anlamsız. PC tonu açık mıydı?\n");
        else if (missing) sb.append("UYARI: bazı turlarda 3 s içinde toparlanma yok (>3000).\n");
        else sb.append(String.format(Locale.US, "En kötü toparlanma %d ms → önerilen koruma süresi ≥ %d ms\n",
                    worst, worst + 100));
        return sb.toString();
    }

    private static String ms(int value) {
        return value < 0 ? ">3000" : String.valueOf(value);
    }
}
