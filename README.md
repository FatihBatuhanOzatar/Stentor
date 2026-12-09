# Stentor

**Closed-Loop Digital–Acoustic Verification and Local Failover for Alarm Dead Zones**
CMPE4638 Introduction to IoT, dönem projesi. Eğitim amaçlı bir prototiptir; sertifikalı bir yangın veya can güvenliği sistemi değildir.

- **PC:** Merkezi alarmı simüle eder (test sesi) ve MQTT broker'ı, uygulamayı ve paneli çalıştırır.
- **Android telefon:** Hedef bölgede durur. Test sesinin yeterince güçlü ulaşıp ulaşmadığını ölçer; ulaşmıyorsa yerel yedek alarmı çalar.

## Durum

| Faz | İçerik | Durum |
|---|---|---|
| 0 | Akustik fizibilite (`phase0/`) | Tamam. Ölçümler: `phase0/measurements/` |
| 1 | Güvenli broker: TLS, şifre, ACL, güvenlik testleri | Bu faz |
| 2 | Hub: durum makinesi, SQLite, alarm simülatörü | — |
| 3 | Android uygulaması (Java) | — |
| 4 | Panel, kalibrasyon, test raporu | — |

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

## Güvenlik özeti

| Madde | Nasıl |
|---|---|
| Şifreli bağlantı | MQTT TLS 1.2+ (8883). İstemciler yalnızca kendi CA'mıza güvenir |
| Varsayılan şifre yok | Her kullanıcının rastgele, 24 karakterlik ve kendine özgü şifresi var |
| En az yetki | `broker/acl`: örneğin telefon `stentor/alarm/state` konusuna yazamaz |
| Sırlar git dışında | `.env`, `certs/`, `broker/passwd` `.gitignore` içinde (bir test bunu doğrular) |
| Gizlilik | Ham ses telefondan çıkmaz; yalnızca skaler ölçümler gönderilir |
