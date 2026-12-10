"""Bölge-1 karar mantığı: sade bir sonlu durum makinesi (FSM).

Üç kavram ayrı tutulur:
  1) Dijital alarm durumu: on_alarm()   → merkezi alarm AKTİF mi? (yalnızca açık mesajla değişir)
  2) Akustik algılama:     frame_level() → çerçevede iki tonlu imza var mı? (SNR eşiği)
  3) Akustik yeterlilik:   on_frame()    → imza seviyesi eşiğin üstünde mi, yeterince uzun süre?
Bağlantı güncelliği (telemetri geliyor mu?) akustik kanıttan ayrıdır: valid=false çerçeve
"yetersiz" SAYILMAZ, yalnızca "telefon hâlâ konuşuyor" bilgisidir.

Durumlar (Moore makinesi: yedek alarm yalnızca duruma bağlıdır):
  IDLE       merkezi alarm kapalı                        yedek KAPALI
  VERIFYING  alarm yeni başladı, akustik kanıt bekleniyor yedek KAPALI
  COVERED    sinyal yeterli ulaşıyor                     yedek KAPALI
  FAILOVER   sinyal yetersiz → akustik kör nokta         yedek AÇIK
  NO_DATA    alarm aktif ama telemetri yok (fail-safe)   yedek AÇIK

Bu modül dışarıyla konuşmaz (MQTT/SQLite yok); zaman `now` parametresiyle verilir.
Bu sayede tüm senaryolar bilgisayarda, telefonsuz ve beklemeden test edilir.
"""
import statistics
from collections import deque, namedtuple

IDLE, VERIFYING, COVERED, FAILOVER, NO_DATA = "IDLE", "VERIFYING", "COVERED", "FAILOVER", "NO_DATA"
BACKUP_ON_STATES = (FAILOVER, NO_DATA)

Transition = namedtuple("Transition", "time old new reason")

# --- Faz 0 ölçümleriyle kilitlenen parametreler (phase0/measurements/2026-12-09_run2.txt) ---
DETECT_SNR_DB = 15.0          # imza: iki ton da yerel gürültü tabanından en az bu kadar yüksek
DEFAULT_THRESHOLD_DB = -79.5  # yeterlilik eşiği T (sınıfta kalibrasyonla güncellenir)
HYSTERESIS_DB = 2.0           # "iyi" ≥ T+2, "kötü" < T−2; arası kararsız bölge (aç-kapa salınımı olmaz)
MEDIAN_FRAMES = 5             # tek çerçevelik sıçramaları eleyen medyan penceresi
GOOD_TO_COVER = 20            # VERIFYING → COVERED: art arda 20 iyi çerçeve (1 s)
BAD_TO_FAIL = 30              # COVERED → FAILOVER: art arda 30 kötü çerçeve (1,5 s)
GOOD_TO_RECOVER = 16          # FAILOVER → COVERED: 16 iyi çerçeve (en az 2 dinleme penceresi)
# VERIFYING'de "kötü çerçeve" kuralı uygulanmaz: dijital alarm mesajı anında gelir ama sirenin sesi
# geç başlar (sahada laptop'ta ~1,5–2 s ölçüldü) ve doğrulama ~1 s daha sürer. Bu sürede
# doğrulanamazsa → FAILOVER. Bedeli: baştan yetersiz erişimde (S3) yedek alarm ~5 s sonra açılır.
VERIFY_TIMEOUT_S = 5.0
STALE_S = 3.0                 # bu kadar süre telemetri gelmezse → NO_DATA
NO_SIGNAL_DB = -200.0         # imza yokken kullanılan seviye ("hiç duyulmuyor")


def frame_level(frame):
    """Bir çerçevenin akustik kanıtı (dBFS): imza varsa iki tondan zayıfının seviyesi, yoksa NO_SIGNAL_DB.

    Ham ses şiddeti kullanılmaz: gürültülü ama imzasız bir çerçeve (konuşma, alkış) "sinyal yok" sayılır.
    """
    if min(frame["snr1"], frame["snr2"]) < DETECT_SNR_DB:
        return NO_SIGNAL_DB
    return min(frame["l1"], frame["l2"])


