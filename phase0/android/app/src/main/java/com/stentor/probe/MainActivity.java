package com.stentor.probe;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Stentor Faz 0 — akustik fizibilite ölçüm uygulaması (tek Activity).
 *
 * Mikrofonu 50 ms'lik çerçevelerle okur, her çerçeveden birkaç sayı çıkarır (Dsp) ve bunları
 * etiketli bölümlere ("Açık", "Engelli"...) göre özetler. Ham ses yalnızca RAM'deki tek bir
 * çerçeve tamponunda durur ve her okumada üzerine yazılır; diske ya da ağa asla gitmez.
 *
 * İş parçacığı kuralı: ölçüm durumu (istatistik, test, CSV) kayıt sürerken YALNIZCA ses
 * iş parçacığında değişir. Arayüz iş parçacığı sadece volatile "istek" alanlarını ayarlar.
 */
public class MainActivity extends Activity {

    /** Ekrandaki seçenekler: Android ses kaynağı + özetlerde kullanılan kısa ad. */
    private static final int[] SOURCES = {
            MediaRecorder.AudioSource.UNPROCESSED,        // işlemsiz ham mikrofon (API 24+): birincil aday
            MediaRecorder.AudioSource.VOICE_RECOGNITION,  // Android CDD: AGC/NS kapalı olmalı → yedek aday
            MediaRecorder.AudioSource.MIC};               // varsayılan işleme; yalnızca KARŞILAŞTIRMA için
    private static final String[] SOURCE_NAMES = {"UNP", "VR", "MIC"};
    private static final int[] SOURCE_BUTTONS = {R.id.srcUnprocessed, R.id.srcVoiceRec, R.id.srcMic};

    private static final String LABEL_OPEN = "Açık", LABEL_BLOCKED = "Engelli", LABEL_STEP = "Adım";

    private TextView infoView, liveView, summaryView;
    private Button startStopButton;
    private AudioManager audioManager;
    private String deviceInfo;

    // Arayüz → ses iş parçacığı istekleri (volatile: iki iş parçacığı da güncel değeri görür)
    private volatile boolean running;
    private volatile String requestedLabel;  // null = etiketsiz (istatistik toplanmaz)
    private volatile boolean resetRequested, selfTestRequested;

