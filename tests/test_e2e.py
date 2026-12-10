"""Uçtan uca testler: gerçek broker (TLS) + gerçek hub + sessiz alarm simülatörü + yazılım telefonu.

Ağ, şemalar, LWT, retained komutlar, ack ve SQLite kaydı gerçek çalışır. Mikrofon ve hoparlör
YOKTUR: "duyulan" seviye yazılım telefonunda elle ayarlanır. Bu yüzden bu testler fiziksel
kabul testlerinin yerine geçmez; yalnızca yazılım zincirinin doğru çalıştığını kanıtlar.
"""
import threading
import time

import pytest

from hub import messages as m
from hub.fsm import COVERED, FAILOVER, IDLE, NO_DATA
from hub.service import Hub
from sim.central_alarm import CentralAlarm
from sim.phone import BLOCKED_DB, OPEN_DB, SimPhone


def wait_until(condition, timeout):
    """Koşul sağlanana kadar bekler; geçen süreyi döndürür (zaman aşımında test başarısız)."""
    start = time.time()
    while not condition():
        if time.time() - start > timeout:
            pytest.fail(f"{timeout} s içinde koşul sağlanmadı")
        time.sleep(0.02)
    return time.time() - start


@pytest.fixture
def system(env, tmp_path):
    hub = Hub(str(tmp_path / "e2e.db"), verbose=False, calibration_file=str(tmp_path / "cal.json"))
    hub.start()
    stop = threading.Event()
    runner = threading.Thread(target=hub.run, args=(stop,), daemon=True)
    runner.start()
    alarm = CentralAlarm(sound=False)
    phone = SimPhone(level=OPEN_DB)
    assert alarm.connected.wait(5) and phone.connected.wait(5)
    wait_until(lambda: hub.fsm.state == IDLE and hub.fsm.phone_online and hub.sent_backup is False, 5)
    yield hub, alarm, phone
    phone.close()
    alarm.close()
    stop.set()
    runner.join()
    hub.stop()


def query(hub, sql):
    with hub.lock:
        return hub.store.db.execute(sql).fetchall()


def test_e2e_s1_no_backup_while_alarm_off(system):
    hub, alarm, phone = system
    phone.level = None          # sessizlik / imzasız gürültü
    time.sleep(1)
    phone.level = BLOCKED_DB
    time.sleep(1)
    assert hub.fsm.state == IDLE and not phone.backup
    assert query(hub, "SELECT COUNT(*) FROM commands WHERE backup = 1") == [(0,)]


def test_e2e_s2_s4_s5_s6_full_cycle(system):
    hub, alarm, phone = system
    alarm.start()
    wait_until(lambda: hub.fsm.state == COVERED, 4)                 # S2
    assert not phone.backup

    phone.level = BLOCKED_DB                                         # S4: sonradan engel
    trigger_s = wait_until(lambda: phone.backup, 5)
    assert hub.fsm.state == FAILOVER and trigger_s < 3.0

    phone.level = OPEN_DB                                            # S5: sinyal geri geldi
    recovery_s = wait_until(lambda: not phone.backup, 8)
    assert hub.fsm.state == COVERED

    phone.level = BLOCKED_DB
    wait_until(lambda: phone.backup, 5)
    alarm.stop()                                                     # S6: merkezi alarm kapandı
    wait_until(lambda: not phone.backup, 2)
    assert hub.fsm.state == IDLE

    time.sleep(0.5)  # son ack'in kaydedilmesi için
    unacked = query(hub, "SELECT COUNT(*) FROM commands WHERE ack_t IS NULL")
    assert unacked == [(0,)], "telefon her komutu onaylamalı"
    print(f"\ntetikleme {trigger_s:.2f} s, toparlanma {recovery_s:.2f} s")


def test_e2e_s3_blocked_from_alarm_start(system):
    hub, alarm, phone = system
    phone.level = BLOCKED_DB
    time.sleep(0.5)
    alarm.start()
    wait_until(lambda: phone.backup, 7)    # doğrulama süresi 5 s
    assert hub.fsm.state == FAILOVER


def test_e2e_s8_link_loss_keeps_alarm_and_recovers(system):
    hub, alarm, phone = system
    alarm.start()
    wait_until(lambda: hub.fsm.state == COVERED, 4)

    phone.drop_link()                                                # TCP sertçe koptu → LWT
    wait_until(lambda: hub.fsm.state == NO_DATA, 2)
    assert hub.fsm.alarm_active, "bağlantı kaybı alarmın kapandığı anlamına gelmez"
    assert hub.sent_backup is True                                   # yedek isteği retained olarak bekliyor

    phone.backup = False
    phone.connect()                                                  # yeniden bağlandı
    wait_until(lambda: phone.backup, 3)                              # retained komutu hemen aldı
    wait_until(lambda: hub.fsm.state == COVERED and not phone.backup, 8)

    states = [row[0] for row in query(hub, "SELECT new FROM transitions ORDER BY rowid")]
    assert states[-3:] == [NO_DATA, FAILOVER, COVERED]


def test_e2e_malformed_telemetry_is_rejected_and_logged(system):
    hub, alarm, phone = system
    frame = phone.frame()
    frame["audio"] = [0.0] * 32                                      # ham ses gönderme denemesi
    phone.client.publish(m.T_TELEMETRY, m.encode(frame), qos=1)
    time.sleep(0.5)
    assert query(hub, "SELECT COUNT(*) FROM events WHERE kind = 'rejected'") == [(1,)]
    assert hub.fsm.state == IDLE


def test_e2e_calibration_sets_threshold_from_phone_measurements(system):
    hub, alarm, phone = system
    phone.level = OPEN_DB
    hub.start_calibration("open")
    wait_until(lambda: "open" in hub.calibration.results, 6)
    phone.level = BLOCKED_DB
    time.sleep(0.3)                       # örtü yerleşsin (gerçek kullanımda da düğmeye örtüden sonra basılır)
    hub.start_calibration("blocked")
    wait_until(lambda: "blocked" in hub.calibration.results, 6)

    threshold, problems = hub.save_calibration()
    assert problems == []
    assert abs(threshold - (OPEN_DB + BLOCKED_DB) / 2) <= 0.1
    assert hub.fsm.threshold_db == threshold
    assert hub.fsm.state == IDLE and not phone.backup     # kalibrasyon alarm başlatmaz