class ZoneFsm:
    def __init__(self, threshold_db=DEFAULT_THRESHOLD_DB):
        self.threshold_db = threshold_db
        self.state = IDLE
        self.state_since = 0.0
        self.alarm_active = False
        self.session = None
        self.phone_online = False
        self.last_rx = None       # son telemetri zamanı (bağlantı güncelliği)
        self._levels = deque(maxlen=MEDIAN_FRAMES)
        self._good = 0            # art arda "iyi" geçerli çerçeve sayısı
        self._bad = 0             # art arda "kötü" geçerli çerçeve sayısı

    @property
    def backup(self):
        """Yedek alarm çalmalı mı? Yalnızca duruma bağlıdır."""
        return self.state in BACKUP_ON_STATES

    # ------------------------------------------------------------------ girdiler

    def on_alarm(self, active, session, now):
        """Merkezi alarmın dijital durumu. Alarmı yalnızca açık bir active=False mesajı kapatır."""
        new_session = active and session != self.session
        self.alarm_active, self.session = active, session
        if not active:
            return self._go(IDLE, "merkezi alarm kapatıldı", now) if self.state != IDLE else None
        if new_session or self.state == IDLE:
            return self._go(VERIFYING, "merkezi alarm başladı", now)
        return None

    def on_phone_status(self, online, now):
        """Telefonun MQTT durumu. 'offline' broker'ın LWT'sidir: bağlantı koptu, alarm KAPANMADI."""
        self.phone_online = online
        if not online and self.state in (VERIFYING, COVERED, FAILOVER):
            return self._go(NO_DATA, "telefon bağlantısı koptu (LWT)", now)
        return None

    def on_frame(self, frame, now):
        """Telefondan gelen bir ölçüm çerçevesi."""
        self.last_rx = now          # bağlantı güncelliği: geçerli/geçersiz her çerçeve sayılır
        self.phone_online = True
        if self.state == NO_DATA:
            self._levels.clear()
            return self._go(FAILOVER, "telemetri geri geldi; kanıt gelene kadar yedek açık", now)
        if not frame["valid"]:      # yedek çalarken/kırpılmada: kanıt değil, yetersizlik de değil
            return None

        self._levels.append(frame_level(frame))
        level = statistics.median(self._levels)
        good = level >= self.threshold_db + HYSTERESIS_DB
        bad = level < self.threshold_db - HYSTERESIS_DB
        self._good = self._good + 1 if good else 0
        self._bad = self._bad + 1 if bad else 0

        if self.state == VERIFYING and self._good >= GOOD_TO_COVER:
            return self._go(COVERED, "sinyal yeterli", now)
        if self.state == COVERED and self._bad >= BAD_TO_FAIL:
            return self._go(FAILOVER, "sinyal yetersiz (akustik kör nokta)", now)
        if self.state == FAILOVER and self._good >= GOOD_TO_RECOVER:
            return self._go(COVERED, "sinyal geri geldi", now)
        return None

    def tick(self, now):
        """Zamana bağlı kontroller; ~10 Hz çağrılır."""
        if self.state in (VERIFYING, COVERED, FAILOVER):
            stale = self.last_rx is None or now - self.last_rx > STALE_S
            if not self.phone_online or stale:
                return self._go(NO_DATA, "telemetri kesildi (bağlantı kaybı; alarm kapanmış sayılmaz)", now)
        if self.state == VERIFYING and now - self.state_since > VERIFY_TIMEOUT_S:
            return self._go(FAILOVER, "alarm başından beri sinyal doğrulanamadı", now)
        return None

    # ------------------------------------------------------------------ iç

    def _go(self, new, reason, now):
        old = self.state
        self.state, self.state_since = new, now
        self._good = self._bad = 0
        if new == VERIFYING:
            self._levels.clear()    # yeni oturum: eski kanıt sayılmaz
        return Transition(now, old, new, reason)