    // Ölçüm durumu: kayıt sürerken yalnızca ses iş parçacığı değiştirir
    private final Map<String, Stats> stats = new LinkedHashMap<>();
    private final Map<String, String> effectsBySource = new LinkedHashMap<>();
    private final List<String> selfTestReports = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);  // ölçüm/demo sırasında ekran kapanmasın

        infoView = findViewById(R.id.info);
        liveView = findViewById(R.id.live);
        summaryView = findViewById(R.id.summary);
        startStopButton = findViewById(R.id.startStop);
        audioManager = getSystemService(AudioManager.class);

        boolean unprocessed = "true".equals(
                audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        deviceInfo = Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ") · UNPROCESSED " + (unprocessed ? "destekli" : "DESTEKLENMİYOR");
        infoView.setText(deviceInfo);
        ((RadioGroup) findViewById(R.id.source)).check(unprocessed ? R.id.srcUnprocessed : R.id.srcVoiceRec);

        startStopButton.setOnClickListener(v -> toggleCapture());
        findViewById(R.id.selfTest).setOnClickListener(v -> requestSelfTest());
        findViewById(R.id.share).setOnClickListener(v -> share());
        findViewById(R.id.reset).setOnClickListener(v -> reset());
        bindLabel(R.id.labelAmbient, "Ortam");
        bindLabel(R.id.labelSpeech, "Konuşma");
        bindLabel(R.id.labelOpen, LABEL_OPEN);
        bindLabel(R.id.labelBlocked, LABEL_BLOCKED);
        bindLabel(R.id.labelStep, LABEL_STEP);
        bindLabel(R.id.labelNone, null);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        liveView.setText(granted ? "İzin verildi. Başlat'a bas." : "Mikrofon izni olmadan ölçüm yapılamaz.");
    }

    @Override
    protected void onDestroy() {
        running = false;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ Arayüz olayları

    private void bindLabel(int buttonId, String label) {
        findViewById(buttonId).setOnClickListener(v -> requestedLabel = label);
    }

    private void toggleCapture() {
        if (running) {  // Durdur: ses iş parçacığı döngüden çıkınca onCaptureEnded() çalışır
            running = false;
            startStopButton.setEnabled(false);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        int source = selectedSource();
        running = true;
        startStopButton.setText("Durdur");
        setSourceButtonsEnabled(false);
        new Thread(() -> captureLoop(source), "stentor-audio").start();
    }

    private void onCaptureEnded(String error) {
        running = false;
        startStopButton.setText("Başlat");
        startStopButton.setEnabled(true);
        setSourceButtonsEnabled(true);
        String summary = buildSummary();
        summaryView.setText(summary);
        saveSummary(summary);
        if (error != null) liveView.setText(error);
    }

    private void requestSelfTest() {
        if (!running) {
            liveView.setText("Önce Başlat'a bas (PC tonu çalıyor ve hoparlör açık olmalı).");
            return;
        }
        requestedLabel = null;  // test sırasında etiket istatistiği toplanmaz
        selfTestRequested = true;
    }

    private void reset() {
        if (running) {
            resetRequested = true;
        } else {
            stats.clear();
            selfTestReports.clear();
            effectsBySource.clear();
            summaryView.setText("");
        }
    }

    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, summaryView.getText().toString());
        startActivity(Intent.createChooser(send, "Faz 0 sonuçları"));
    }

    private int selectedSource() {
        int checked = ((RadioGroup) findViewById(R.id.source)).getCheckedRadioButtonId();
        for (int i = 0; i < SOURCE_BUTTONS.length; i++) {
            if (SOURCE_BUTTONS[i] == checked) return i;
        }
        return 0;
    }

    private void setSourceButtonsEnabled(boolean enabled) {
        for (int id : SOURCE_BUTTONS) findViewById(id).setEnabled(enabled);
    }

    // ------------------------------------------------------------------ Ses iş parçacığı

    @SuppressLint("MissingPermission")  // izin toggleCapture() içinde kontrol ediliyor
    private void captureLoop(int sourceIndex) {
        String src = SOURCE_NAMES[sourceIndex];
        int sampleRate = 48000;
        int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {  // 48 kHz desteklenmiyorsa her cihazda garanti olan 44,1 kHz
            sampleRate = 44100;
            minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        }
        int frameSize = sampleRate * Config.FRAME_MS / 1000;

        AudioRecord rec;
        try {
            rec = new AudioRecord(SOURCES[sourceIndex], sampleRate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, frameSize * 2 * 4));
        } catch (RuntimeException e) {
            endWithError("Mikrofon açılamadı: " + e.getMessage());
            return;
        }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            rec.release();
            endWithError("Mikrofon açılamadı (" + src + " kaynağı bu cihazda kullanılamıyor olabilir).");
            return;
        }

        String error = null;
        List<AudioEffect> effects = new ArrayList<>();
        BufferedWriter csv = null;
        AudioTrack beep = null;
        try {
            boolean disableEffects = SOURCES[sourceIndex] != MediaRecorder.AudioSource.MIC;
            effectsBySource.put(src, inspectEffects(rec.getAudioSessionId(), disableEffects, effects));
            csv = openCsv(src);
            Dsp dsp = new Dsp(sampleRate, frameSize);
            short[] frame = new short[frameSize];  // tek çerçevelik RAM tamponu; her okumada üzerine yazılır
            SelfHearingTest test = null;
            String label = null;
            int settle = 0;
            long frameNo = 0;
            rec.startRecording();

            while (running) {
                if (!readFrame(rec, frame)) {
                    error = "Mikrofon okuma hatası.";
                    break;
                }
                Features f = dsp.analyze(frame);

                // 1) Arayüzden gelen istekler
                if (resetRequested) {
                    stats.clear();
                    selfTestReports.clear();
                    resetRequested = false;
                }
                String wanted = requestedLabel;
                if (!Objects.equals(label, wanted)) {
                    label = wanted;
                    settle = Config.SETTLE_FRAMES;
                }
                if (selfTestRequested) {
                    selfTestRequested = false;
                    if (test == null) test = new SelfHearingTest();
                }

                // 2) Etiketli bölüm istatistiği (yerleşme süresinde ve test sırasında sayılmaz)
                if (label != null && test == null) {
                    if (settle > 0) settle--;
                    else stats.computeIfAbsent(src + ":" + label, k -> new Stats()).add(f);
                }

                // 3) Kendini duyma testi: ne zaman çalıp duracağına test karar verir
                String phase = "";
                if (test != null) {
                    phase = test.phase();
                    SelfHearingTest.Action action = test.onFrame(f);
                    if (action == SelfHearingTest.Action.START_PLAY) {
                        beep = makeBeep(sampleRate);
                        beep.play();
                    } else if (action == SelfHearingTest.Action.STOP_PLAY) {
                        beep.stop();
                        beep.release();
                        beep = null;
                    } else if (action == SelfHearingTest.Action.DONE) {
                        selfTestReports.add(test.report(src, alarmVolume()));
                        test = null;
                    }
                }

                // 4) CSV: yalnızca sayılar (zaman = çerçeve sayısı × 50 ms, örnek sayısına bağlı)
                csv.write(String.format(Locale.US, "%d,%s,%s,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.4f\n",
                        frameNo * Config.FRAME_MS, label == null ? "" : label, phase,
                        f.l1, f.snr1, f.l2, f.snr2, f.lb, f.rms, f.clip));

                // 5) Ekran: canlı değerler 5 Hz, özet 1 Hz
                frameNo++;
                if (frameNo % 4 == 0) {
                    String live = liveText(src, sampleRate, f, label, settle, test);
                    runOnUiThread(() -> liveView.setText(live));
                }
                if (frameNo % 20 == 0) {
                    String summary = buildSummary();
                    runOnUiThread(() -> summaryView.setText(summary));
                }
            }
        } catch (IOException e) {
            error = "CSV yazılamadı: " + e.getMessage();
        } finally {
            rec.stop();
            rec.release();
            if (beep != null) beep.release();
            for (AudioEffect e : effects) e.release();
            if (csv != null) {
                try {
                    csv.close();
                } catch (IOException ignored) {
                    // kapanış hatası ölçümü etkilemez
                }
            }
            String finalError = error;
            runOnUiThread(() -> onCaptureEnded(finalError));
        }
    }

    private void endWithError(String message) {
        runOnUiThread(() -> onCaptureEnded(message));
    }

    /** Bir çerçeveyi tamamen doldurana kadar okur. Hata olursa false döner. */
    private static boolean readFrame(AudioRecord rec, short[] frame) {
        int offset = 0;
        while (offset < frame.length) {
            int n = rec.read(frame, offset, frame.length - offset);
            if (n <= 0) return false;
            offset += n;
        }
        return true;
    }

    /** Kayıt oturumuna bağlı AGC/NS/AEC efektlerini raporlar; disable=true ise kapatır. */
    private static String inspectEffects(int session, boolean disable, List<AudioEffect> keep) {
        return "AGC=" + effectState(AutomaticGainControl.isAvailable() ? AutomaticGainControl.create(session) : null, disable, keep)
                + " NS=" + effectState(NoiseSuppressor.isAvailable() ? NoiseSuppressor.create(session) : null, disable, keep)
                + " AEC=" + effectState(AcousticEchoCanceler.isAvailable() ? AcousticEchoCanceler.create(session) : null, disable, keep);
    }

    private static String effectState(AudioEffect effect, boolean disable, List<AudioEffect> keep) {
        if (effect == null) return "yok";
        keep.add(effect);  // kayıt bitene kadar referansı tut, sonra serbest bırak
        boolean wasOn = effect.getEnabled();
        if (disable && wasOn) effect.setEnabled(false);
        return wasOn ? (disable ? "açıktı→kapatıldı" : "AÇIK") : "kapalı";
    }

    /** Yedek alarm tonu: FB Hz, tam olarak PLAY penceresi kadar (2 s), 5 ms yumuşak giriş/çıkış, ALARM ses akışı. */
    private static AudioTrack makeBeep(int sampleRate) {
        int n = sampleRate * SelfHearingTest.PLAY * Config.FRAME_MS / 1000;
        int ramp = sampleRate / 200;  // 5 ms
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

    private String alarmVolume() {
        return audioManager.getStreamVolume(AudioManager.STREAM_ALARM) + "/"
                + audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
    }

    private BufferedWriter openCsv(String src) throws IOException {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File file = new File(getExternalFilesDir(null), "faz0_" + stamp + "_" + src + ".csv");
        BufferedWriter writer = new BufferedWriter(new FileWriter(file));
        writer.write("t_ms,label,test,l1_dbfs,snr1_db,l2_dbfs,snr2_db,lb_dbfs,rms_dbfs,clip\n");
        String info = deviceInfo + "\nCSV: " + file.getAbsolutePath();
        runOnUiThread(() -> infoView.setText(info));
        return writer;
    }

    private void saveSummary(String text) {
        try (FileWriter writer = new FileWriter(new File(getExternalFilesDir(null), "faz0_ozet.txt"))) {
            writer.write(text);
        } catch (IOException ignored) {
            // özet ekranda ve Paylaş ile de alınabilir
        }
    }

    // ------------------------------------------------------------------ Metinler

    private static String liveText(String src, int sampleRate, Features f, String label, int settle, SelfHearingTest test) {
        String status;
        if (test != null) {
            status = "KENDİNİ DUYMA TESTİ: tur " + test.trialNumber() + "/" + SelfHearingTest.TRIALS + " (" + test.phase() + ")";
        } else if (label == null) {
            status = "Etiket: —  (istatistik toplanmıyor)";
        } else {
            status = "Etiket: " + label + (settle > 0 ? "  (yerleşiyor…)" : "  (kaydediliyor)");
        }
        return String.format(Locale.US,
                "%s · %d Hz · %d ms\n%s\n\n"
                        + "F1 %d Hz  L %6.1f dBFS  SNR %5.1f dB\n"
                        + "F2 %d Hz  L %6.1f dBFS  SNR %5.1f dB\n"
                        + "min L %6.1f   min SNR %5.1f   %s\n\n"
                        + "Yedek %d Hz  L %6.1f dBFS\n"
                        + "RMS (bilgi) %6.1f dBFS   kırpılma %.1f %%",
                src, sampleRate, Config.FRAME_MS, status,
                Config.F1, f.l1, f.snr1,
                Config.F2, f.l2, f.snr2,
                f.minLevel(), f.minSnr(), f.detected() ? "İMZA VAR" : "imza yok",
                Config.FB, f.lb,
                f.rms, 100 * f.clip);
    }

    /** Kayıt sürerken ses iş parçacığında, kayıt bitince arayüz iş parçacığında çağrılır (asla aynı anda değil). */
    private String buildSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("STENTOR FAZ 0 — ").append(deviceInfo).append('\n');
        sb.append(String.format(Locale.US, "Tonlar %d+%d Hz · yedek %d Hz · çerçeve %d ms · imza eşiği SNR %.0f dB\n",
                Config.F1, Config.F2, Config.FB, Config.FRAME_MS, Config.DETECT_SNR_DB));
        for (Map.Entry<String, String> e : effectsBySource.entrySet()) {
            sb.append("Efektler ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        }
        if (!stats.isEmpty()) {
            sb.append("\nkaynak:etiket      n   minL med [p10 .. p90]  minSNR med [p10 .. p90]  imza% clip%\n");
            for (Map.Entry<String, Stats> e : stats.entrySet()) {
                sb.append(e.getValue().row(e.getKey())).append('\n');
            }
        }
        for (String src : SOURCE_NAMES) {
            Stats open = stats.get(src + ":" + LABEL_OPEN);
            Stats blocked = stats.get(src + ":" + LABEL_BLOCKED);
            Stats step = stats.get(src + ":" + LABEL_STEP);
            if (open != null && blocked != null) {
                sb.append(String.format(Locale.US, "Ayrım %s (Açık − Engelli): minL %.1f dB · minSNR %.1f dB\n",
                        src, open.level(0.5) - blocked.level(0.5), open.snr(0.5) - blocked.snr(0.5)));
            }
            if (step != null) {  // yarı zaman tam, yarı zaman alçak: üst yarının ve alt yarının medyanı farkı
                sb.append(String.format(Locale.US, "Adım %s: ölçülen fark (p75 − p25 minL) = %.1f dB\n",
                        src, step.level(0.75) - step.level(0.25)));
            }
        }
        for (String report : selfTestReports) sb.append('\n').append(report);
        return sb.toString();
    }
}
