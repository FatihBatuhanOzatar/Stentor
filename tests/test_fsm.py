"""Durum makinesinin birim testleri: kabul senaryoları 1–8'in YAZILIM tarafı.

Gerçek ses veya telefon yok; Faz 0'da ölçülen seviyelerle sentetik çerçeveler üretilir
ve zaman elle ilerletilir. Fiziksel doğrulama ayrıca gerçek cihazla yapılmalıdır.
"""
from hub.fsm import (COVERED, FAILOVER, IDLE, NO_DATA, NO_SIGNAL_DB, STALE_S, VERIFY_TIMEOUT_S,
                     VERIFYING, ZoneFsm, frame_level)

OPEN_DB = -71.5      # Faz 0: hoparlör açıkken telefonun ölçtüğü seviye
BLOCKED_DB = -87.4   # Faz 0: hoparlör ceketle sarılıyken
FRAME_S = 0.05       # 50 ms çerçeve


def frame(level=OPEN_DB, snr=40.0, valid=True):
    return {"seq": 0, "ts": 0, "l1": level, "l2": level, "snr1": snr, "snr2": snr,
            "clip": 0.0, "valid": valid, "backup": False}


class Run:
    """FSM'i sahte bir saatle süren küçük yardımcı; her geçişi kaydeder."""

    def __init__(self):
        self.fsm = ZoneFsm()
        self.t = 0.0
        self.transitions = []
        self.backup_turned_on = 0

    def _record(self, tr):
        if tr:
            if tr.new in (FAILOVER, NO_DATA) and tr.old not in (FAILOVER, NO_DATA):
                self.backup_turned_on += 1
            self.transitions.append(tr)

    def alarm(self, active, session=1):
        self._record(self.fsm.on_alarm(active, session, self.t))

    def frames(self, seconds, **kw):
        for _ in range(round(seconds / FRAME_S)):
            self.t += FRAME_S
            self._record(self.fsm.on_frame(frame(**kw), self.t))
            self._record(self.fsm.tick(self.t))

    def silence(self, seconds):
        """Hiç telemetri gelmeden zaman geçer (ağ kopuk)."""
        for _ in range(round(seconds / 0.1)):
            self.t += 0.1
            self._record(self.fsm.tick(self.t))

    def entered(self, state):
        """Duruma ilk girildiği an (yoksa None)."""
        return next((tr.time for tr in self.transitions if tr.new == state), None)

    @property
    def state(self):
        return self.fsm.state


# ---------------------------------------------------------------- imza (algılama)

def test_frame_without_both_tones_counts_as_no_signal():
    assert frame_level(frame(snr=40.0)) == OPEN_DB
    assert frame_level(frame(level=-40.0, snr=3.0)) == NO_SIGNAL_DB  # yüksek ama imzasız gürültü
    one_tone = dict(frame(), snr2=5.0)
    assert frame_level(one_tone) == NO_SIGNAL_DB


def test_level_uses_weaker_of_the_two_tones():
    assert frame_level(dict(frame(), l1=-70.0, l2=-80.0)) == -80.0


# ---------------------------------------------------------------- kabul senaryoları (yazılım)

def test_s1_noise_while_alarm_off_never_triggers_backup():
    r = Run()
    r.frames(5, level=-50.0, snr=4.0)    # yüksek ortam gürültüsü/konuşma, imza yok
    r.frames(5, level=OPEN_DB)           # alarm kapalıyken test tonu bile çalsa
    assert r.state == IDLE and r.backup_turned_on == 0 and r.transitions == []


def test_s2_sufficient_signal_reaches_covered_without_backup():
    r = Run()
    r.frames(1)
    r.alarm(True)
    r.frames(5)
    assert r.state == COVERED
    assert r.entered(COVERED) - 1.0 <= 1.2      # ~1 s içinde doğrulandı
    assert r.backup_turned_on == 0


def test_s3_insufficient_from_start_triggers_failover():
    r = Run()
    r.frames(1, level=BLOCKED_DB)
    r.alarm(True)
    r.frames(6, level=BLOCKED_DB)
    assert r.state == FAILOVER and r.fsm.backup
    assert abs(r.entered(FAILOVER) - 1.0 - VERIFY_TIMEOUT_S) <= 0.1   # doğrulama süresi dolunca


def test_s2_late_siren_onset_does_not_trigger_backup():
    # Sahada bulundu: alarm mesajı anında gelir, laptop'un sesi ~2 s sonra başlar.
    r = Run()
    r.frames(1, level=-110.0, snr=0.0)
    r.alarm(True)
    r.frames(2, level=-110.0, snr=0.0)          # ses henüz başlamadı: imza yok
    r.frames(3)                                 # siren duyuluyor
    assert r.state == COVERED and r.backup_turned_on == 0


