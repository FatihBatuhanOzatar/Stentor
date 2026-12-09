package com.stentor.zone;

/** Uygulama sabitleri. Değerlerin kaynağı: phase0/measurements/2026-12-09_run2.txt */
final class Config {
    private Config() {}

    // --- Sinyal (PC'deki sim/central_alarm.py ile aynı olmalı) ---
    /** Merkezi alarmın iki tonu (Hz). 50'nin katı değiller: şebeke uğultusu harmonikleri üstlerine düşmez. */
    static final int F1 = 2430, F2 = 3570;
    /** Telefonun yerel yedek alarm tonu (Hz). */
    static final int FB = 1000;
    /** Bir analiz çerçevesinin süresi (ms). Telemetri de bu hızda gider: 20 Hz. */
    static final int FRAME_MS = 50;
    /** "İmza var" eşiği (dB). Faz 0: ortam/konuşma p90 ≤ 3,1 dB, ton açıkken p10 ≥ 41 dB. Hub'daki değerle aynı. */
    static final double DETECT_SNR_DB = 15.0;
    /** Çerçevedeki kırpılmış örnek oranı bunu aşarsa ölçüm güvenilmez: valid=false. */
    static final double CLIP_INVALID = 0.01;

    // --- Yedek alarm çalarken aralıklı dinleme (çerçeve sayısı; 1 çerçeve = 50 ms) ---
    static final int PLAY_FRAMES = 20;    // 1,0 s çal
    static final int GUARD_FRAMES = 12;   // 0,6 s sus ve dinleme (Faz 0: kendi sesi en geç 500 ms'de söner)
    static final int LISTEN_FRAMES = 12;  // 0,6 s merkezi sinyali dinle (valid=true)

    // --- Bağlantı ---
    static final int PORT = 8883;
    /** Sunucu sertifikasında aranan ad. IP adresi değişse de (hotspot) bu ad doğrulanır. */
    static final String SERVER_NAME = "stentor-hub";
    static final int KEEPALIVE_S = 3;     // broker telefonun koptuğunu en geç ~4,5 s'de anlar (LWT)
    /** Alarm aktifken hub'la bağlantı koparsa bu süre sonra yedek alarm kendiliğinden açılır. */
    static final long LINK_LOSS_HOLD_MS = 5000;

    // --- MQTT konuları (hub/messages.py ile aynı) ---
    static final String T_TELEMETRY = "stentor/zone1/telemetry";
    static final String T_ACK = "stentor/zone1/ack";
    static final String T_STATUS = "stentor/zone1/status";
    static final String T_CMD = "stentor/zone1/cmd";
    static final String T_ALARM_STATE = "stentor/alarm/state";
    static final String T_HUB_STATUS = "stentor/hub/status";
}
