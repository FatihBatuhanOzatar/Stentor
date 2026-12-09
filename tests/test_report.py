"""Rapor: kayıttan yanlış alarm sayısı, tetikleme/toparlanma süresi ve beklenen davranış."""
from hub import report
from hub.fsm import COVERED, FAILOVER, IDLE, NO_DATA, VERIFYING, Transition
from hub.storage import Storage


def make_db(tmp_path, scenario, transitions, marks=(), alarm_off_at=None, start=100.0, end=200.0):
    """Tek koşuluk bir kayıt oluşturur. transitions: (zaman, eski, yeni)."""
    path = str(tmp_path / "r.db")
    s = Storage(path)
    run = s.start_run(start, scenario, "deneme")
    for t, old, new in transitions:
        s.transition(Transition(t, old, new, "test"), 1)
    for t, label in marks:
        s.mark(run, t, label)
    if alarm_off_at:
        s.event(alarm_off_at, "alarm", '{"active":false,"session":1,"ts":0}')
    s.command(101.0, 1, 1, 1, "test")
    s.ack(101.25, 1)
    s.end_run(run, end)
    s.close()
    return report.build(path)[0]


def test_s4_trigger_latency_is_measured_from_mark(tmp_path):
    r = make_db(tmp_path, 4, [(101, IDLE, VERIFYING), (102, VERIFYING, COVERED), (111.8, COVERED, FAILOVER)],
                marks=[(110.0, "engel kondu")])
    assert r["observed"] is True
    assert r["reactions"] == ["engel kondu: tetikleme 1.80 s"]
    assert abs(r["ack_max"] - 0.25) < 1e-9
    assert r["false_alarms"] is None            # S4'te yedek alarmın açılması beklenen davranış


def test_s5_recovery_time(tmp_path):
    r = make_db(tmp_path, 5, [(105, COVERED, FAILOVER), (124.0, FAILOVER, COVERED)],
                marks=[(120.0, "engel kalktı")])
    assert r["observed"] is True and r["reactions"] == ["engel kalktı: toparlanma 4.00 s"]


def test_s1_counts_false_alarms(tmp_path):
    clean = make_db(tmp_path, 1, [])
    assert clean["observed"] is True and clean["false_alarms"] == 0


def test_s1_false_alarm_is_reported(tmp_path):
    r = make_db(tmp_path, 1, [(110, IDLE, VERIFYING), (113, VERIFYING, FAILOVER)])
    assert r["observed"] is False and r["false_alarms"] == 1


def test_s7_oscillation_is_detected(tmp_path):
    flapping = [(105, COVERED, FAILOVER), (108, FAILOVER, COVERED), (111, COVERED, FAILOVER), (114, FAILOVER, COVERED)]
    r = make_db(tmp_path, 7, flapping)
    assert r["observed"] is False and "salınım" in r["verdict"]


def test_s8_link_loss_must_not_look_like_alarm_off(tmp_path):
    good = make_db(tmp_path, 8, [(105, COVERED, NO_DATA), (110, NO_DATA, FAILOVER), (112, FAILOVER, COVERED)])
    assert good["observed"] is True


def test_s8_idle_without_alarm_off_is_a_failure(tmp_path):
    bad = make_db(tmp_path, 8, [(105, COVERED, NO_DATA), (110, NO_DATA, IDLE)])
    assert bad["observed"] is False


def test_s9_is_not_judged_from_hub_log(tmp_path):
    assert make_db(tmp_path, 9, [])["observed"] is None


def test_markdown_lists_runs(tmp_path):
    r = make_db(tmp_path, 2, [(101, IDLE, VERIFYING), (102, VERIFYING, COVERED)])
    text = report.to_markdown([r])
    assert "| 1 | S2 |" in text and "görüldü" in text and "VERIFYING → COVERED" in text
