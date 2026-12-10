"""Sınıf içi 3 noktalı kalibrasyon: Ortam, Açık, Engelli.

Yalnızca merkezi alarmın TEST SESİ çalarken yapılır (sim.central_alarm'da `t` tuşu).
Dijital alarm kapalı kaldığı için hub IDLE'da kalır ve telefon yedek alarm çalmaz.

  Ortam   (ton kapalı)       : imza oranı düşük olmalı → ortam sesi tonla karışmıyor mu?
  Açık    (ton açık)         : imza neredeyse her çerçevede olmalı → seviye medyanı
  Engelli (ton açık, laptop montla sarılı) : seviye medyanı
  Eşik T = (Açık + Engelli) / 2   (Faz 0'da elle yaptığımız hesabın aynısı)

Seviye olarak iki tondan zayıfının ham seviyesi (min(l1, l2)) kullanılır; imza olmasa bile
ölçülebilir, böylece hiç duyulmayan "Engelli" durumu da bir sayı verir.
"""
import json
import os
import statistics
import time

from hub.fsm import DETECT_SNR_DB, HYSTERESIS_DB

KINDS = ("ambient", "open", "blocked")
FRAMES_NEEDED = 60              # 60 geçerli çerçeve = 3 s
MIN_OPEN_DETECT = 0.9           # "Açık"ta çerçevelerin en az %90'ında imza olmalı
MAX_AMBIENT_DETECT = 0.05       # "Ortam"da en fazla %5 (Faz 0: %0–0,2)
MIN_SEPARATION_DB = 2 * HYSTERESIS_DB + 2   # histerezis bandı + 2 dB pay = 6 dB


class Calibration:
    def __init__(self):
        self.results = {}     # tür → {"level": dBFS medyanı, "detect": imza oranı, "n": çerçeve}
        self.active = None    # şu an ölçülen tür
        self._levels = []
        self._detected = 0

    def start(self, kind):
        if kind not in KINDS:
            raise ValueError(kind)
        self.active, self._levels, self._detected = kind, [], 0

    def on_frame(self, frame):
        """Hub her geçerli telemetri çerçevesinde çağırır. Ölçüm bitince True döner."""
        if self.active is None or not frame["valid"]:
            return False
        self._levels.append(min(frame["l1"], frame["l2"]))
        self._detected += min(frame["snr1"], frame["snr2"]) >= DETECT_SNR_DB
        if len(self._levels) < FRAMES_NEEDED:
            return False
        self.results[self.active] = {"level": round(statistics.median(self._levels), 1),
                                     "detect": round(self._detected / len(self._levels), 3),
                                     "n": len(self._levels)}
        self.active = None
        return True

    def progress(self):
        return len(self._levels) / FRAMES_NEEDED if self.active else None

    def proposal(self):
        """Önerilen eşik ve kontrol sonuçları. Dönüş: (eşik veya None, uyarı listesi)."""
        problems = []
        open_, blocked, ambient = (self.results.get(k) for k in ("open", "blocked", "ambient"))
        if not open_ or not blocked:
            return None, ["Önce 'Açık' ve 'Engelli' ölçülmeli."]
        if open_["detect"] < MIN_OPEN_DETECT:
            problems.append(f"Açık ölçümde imza oranı düşük (%{open_['detect'] * 100:.0f}). "
                            "Test sesi çalarken 2. Açık'ı tekrarla (ALARM penceresinde t).")
        separation = open_["level"] - blocked["level"]
        if separation < MIN_SEPARATION_DB:
            problems.append(f"Açık ile Engelli arasındaki fark {separation:.1f} dB; en az {MIN_SEPARATION_DB:.0f} dB gerekli. "
                            "Montu laptopun altını ve yanlarını da kapatacak şekilde daha sıkı sar, "
                            "telefonu laptopa biraz yaklaştır; sonra 2 ve 3'ü tekrarla.")
        if ambient and ambient["detect"] > MAX_AMBIENT_DETECT:
            problems.append(f"Ortamda imza oranı %{ambient['detect'] * 100:.0f}. "
                            "Test sesi kapalıyken 1. Ortam'ı tekrarla.")
        if problems:
            return None, problems
        return round((open_["level"] + blocked["level"]) / 2, 1), []


def save(path, threshold_db, results):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"threshold_db": threshold_db, "measured": results,
                   "saved_at": time.strftime("%Y-%m-%d %H:%M:%S")}, f, ensure_ascii=False, indent=2)


def load_threshold(path):
    """Kayıtlı eşik; dosya yoksa None."""
    try:
        with open(path, encoding="utf-8") as f:
            return float(json.load(f)["threshold_db"])
    except (OSError, ValueError, KeyError):
        return None
