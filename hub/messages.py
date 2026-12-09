"""MQTT konuları ve mesaj şemaları.

Gelen her mesaj burada doğrulanır. Şemaya TAM uymayan (eksik/fazla alan, yanlış tip, dizi,
aşırı uzun) mesaj reddedilir. Böylece telefon yanlışlıkla ham ses gönderse bile hub kabul etmez.
"""
import json
import math
import time

T_ALARM_STATE = "stentor/alarm/state"      # retained: merkezi alarmın dijital durumu
T_ALARM_STATUS = "stentor/alarm/status"    # retained + LWT: alarm simülatörü çevrimiçi mi
T_HUB_STATUS = "stentor/hub/status"        # retained + LWT: hub çevrimiçi mi
T_TELEMETRY = "stentor/zone1/telemetry"    # telefon → hub, 20 Hz, yalnızca skaler ölçümler
T_CMD = "stentor/zone1/cmd"                # retained: hub → telefon, istenen yedek alarm durumu
T_ACK = "stentor/zone1/ack"                # telefon → hub: komut uygulandı (oynatma başladı/durdu)
T_ZONE_STATUS = "stentor/zone1/status"     # retained + LWT: telefon çevrimiçi mi

MAX_PAYLOAD_BYTES = 512

# Her alan adı → beklenen tip. Bunların dışında alan kabul edilmez.
TELEMETRY_SCHEMA = {"seq": int, "ts": int, "l1": float, "l2": float, "snr1": float, "snr2": float,
                    "clip": float, "valid": bool, "backup": bool}
ALARM_SCHEMA = {"active": bool, "session": int, "ts": int}
CMD_SCHEMA = {"backup": bool, "session": int, "cmd_id": int, "reason": str, "ts": int}
ACK_SCHEMA = {"cmd_id": int, "backup": bool, "ts": int}


def now_ms():
    return int(time.time() * 1000)


def encode(obj):
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False)


def parse(payload, schema):
    """JSON'u çözer; şemaya tam uyuyorsa sözlük, uymuyorsa None döndürür."""
    if len(payload) > MAX_PAYLOAD_BYTES:
        return None
    try:
        data = json.loads(payload)
    except (ValueError, UnicodeDecodeError):
        return None
    if not isinstance(data, dict) or set(data) != set(schema):
        return None
    if not all(_type_ok(data[key], kind) for key, kind in schema.items()):
        return None
    return data


def _type_ok(value, kind):
    if kind is bool:
        return isinstance(value, bool)
    if kind is str:
        return isinstance(value, str)
    if isinstance(value, bool):  # Python'da True da bir int'tir; sayı alanında kabul etme
        return False
    if kind is int:
        return isinstance(value, int)
    return isinstance(value, (int, float)) and math.isfinite(value)  # NaN/sonsuz kabul edilmez
