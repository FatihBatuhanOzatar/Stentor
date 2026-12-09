"""Panel API'si: Flask test istemcisiyle (ağ ve broker gerekmez; hub başlatılmaz)."""
from types import SimpleNamespace

import pytest

from hub import calibration as cal
from hub import messages as m
from hub.service import Hub
from hub.web import create_app


@pytest.fixture
def hub(tmp_path):
    h = Hub(str(tmp_path / "w.db"), verbose=False, calibration_file=str(tmp_path / "cal.json"))
    yield h
    h.store.close()


@pytest.fixture
def client(hub):
    return create_app(hub).test_client()


def feed(hub, level, n):
    """Telefondan n çerçeve gelmiş gibi yapar."""
    for i in range(n):
        payload = m.encode({"seq": i, "ts": 0, "l1": level, "l2": level, "snr1": 40.0, "snr2": 40.0,
                            "clip": 0.0, "valid": True, "backup": False}).encode()
        hub._on_message(None, None, SimpleNamespace(topic=m.T_TELEMETRY, payload=payload))


def test_state_endpoint(client, hub):
    feed(hub, -71.5, 5)
    s = client.get("/api/state").get_json()
    assert s["state"] == "IDLE" and s["phone_online"] is True
    assert len(s["history"]) == 5 and s["history"][-1][1] == -71.5


def test_index_page_is_served(client):
    assert b"Stentor" in client.get("/").data


def test_calibration_flow_sets_threshold_and_file(client, hub, tmp_path):
    client.post("/api/calibration/start", json={"kind": "open"})
    feed(hub, -71.5, cal.FRAMES_NEEDED)
    client.post("/api/calibration/start", json={"kind": "blocked"})
    feed(hub, -87.4, cal.FRAMES_NEEDED)
    r = client.post("/api/calibration/save", json={})
    assert r.status_code == 200
    assert hub.fsm.threshold_db == r.get_json()["threshold"]
    assert cal.load_threshold(str(tmp_path / "cal.json")) == hub.fsm.threshold_db


def test_bad_calibration_is_refused(client, hub):
    r = client.post("/api/calibration/save", json={})
    assert r.status_code == 409 and r.get_json()["problems"]


def test_test_run_is_recorded_and_reported(client, hub):
    client.post("/api/run/start", json={"scenario": 1, "note": "kütüphane"})
    feed(hub, -110.0, 10)
    assert client.post("/api/run/mark", json={"label": "konuşma"}).get_json()["ok"]
    client.post("/api/run/end", json={})
    runs = client.get("/api/report").get_json()
    assert len(runs) == 1 and runs[0]["scenario"] == 1 and runs[0]["observed"] is True


def test_changes_require_json(client):
    # Başka bir sitenin düz form göndermesi (Content-Type JSON değil) reddedilir.
    r = client.post("/api/run/start", data={"scenario": "1"})
    assert r.status_code == 415


def test_unknown_values_are_refused(client):
    assert client.post("/api/calibration/start", json={"kind": "x"}).status_code == 400
    assert client.post("/api/run/start", json={"scenario": 42}).status_code == 400
