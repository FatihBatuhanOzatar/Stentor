# Stentor

**Closed-Loop Digital–Acoustic Verification and Local Failover for Alarm Dead Zones**
CMPE4638 Introduction to IoT, dönem projesi. Eğitim amaçlı bir prototiptir; sertifikalı bir yangın veya can güvenliği sistemi değildir.

- **PC:** Merkezi alarmı simüle eder (test sesi) ve MQTT broker'ı, uygulamayı ve paneli çalıştırır.
- **Android telefon:** Hedef bölgede durur. Test sesinin yeterince güçlü ulaşıp ulaşmadığını ölçer; ulaşmıyorsa yerel yedek alarmı çalar.

## Durum

| Faz | İçerik | Durum |
|---|---|---|
| 0 | Akustik fizibilite (`phase0/`) | Tamam. Ölçümler: `phase0/measurements/` |
| 1 | Güvenli broker: TLS, şifre, ACL, güvenlik testleri | Tamam |
| 2 | Hub: durum makinesi, SQLite, alarm simülatörü, yazılım telefonu | Tamam (yalnızca yazılım testleri) |
| 3 | Android uygulaması (Java, `android/`) | Kod ve JVM testleri tamam; gerçek cihaz denemesi bekliyor |
| 4 | Panel, kalibrasyon, kabul testi raporu | Tamam (yazılım telefonuyla denendi; sesli ölçüm bekliyor) |

## Kurulum (Windows, bir kez)

1. **Gereksinimler:** Mosquitto (`winget install --id EclipseFoundation.Mosquitto --source winget`), Python 3.12, `python -m pip install -r requirements.txt`. OpenSSL, Git for Windows ile birlikte gelir.
2. **Sertifikalar:** `powershell -ExecutionPolicy Bypass -File scripts\make_certs.ps1`
   - Kendi CA'mızı ve broker sertifikasını `certs/` altına üretir.
   - `certs/ca.key` gizlidir ve bu bilgisayardan çıkmaz.
3. **Şifreler:** `powershell -ExecutionPolicy Bypass -File scripts\make_credentials.ps1`
   - `.env` dosyasını rastgele şifrelerle oluşturur.
   - Bu şifrelerden hash'lenmiş `broker/passwd` dosyasını üretir.
4. **Broker:** `powershell -ExecutionPolicy Bypass -File scripts\start_broker.ps1`
   - Yalnızca 8883 portunu açar (TLS). Şifresiz bağlantı ve anonim kullanıcı yoktur.
5. **Testler:** `python -m pytest -v`
   - Broker çalışmıyorsa testler onu kendisi başlatır.

## Çalıştırma (her biri ayrı bir terminalde, depo kökünden)

