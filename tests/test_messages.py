"""Mesaj şeması: yalnızca beklenen skaler alanlar kabul edilir (ham ses taşınamaz)."""
import json

from hub.messages import TELEMETRY_SCHEMA, parse

GOOD = {"seq": 7, "ts": 1765000000000, "l1": -71.5, "l2": -72.0, "snr1": 44.6, "snr2": 41.0,
        "clip": 0.0, "valid": True, "backup": False}


def make(**changes):
    data = dict(GOOD, **changes)
    return json.dumps({k: v for k, v in data.items() if v is not ...}).encode()


def test_valid_telemetry_is_accepted():
    assert parse(make(), TELEMETRY_SCHEMA) == GOOD


def test_integer_value_in_float_field_is_accepted():
    assert parse(make(clip=0), TELEMETRY_SCHEMA) is not None


def test_extra_field_is_rejected():
    assert parse(make(audio=[0.1] * 10), TELEMETRY_SCHEMA) is None   # ham ses denemesi


def test_missing_field_is_rejected():
    assert parse(make(valid=...), TELEMETRY_SCHEMA) is None


def test_wrong_types_are_rejected():
    assert parse(make(valid="true"), TELEMETRY_SCHEMA) is None
    assert parse(make(seq=True), TELEMETRY_SCHEMA) is None           # bool sayı yerine geçmez
    assert parse(make(seq=1.5), TELEMETRY_SCHEMA) is None
    assert parse(make(l1="-71"), TELEMETRY_SCHEMA) is None


def test_non_finite_numbers_are_rejected():
    assert parse(b'{"seq":1,"ts":1,"l1":NaN,"l2":1,"snr1":1,"snr2":1,"clip":0,"valid":true,"backup":false}',
                 TELEMETRY_SCHEMA) is None


def test_garbage_and_oversize_payloads_are_rejected():
    assert parse(b"not json", TELEMETRY_SCHEMA) is None
    assert parse(b"[1,2,3]", TELEMETRY_SCHEMA) is None
    assert parse(b"\xff\xfe", TELEMETRY_SCHEMA) is None
    assert parse(b" " * 600 + make(), TELEMETRY_SCHEMA) is None