def test_s3_no_evidence_at_all_fails_over_after_verify_timeout():
    r = Run()
    r.frames(1, level=-50.0, snr=2.0)
    r.alarm(True)
    r.frames(7, level=-79.5)                    # tam eşik üstünde: ne iyi ne kötü (kararsız bölge)
    assert r.state == FAILOVER
    assert abs(r.entered(FAILOVER) - 1.0 - VERIFY_TIMEOUT_S) <= 0.1


def test_s4_obstruction_during_alarm_triggers_failover():
    r = Run()
    r.alarm(True)
    r.frames(3)
    assert r.state == COVERED
    blocked_at = r.t
    r.frames(3, level=BLOCKED_DB)
    assert r.state == FAILOVER
    assert r.entered(FAILOVER) - blocked_at <= 1.7


def test_short_dips_are_filtered_by_median_and_debounce():
    r = Run()
    r.alarm(True)
    r.frames(2)
    for _ in range(40):                          # her 5 çerçevenin 2'si kötü (kapı çarpması, el geçmesi)
        r.frames(0.15)
        r.frames(0.1, level=BLOCKED_DB)
    assert r.state == COVERED and r.backup_turned_on == 0


def test_s5_signal_returns_while_backup_plays_recovers_automatically():
    r = Run()
    r.alarm(True)
    r.frames(2)
    r.frames(3, level=BLOCKED_DB)
    assert r.state == FAILOVER
    restored_at = r.t
    for _ in range(4):                           # yedek çalarken telefon aralıklı dinler
        r.frames(0.6, valid=False)               # kendi alarmı çalıyor: kanıt değil
        r.frames(0.4)                            # dinleme penceresi: merkezi sinyal geri geldi
    assert r.state == COVERED and not r.fsm.backup
    assert r.entered(COVERED) is not None and r.transitions[-1].time - restored_at <= 3.0


def test_s6_central_alarm_off_during_failover_returns_to_idle():
    r = Run()
    r.alarm(True)
    r.frames(6, level=BLOCKED_DB)               # doğrulama süresi (5 s) dolar → FAILOVER
    assert r.state == FAILOVER
    r.alarm(False)
    assert r.state == IDLE and not r.fsm.backup


def test_s7_own_backup_sound_cannot_fake_recovery():
    r = Run()
    r.alarm(True)
    r.frames(6, level=BLOCKED_DB)               # doğrulama süresi (5 s) dolar → FAILOVER
    assert r.state == FAILOVER
    r.frames(5, level=-40.0, valid=False)        # kendi yedek alarmı çok yüksek ama valid=false
    assert r.state == FAILOVER


def test_s7_invalid_frames_are_not_counted_as_insufficient():
    r = Run()
    r.alarm(True)
    r.frames(2)
    assert r.state == COVERED
    r.frames(5, level=-120.0, valid=False)       # kırpılma vb.: kanıt yok, ama yetersizlik de değil
    assert r.state == COVERED and r.backup_turned_on == 0


def test_s7_level_near_threshold_does_not_oscillate():
    r = Run()
    r.alarm(True)
    r.frames(2)
    for _ in range(100):                         # eşik ±1,5 dB etrafında dalgalanan sinyal
        r.frames(0.05, level=-78.0)
        r.frames(0.05, level=-81.0)
    assert r.state == COVERED and len(r.transitions) == 2   # VERIFYING, COVERED; başka geçiş yok


def test_s8_link_loss_is_not_alarm_off():
    r = Run()
    r.alarm(True)
    r.frames(2)
    r.fsm.on_phone_status(False, r.t)            # broker telefonun LWT'sini yayınladı
    r.silence(5)
    assert r.state == NO_DATA and r.fsm.backup and r.fsm.alarm_active


def test_s8_stale_telemetry_without_lwt_goes_no_data():
    r = Run()
    r.alarm(True)
    r.frames(2)
    last = r.t
    r.silence(STALE_S + 0.5)
    assert r.state == NO_DATA
    assert abs(r.entered(NO_DATA) - last - STALE_S) <= 0.2


def test_s8_reconnect_recovers_safely_through_failover():
    r = Run()
    r.alarm(True)
    r.frames(2)
    r.silence(4)
    assert r.state == NO_DATA
    r.frames(0.05)                               # telemetri geri geldi
    assert r.state == FAILOVER                   # hemen "güvende" denmez, yedek açık kalır
    r.frames(2)                                  # kanıt geldi
    assert r.state == COVERED and not r.fsm.backup


def test_alarm_off_during_no_data_returns_to_idle():
    r = Run()
    r.alarm(True)
    r.silence(4)
    assert r.state == NO_DATA
    r.alarm(False)
    assert r.state == IDLE


def test_new_alarm_session_restarts_verification():
    r = Run()
    r.alarm(True, session=1)
    r.frames(2)
    assert r.state == COVERED
    r.alarm(True, session=1)                     # aynı oturumun tekrar yayını (retained): değişiklik yok
    assert r.state == COVERED
    r.alarm(True, session=2)
    assert r.state == VERIFYING
