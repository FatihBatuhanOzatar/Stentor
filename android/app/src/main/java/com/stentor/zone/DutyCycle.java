package com.stentor.zone;

/**
 * Yedek alarm çalarken "çal → sus → dinle" döngüsü (zaman bölmeli dinleme).
 *
 * Telefon kendi alarmını çalarken mikrofonu kendi sesiyle dolar; o çerçeveler merkezi sinyal hakkında
 * hiçbir şey söylemez. Bu yüzden döngünün yalnızca DİNLE kısmındaki çerçeveler geçerlidir (valid=true).
 * Böylece "kendi sesini duyup sinyal geri geldi sanma" (salınım) olmaz.
 *
 *   |<-- PLAY 1,0 s -->|<- GUARD 0,6 s ->|<- LISTEN 0,6 s ->|  tekrar...
 *        çalıyor            sessiz, geçersiz     geçerli
 *
 * Yedek alarm kapandıktan sonra da GUARD kadar çerçeve geçersiz sayılır (ses odada sönsün).
 * Çerçeve sayarak çalışır (1 çerçeve = 50 ms): saatten bağımsız ve test edilebilir.
 */
final class DutyCycle {

    enum Action { NONE, START_SOUND, STOP_SOUND }

    static final int CYCLE = Config.PLAY_FRAMES + Config.GUARD_FRAMES + Config.LISTEN_FRAMES;

    private boolean on;       // yedek alarm modu açık mı
    private int pos;          // döngü içindeki çerçeve konumu
    private int guardLeft;    // kapandıktan sonra kalan koruma çerçevesi

    /**
     * Her çerçevede bir kez çağrılır. `wanted`: yedek alarm açık olmalı mı?
     * Dönüş: hoparlöre ne yapılacağı.
     */
    Action step(boolean wanted) {
        if (!wanted) {
            if (on) {
                on = false;
                guardLeft = Config.GUARD_FRAMES;
                return Action.STOP_SOUND;
            }
            if (guardLeft > 0) guardLeft--;
            return Action.NONE;
        }
        if (!on) {
            on = true;
            pos = 0;
        } else {
            pos = (pos + 1) % CYCLE;
        }
        if (pos == 0) return Action.START_SOUND;
        if (pos == Config.PLAY_FRAMES) return Action.STOP_SOUND;
        return Action.NONE;
    }

    /** Şu anki çerçeve merkezi sinyal için geçerli kanıt olabilir mi? (telefonun kendi sesi yok mu) */
    boolean listening() {
        return on ? pos >= Config.PLAY_FRAMES + Config.GUARD_FRAMES : guardLeft == 0;
    }

    boolean isOn() {
        return on;
    }
}