| Terminal | Komut | Görevi |
|---|---|---|
| 1 | `powershell -ExecutionPolicy Bypass -File scripts\start_broker.ps1` | MQTT broker (TLS) |
| 2 | `python -m hub` | Karar mantığı ve panel (http://127.0.0.1:8080); kayıtlar `results/stentor.db` |
| 3 | `python -m sim.central_alarm` | Merkezi alarm: `a` başlatır (test sesi çalar), `k` kapatır, `t` yalnızca test sesi (kalibrasyon) |
| 4 | `python -m sim.phone` | Gerçek telefon yokken yazılım telefonu: `o` açık, `e` engelli, `d` bağlantıyı kopar, `b` yeniden bağlan |

Aynı anda yalnızca bir hub ve bir telefon (gerçek ya da yazılım) çalışmalı: aynı MQTT kimliğini kullanırlar ve birbirlerini düşürürler.

## Panel, kalibrasyon ve kabul testi raporu

Panel yalnızca bu bilgisayardan açılır (http://127.0.0.1:8080). Panelde şunlar görünür:
- hub'ın durumu ve yedek alarmın açık/kapalı olduğu,
- telefonun son 15 s'de duyduğu seviye, eşik çizgisiyle birlikte,
- son durum geçişleri.

**Kalibrasyon** (sınıfta her kurulumda, yaklaşık 1 dakika):
1. Alarm simülatöründe `t` tuşuna bas. Yalnızca test sesi çalar; dijital alarm başlamaz, yedek alarm çalmaz.
2. Panelde sırayla üç ölçüm al:
   - **Ortam:** `t` ile ses kapalıyken.
   - **Açık:** ses açıkken.
   - **Engelli:** hoparlör ceketle örtülüyken.
3. **Eşiği kaydet**'e bas. Eşik T = (Açık + Engelli) / 2 olarak hesaplanır.
   - Fark 6 dB'den azsa ya da ölçümler tutarsızsa eşik kaydedilmez.
   - Kaydedilen eşik `results/calibration.json` dosyasına yazılır ve hub yeniden başlayınca kullanılır.

**Kabul testi kaydı:**
1. Panelde senaryoyu seç, bir not yaz ve **Başlat**'a bas.
2. Deney sırasında olay anlarını işaretle (ör. "Engel kondu", "Engel kalktı").
3. **Bitir**'e bas.

Rapor her koşu için şunları kayıttan otomatik hesaplar:
- durum geçişleri,
- yedek alarmın kaç kez açıldığı (S1 ve S2'de bu sayı yanlış alarm sayısıdır),
- her işaretten sonraki tetikleme ya da toparlanma süresi,
- telefonun komutu onaylama (ack) süresi,
- senaryonun beklenen davranışının kayıtta görülüp görülmediği.

Markdown sürümü için: `python -m hub.report` (çıktı: `results/report.md`).

## Kabul senaryoları: doğrulama durumu

| Senaryo | Yazılım testi (pytest / JUnit) | Gerçek cihaz |
|---|---|---|
| S1 Ortam gürültüsü | Geçti | Kütüphanede ~30 s, alarm kapalı: yanlış tetikleme yok. Yalnızca bir gözlem; raporlu koşu değil |
| S2–S7 Akustik senaryolar | Geçti (sentetik çerçeveler + yazılım telefonu) | **Doğrulanmadı** (sesli ortam gerekiyor) |
| S8 Bağlantı kopması | Geçti | LWT ve yeniden bağlanma USB üzerinden doğrulandı. Alarm aktifken kopma (5 s fail-safe) **doğrulanmadı** |
| S9 Geçersiz kimlik | Geçti (pytest ve JUnit, gerçek broker) | Telefondan ayrıca denenmedi |

## Android uygulaması (`android/`)

**Derleme ve kurulum:**
- `cd android; .\gradlew.bat assembleDebug` komutu APK'yı derler. Derleme, depo kökündeki `.env` ve `certs/ca.crt` dosyalarını okur; bu iki dosya yoksa derleme durur.
- Telefonun MQTT şifresi ve CA sertifikası derleme sırasında APK'nın içine gömülür. Kaynak kodda ve git'te yer almazlar.
- Bu yüzden APK'yı kimseyle paylaşma.
- Kurulum: `adb install -r android\app\build\outputs\apk\debug\app-debug.apk`
- JVM testleri: `.\gradlew.bat testDebugUnitTest`. TLS testleri, broker çalışıyorsa gerçek broker'a bağlanır.

**Bağlantı seçenekleri:**

| Yol | Uygulamaya yazılacak adres | Gerekenler |
|---|---|---|
| Telefon hotspot'u (asıl senaryo) | PC'nin IP'si (`ipconfig` → Wi-Fi IPv4) | Güvenlik duvarında 8883 açık |
| USB (B planı) | `127.0.0.1` | `adb reverse tcp:8883 tcp:8883` |

Telefon, sunucu sertifikasında IP'ye değil `stentor-hub` adına bakar. Bu yüzden hotspot PC'ye farklı bir IP verse de TLS doğrulaması bozulmaz.

**Telefon ne yapar?**
- Her 50 ms'de mikrofonu ölçer ve yalnızca skaler değerleri gönderir.
- Hub'ın komutuyla yedek alarmı çalar. Yedek alarm "1 s çal → 0,6 s sus → 0,6 s dinle" döngüsüyle çalar; dinleme dışındaki çerçeveler `valid=false` olarak işaretlenir.
- **Fail-safe:** Alarm aktifken hub'la bağlantı koparsa telefon 5 s bekler, sonra yedek alarmı kendisi açar.

## Hub nasıl karar verir?

Hub'ın kararları [hub/fsm.py](hub/fsm.py) dosyasındaki durum makinesinde verilir:

| Durum | Anlamı | Yedek alarm |
|---|---|---|
| IDLE | Merkezi alarm kapalı | Kapalı |
| VERIFYING | Alarm yeni başladı, ses kanıtı bekleniyor (en fazla 3 s) | Kapalı |
| COVERED | Ses bölgeye yeterince güçlü ulaşıyor | Kapalı |
| FAILOVER | Ses yetersiz: akustik kör nokta | **Açık** |
| NO_DATA | Alarm aktif ama telefondan veri gelmiyor (güvenli taraf) | **Açık** |

Karar kuralları:

- **Yeterlilik:** Bir ses çerçevesi iki tonun ikisi de gürültünün en az 15 dB üstündeyse "imza var" sayılır. Yeterlilik, imzanın seviyesine bakar: eşik T, histerezis ±2 dB.
- **Gürültü süzme:** Kısa sıçramaları 5 çerçevelik medyan ve "art arda N çerçeve" kuralı süzer.
- **Geçersiz çerçeveler:** `valid=false` çerçeveler (telefon kendi yedek alarmını çalarken) kanıt olarak da yetersizlik olarak da sayılmaz.
- **Alarmı kapatma:** Alarmı yalnızca merkezi alarmdan gelen açık bir "kapandı" mesajı kapatır. Bağlantı kopması (LWT) NO_DATA'ya götürür; veri geri gelince hub FAILOVER üzerinden ve ancak kanıt varsa COVERED'a döner.

## Güvenlik özeti

| Madde | Nasıl |
|---|---|
| Şifreli bağlantı | MQTT TLS 1.2+ (8883). İstemciler yalnızca kendi CA'mıza güvenir |
| Varsayılan şifre yok | Her kullanıcının rastgele, 24 karakterlik ve kendine özgü şifresi var |
| En az yetki | `broker/acl`: örneğin telefon `stentor/alarm/state` konusuna yazamaz |
| Sırlar git dışında | `.env`, `certs/`, `broker/passwd` `.gitignore` içinde (bir test bunu doğrular) |
| Gizlilik | Ham ses telefondan çıkmaz; yalnızca skaler ölçümler gönderilir |
