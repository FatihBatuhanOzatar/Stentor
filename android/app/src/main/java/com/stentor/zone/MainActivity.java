package com.stentor.zone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stentor Bölge 1 — hedef bölgedeki telefon (tek Activity).
 *
 * Ses iş parçacığı her 50 ms'de bir:
 *   1) mikrofondan bir çerçeve okur ve Dsp ile birkaç sayıya çevirir (ham ses RAM'deki tek tamponda kalır),
 *   2) bu sayıları telemetri olarak hub'a gönderir,
 *   3) BackupLogic'e "yedek alarm çalsın mı?" diye sorar ve DutyCycle ile hoparlörü yönetir,
 *   4) yeni bir hub komutu uygulandıysa onay (ack) gönderir.
 * MQTT iş parçacığı yalnızca BackupLogic'i günceller. Arayüz yalnızca ekrana yazar.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "stentor", PREF_HOST = "host";

    private EditText hostView;
    private Button startStopButton;
    private TextView statusView, linkView, liveView;
    private AudioManager audioManager;
    private volatile boolean running;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);  // demo sırasında telefon uyumasın

        hostView = findViewById(R.id.host);
        startStopButton = findViewById(R.id.startStop);
        statusView = findViewById(R.id.status);
        linkView = findViewById(R.id.link);
        liveView = findViewById(R.id.live);
        audioManager = getSystemService(AudioManager.class);

        // Hotspot'ta PC'nin IP'si; USB ile "adb reverse" kullanılırsa 127.0.0.1.
        hostView.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_HOST, "127.0.0.1"));
        startStopButton.setOnClickListener(v -> toggle());

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    @Override
    protected void onDestroy() {
        running = false;
        super.onDestroy();
    }

    private void toggle() {
        if (running) {
            running = false;
            startStopButton.setEnabled(false);   // ses iş parçacığı kapanınca yeniden etkinleşir
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        String host = hostView.getText().toString().trim();
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_HOST, host).apply();
        running = true;
        startStopButton.setText("Durdur");
        hostView.setEnabled(false);
        new Thread(() -> loop(host), "stentor-audio").start();
    }

    private void onLoopEnded(String error) {
        startStopButton.setText("Başlat");
        startStopButton.setEnabled(true);
        hostView.setEnabled(true);
        showStatus(error == null ? "Durduruldu" : error, Color.LTGRAY);
    }

    // ------------------------------------------------------------------ Ses iş parçacığı

    @SuppressLint("MissingPermission")  // izin toggle() içinde kontrol ediliyor
    private void loop(String host) {
        int sampleRate = 48000;
        int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            sampleRate = 44100;   // her cihazda garanti olan örnekleme hızı
            minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        }
        int frameSize = sampleRate * Config.FRAME_MS / 1000;

        // Faz 0: UNPROCESSED kaynağında AGC yok (12 dB adım 11,8 dB ölçüldü). Desteklenmiyorsa VOICE_RECOGNITION.
        boolean unprocessed = "true".equals(
                audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        int source = unprocessed ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        AudioRecord rec;
        try {
            rec = new AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, frameSize * 2 * 4));
        } catch (RuntimeException e) {
            endLoop("Mikrofon açılamadı: " + e.getMessage());
            return;
        }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            rec.release();
            endLoop("Mikrofon açılamadı.");
            return;
        }

        BackupLogic logic = new BackupLogic(SystemClock.elapsedRealtime());
        MqttLink link;
        try {
            link = new MqttLink(host, BuildConfig.MQTT_USER, BuildConfig.MQTT_PASSWORD, BuildConfig.CA_PEM,
                    logic, SystemClock::elapsedRealtime);
        } catch (Exception e) {
            rec.release();
            endLoop("MQTT hazırlanamadı: " + e.getMessage());
            return;
        }

        List<AudioEffect> effects = new ArrayList<>();
        AudioTrack siren = makeSiren(sampleRate);
        String error = null;
        try {
            disableEffects(rec.getAudioSessionId(), effects);
            Dsp dsp = new Dsp(sampleRate, frameSize);
            DutyCycle duty = new DutyCycle();
            short[] frame = new short[frameSize];   // tek çerçevelik RAM tamponu; her okumada üzerine yazılır
            long seq = 0;
            link.ensureConnected();
            rec.startRecording();

            while (running) {
                if (!readFrame(rec, frame)) {
                    error = "Mikrofon okuma hatası.";
                    break;
                }
                Features f = dsp.analyze(frame);

                // 1) Telemetri. valid: bu çerçeve telefonun kendi sesinden ve kırpılmadan arınmış mı?
                boolean valid = duty.listening() && f.clip < Config.CLIP_INVALID;
                seq++;
                link.publishTelemetry(Messages.telemetry(seq, System.currentTimeMillis(), f, valid, duty.isOn()));

                // 2) Karar ve hoparlör
                BackupLogic.Reason reason = logic.decide(SystemClock.elapsedRealtime());
                DutyCycle.Action action = duty.step(reason != BackupLogic.Reason.OFF);
                if (action == DutyCycle.Action.START_SOUND) {
                    siren.stop();
                    siren.reloadStaticData();   // statik tamponu başa sar
                    siren.play();
                } else if (action == DutyCycle.Action.STOP_SOUND) {
                    siren.stop();
                }

                // 3) Komut onayı: hoparlör komuta göre ayarlandıktan SONRA (ack = oynatma başladı/durdu)
                long cmdId = logic.takeCommandToAck();
                if (cmdId >= 0) link.publishAck(Messages.ack(cmdId, duty.isOn(), System.currentTimeMillis()));

                // 4) 2 s'de bir bağlantı kontrolü, 5 Hz ekran
                if (seq % 40 == 0) link.ensureConnected();
                if (seq % 4 == 0) {
                    String live = liveText(f, valid, source == MediaRecorder.AudioSource.UNPROCESSED);
                    String linkText = linkText(logic, link, host);
                    runOnUiThread(() -> {
                        showBackup(reason);
                        linkView.setText(linkText);
                        liveView.setText(live);
                    });
                }
            }
        } finally {
            rec.stop();
            rec.release();
            siren.release();
            for (AudioEffect e : effects) e.release();
            link.close();
        }
        endLoop(error);
    }

    private void endLoop(String error) {
        running = false;
        runOnUiThread(() -> onLoopEnded(error));
    }

    /** Bir çerçeveyi tamamen doldurana kadar okur. Hata olursa false. */
    private static boolean readFrame(AudioRecord rec, short[] frame) {
        int offset = 0;
        while (offset < frame.length) {
            int n = rec.read(frame, offset, frame.length - offset);
            if (n <= 0) return false;
            offset += n;
        }
        return true;
    }

    /** Ölçümü bozabilecek otomatik işlemleri (kazanç, gürültü bastırma, yankı giderme) kapatır. */
    private static void disableEffects(int session, List<AudioEffect> keep) {
        AudioEffect[] all = {
                AutomaticGainControl.isAvailable() ? AutomaticGainControl.create(session) : null,
                NoiseSuppressor.isAvailable() ? NoiseSuppressor.create(session) : null,
                AcousticEchoCanceler.isAvailable() ? AcousticEchoCanceler.create(session) : null};
        for (AudioEffect e : all) {
            if (e == null) continue;
            keep.add(e);
            if (e.getEnabled()) e.setEnabled(false);
        }
    }

    /** Yedek alarm sesi: FB Hz, PLAY süresi kadar, 5 ms yumuşak giriş/çıkış, ALARM ses akışında. */
    private static AudioTrack makeSiren(int sampleRate) {
        int n = sampleRate * Config.PLAY_FRAMES * Config.FRAME_MS / 1000;
        int ramp = sampleRate / 200;
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) {
            double envelope = Math.min(1.0, Math.min(i, n - 1 - i) / (double) ramp);
            pcm[i] = (short) (0.9 * 32767 * envelope * Math.sin(2 * Math.PI * Config.FB * i / sampleRate));
        }
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2)
                .build();
        track.write(pcm, 0, n);
        return track;
    }

    // ------------------------------------------------------------------ Ekran

    private void showBackup(BackupLogic.Reason reason) {
        if (!running) return;
        switch (reason) {
            case HUB_COMMAND:
                showStatus("YEDEK ALARM ÇALIYOR\n(hub: sinyal yetersiz)", Color.rgb(211, 47, 47));
                break;
            case LINK_LOST:
                showStatus("YEDEK ALARM ÇALIYOR\n(bağlantı kayıp, alarm aktifti)", Color.rgb(211, 47, 47));
                break;
            default:
                showStatus("Yedek alarm kapalı", Color.rgb(56, 142, 60));
        }
    }

    private void showStatus(String text, int color) {
        statusView.setText(text);
        statusView.setBackgroundColor(color);
        statusView.setTextColor(color == Color.LTGRAY ? Color.BLACK : Color.WHITE);
    }

    private String linkText(BackupLogic logic, MqttLink link, String host) {
        int vol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM);
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        return "Broker " + host + ":" + Config.PORT + " (TLS): " + (logic.connected() ? "BAĞLI" : "bağlı değil")
                + (link.lastError.isEmpty() ? "" : "\n  " + link.lastError)
                + "\nHub: " + (logic.hubOnline() ? "çevrimiçi" : "ÇEVRİMDIŞI")
                + "\nMerkezi alarm: " + (logic.alarmActive() ? "AKTİF" : "kapalı")
                + (link.lastCommandReason.isEmpty() ? "" : "\nSon komut: " + link.lastCommandReason)
                + "\nAlarm ses seviyesi: " + vol + "/" + max + (vol < max ? "  (düşük! yükselt)" : "");
    }

    private static String liveText(Features f, boolean valid, boolean unprocessed) {
        return String.format(Locale.US,
                "Mikrofon: %s\nF1 %d Hz  L %6.1f dBFS  SNR %5.1f dB\nF2 %d Hz  L %6.1f dBFS  SNR %5.1f dB\n"
                        + "İmza: %s   çerçeve: %s",
                unprocessed ? "UNPROCESSED" : "VOICE_RECOGNITION",
                Config.F1, f.l1, f.snr1, Config.F2, f.l2, f.snr2,
                f.detected() ? "VAR" : "yok", valid ? "geçerli" : "geçersiz (kendi sesi/kırpılma)");
    }
}
