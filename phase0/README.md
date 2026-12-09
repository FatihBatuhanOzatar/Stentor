# Faz 0 — Akustik Fizibilite

Tüm sistemi (MQTT, SQLite, panel) kurmadan önce gerçek telefonda üç soruyu ölçer:

1. **Ayrım:** PC hoparlörü örtülünce imza seviyesi ve SNR kaç dB düşüyor?
2. **AGC:** `UNPROCESSED` kaynağında kazanç kontrolü var mı? PC'deki 12 dB'lik adım telefonda da ~12 dB ölçülüyor mu?
3. **Kendini duyma:** Telefon kendi alarmını durdurduktan kaç ms sonra mikrofon temiz ölçüme dönüyor?

| Dosya | Görevi |
|---|---|
| `pc/tone.py` | Test tonu üreticisi (2430 + 3570 Hz). Yalnızca Python standart kütüphanesini kullanır. |
| `android/` | Saf Java, tek Activity ölçüm uygulaması. Harici kütüphane ve ağ izni yok. |

Uygulama her 50 ms'de yalnızca şu sayıları hesaplar: iki tonun seviyesi (dBFS) ve SNR'ı, 1 kHz yedek ton seviyesi, ham RMS (yalnızca bilgi için) ve kırpılma oranı. Ham ses bellekteki tek bir tamponda işlenir, kaydedilmez.

## Kurulum (bir kez)

1. **Windows:** Ayarlar → Sistem → Ses → hoparlörün → *Ses iyileştirmeleri: Kapalı*. Ses seviyesini sabitle (ör. %60) ve not al.
2. **Telefon:** Geliştirici seçenekleri → *USB hata ayıklama* açık olsun. Telefonu USB ile bağla.
3. **Kur:** `cd phase0\android` ve ardından `.\gradlew.bat installDebug`.
4. "Stentor Faz 0" uygulamasını aç ve mikrofon iznini ver. Telefonun **alarm** ses seviyesini demoda kullanacağın seviyeye getir.

## Ölçüm protokolü (~12 dk)

**Yerleşim:** Telefonu demo mesafesine (2–3 m) koy: masada, ekran yukarı bakacak şekilde. Ölçüm sırasında telefona dokunma.

**Kurallar:**
- Her etikette ~20 s bekle.
- Düzeni değiştirirken önce **Etiketsiz**'e bas, düzeni değiştir, sonra yeni etikete bas.
- Etikete bastıktan sonraki ilk 1 s otomatik olarak atlanır.

Kaynak: **UNPROCESSED** (ekranda "DESTEKLENMİYOR" yazıyorsa **VOICE_REC**). Ardından **Başlat**.

| # | PC | Telefon | Süre |
|---|---|---|---|
| 1 | Ton kapalı, ortam sessiz | **Ortam** | 20 s |
| 2 | Ton kapalı; telefonun ~1 m yakınında normal konuşma | **Konuşma** | 20 s |
| 3 | `python phase0\pc\tone.py` | **Açık** | 20 s |
| 4 | Ton çalarken **PC hoparlörünü** ceketle tamamen ört | **Engelli** | 20 s |
| 5 | Ceketi kaldır, tonu durdur (Enter), sonra `python phase0\pc\tone.py --step 12` | **Adım** | 32 s |
| 6 | Tonu durdur, sonra `python phase0\pc\tone.py` (sabit), hoparlör açık | **Kendini duyma testi** | ~35 s, dokunma |
| 7 | — | **Durdur** | |
| 8 | `python phase0\pc\tone.py --step 12` | Kaynağı **MIC** yap → Başlat → **Adım** 32 s → Durdur (karşılaştırma ölçümü) | |

**Sonuçları gönderme:** **Paylaş** ile özet metnini gönder. Ya da telefon USB'ye takılıyken haber ver, dosyaları çekelim:
`adb pull /sdcard/Android/data/com.stentor.probe/files/` (`faz0_ozet.txt` ve CSV dosyaları).

## Nasıl yorumlanır, neyi kilitleyeceğiz?

| Ölçüm | İyi sonuç | Kilitlenecek parametre |
|---|---|---|
| Ortam / Konuşma: imza % | ~0 olmalı, SNR p90 < 10 dB | İmza (algılama) eşiği |
| Açık: imza %, SNR p10 | ~%100, ≥ 15 dB | — |
| Ayrım (Açık − Engelli) minL | ≥ 8–10 dB | Yeterlilik eşiği + histerezis |
| Adım UNP | ≈ 12 dB (MIC bundan belirgin düşükse, test AGC'yi gerçekten yakalayabiliyor demektir) | Mikrofon kaynağı |
| t_own / t_rec | Birkaç yüz ms | Dinleme penceresinin koruma süresi |
| calarkenSNR / calarkenDL | Bilgi amaçlı: kendi alarmımız ana tonları bozuyor mu? | Trade-off tablosu için kanıt |

**Notlar:**
- Laptop hoparlörleri genelde gövdenin altında veya yanlarındadır. Ceketle gövdenin tamamını sar.
- Adım testi tüm ses zincirini ölçer. Hem UNP hem MIC düşük çıkarsa sıkıştırma PC tarafındadır (ses iyileştirmeleri).
- Zamanlar 50 ms'lik çerçeveler halinde ölçülür (±50 ms).

## Birim testleri (telefon gerekmez)

`cd phase0\android` ve ardından `.\gradlew.bat testDebugUnitTest`: DSP ve test zamanlaması için 10 test.
