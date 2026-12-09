"""Yazılım telefonu: gerçek Android uygulamasının MQTT davranışını taklit eder (test ve prova için).

Mikrofon yoktur; "duyulan" seviye elle ayarlanır (`level`). Faz 0 ölçümleri:
  açık hoparlör ≈ -71.5 dBFS, ceketle örtülü ≈ -87.4 dBFS.
Telefonun yapacağı her şeyi yapar: telemetri (20 Hz), komutu uygulama, onay (ack), LWT.
Yedek alarm "çalarken" aralıklı dinler: çalma + koruma süresince çerçeveler valid=false olur.

Kullanım:  python -m sim.phone   (o = açık, e = engelli, s = sessiz, d = bağlantıyı kopar, b = bağlan, q = çık)
"""
import sys
import threading
import time

from hub import messages as m
from hub.mqttutil import close, make_client

OPEN_DB, BLOCKED_DB = -71.5, -87.4
FRAME_S = 0.05
# Yedek alarm çalarken dinleme döngüsü (Faz 3'te Android uygulamasında da aynı fikir):
PLAY_S, GUARD_S, LISTEN_S = 1.0, 0.6, 0.6   # GUARD_S = Faz 0'da ölçülen kendi-sesini-duyma koruması


class SimPhone:
    def __init__(self, level=OPEN_DB, keepalive=2):
        self.level = level            # None = imza yok (hiç ses duyulmuyor)
        self.keepalive = keepalive
        self.backup = False           # yedek alarm şu an "çalıyor" mu
        self.backup_since = 0.0
        self.seq = 0
        self.acked = []               # uygulanan komutların cmd_id'leri
        self.connected = threading.Event()
        self._stop = threading.Event()
        self.client = None
        self.connect()
        threading.Thread(target=self._telemetry_loop, daemon=True).start()

    # ------------------------------------------------------------------ bağlantı

    def connect(self):
        self.client = make_client("phone1", "stentor-phone1", m.T_ZONE_STATUS, keepalive=self.keepalive)
        self.client.on_connect = self._on_connect
        self.client.on_message = self._on_message
        self.client.loop_start()

    def drop_link(self):
        """Ağ kopması taklidi: DISCONNECT göndermeden TCP soketini sertçe kapatır → broker LWT yayınlar."""
        self.connected.clear()
        client, self.client = self.client, None
        client.loop_stop()
        client.socket().close()

    def close(self):
        self._stop.set()
        if self.client:
            close(self.client, m.T_ZONE_STATUS)

    def _on_connect(self, client, userdata, flags, reason_code, properties):
        if reason_code.is_failure:
            return
        client.subscribe([(m.T_CMD, 1), (m.T_ALARM_STATE, 1), (m.T_HUB_STATUS, 1)])
        client.publish(m.T_ZONE_STATUS, "online", qos=1, retain=True)
        self.connected.set()

    def _on_message(self, client, userdata, msg):
        if msg.topic != m.T_CMD:
            return
        cmd = m.parse(msg.payload, m.CMD_SCHEMA)
        if cmd is None:
            return
        if cmd["backup"] != self.backup:
            self.backup = cmd["backup"]
            self.backup_since = time.time()
        # ack = "komutu uyguladım, oynatma başladı/durdu"; sesin duyulduğunun kanıtı DEĞİL
        client.publish(m.T_ACK, m.encode({"cmd_id": cmd["cmd_id"], "backup": self.backup, "ts": m.now_ms()}), qos=1)
        self.acked.append(cmd["cmd_id"])

    # ------------------------------------------------------------------ telemetri

    def listening(self):
        """Yedek alarm kapalıysa hep dinler; çalıyorsa yalnızca döngünün dinleme penceresinde."""
        if not self.backup:
            return True
        phase = (time.time() - self.backup_since) % (PLAY_S + GUARD_S + LISTEN_S)
        return phase >= PLAY_S + GUARD_S

    def frame(self):
        self.seq += 1
        valid = self.listening()
        if self.level is None:
            l, snr = -110.0, 0.0
        else:
            l, snr = self.level, 40.0
        return {"seq": self.seq, "ts": m.now_ms(), "l1": l, "l2": l, "snr1": snr, "snr2": snr,
                "clip": 0.0, "valid": valid, "backup": self.backup}

    def _telemetry_loop(self):
        next_t = time.time()
        while not self._stop.is_set():
            client = self.client
            if client is not None and self.connected.is_set():
                client.publish(m.T_TELEMETRY, m.encode(self.frame()), qos=0)
            next_t += FRAME_S
            time.sleep(max(0.0, next_t - time.time()))


def main():
    sys.stdout.reconfigure(errors="replace")
    phone = SimPhone()
    print("Yazılım telefonu | o = açık, e = engelli, s = sessiz, d = bağlantıyı kopar, b = bağlan, q = çık")
    try:
        while True:
            key = input("> ").strip().lower()
            if key == "o":
                phone.level = OPEN_DB
            elif key == "e":
                phone.level = BLOCKED_DB
            elif key == "s":
                phone.level = None
            elif key == "d" and phone.client:
                phone.drop_link()
            elif key == "b" and not phone.client:
                phone.connect()
            elif key == "q":
                break
            print(f"seviye={phone.level} yedek={'AÇIK' if phone.backup else 'kapalı'} bağlı={phone.connected.is_set()}")
    except (KeyboardInterrupt, EOFError):
        pass
    finally:
        phone.close()


if __name__ == "__main__":
    main()
