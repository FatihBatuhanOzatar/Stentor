"""Merkezi alarm simülatörü (PC).

İki şey yapar:
  1) Dijital durum: stentor/alarm/state konusuna {"active", "session", "ts"} yayınlar (retained).
  2) Akustik çıkış: PC hoparlöründen iki tonlu test sesini (2430 + 3570 Hz) döngüde çalar.

Kullanım:  python -m sim.central_alarm        (a = başlat, k = kapat, t = yalnızca test sesi, q = çık)
"""
import array
import math
import os
import sys
import threading
import wave

from hub import messages as m
from hub.config import ROOT
from hub.mqttutil import close, make_client

FREQS = (2430, 3570)    # telefondaki Config.F1/F2 ile aynı olmalı
LEVEL_DBFS = -3.0       # Faz 0 ölçümlerindeki seviye
SAMPLE_RATE = 48000
WAV_PATH = os.path.join(ROOT, "results", "alarm_tone.wav")


def write_tone_wav(path=WAV_PATH):
    """1 saniyelik iki tonlu WAV. Frekanslar tam sayı Hz olduğundan döngü 'tık' sesi çıkarmaz."""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    amp = 10 ** (LEVEL_DBFS / 20) / len(FREQS)
    pcm = array.array("h", (int(32767 * amp * sum(math.sin(2 * math.pi * f * i / SAMPLE_RATE) for f in FREQS))
                            for i in range(SAMPLE_RATE)))
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SAMPLE_RATE)
        w.writeframes(pcm.tobytes())
    return path


class CentralAlarm:
    def __init__(self, sound=True):
        self.sound = sound
        self.state = {"active": False, "session": 0, "ts": m.now_ms()}
        self.connected = threading.Event()
        if sound:
            write_tone_wav()
        self.client = make_client("alarm", "stentor-alarm", m.T_ALARM_STATUS)
        self.client.on_connect = self._on_connect
        self.client.loop_start()

    def _on_connect(self, client, userdata, flags, reason_code, properties):
        if reason_code.is_failure:
            print("broker bağlantıyı reddetti:", reason_code)
            return
        client.publish(m.T_ALARM_STATUS, "online", qos=1, retain=True)
        self._publish()   # (yeniden) bağlanınca güncel durumu tekrar yayınla
        self.connected.set()

    def _publish(self):
        self.client.publish(m.T_ALARM_STATE, m.encode(self.state), qos=1, retain=True)

    def start(self):
        """Yeni alarm oturumu: her başlatmada yeni session numarası."""
        self.state = {"active": True, "session": m.now_ms(), "ts": m.now_ms()}
        self._publish()
        if self.sound:
            import winsound
            winsound.PlaySound(WAV_PATH, winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_LOOP)

    def stop(self):
        """Alarmı yalnızca bu açık mesaj kapatır (bağlantı kopması kapatmaz)."""
        self.state = {"active": False, "session": self.state["session"], "ts": m.now_ms()}
        self._publish()
        if self.sound:
            import winsound
            winsound.PlaySound(None, 0)

    def test_tone(self, on):
        """Kalibrasyon için: yalnızca ses, dijital alarm DEĞİL (hub IDLE kalır, yedek alarm çalmaz)."""
        if self.sound:
            import winsound
            if on:
                winsound.PlaySound(WAV_PATH, winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_LOOP)
            else:
                winsound.PlaySound(None, 0)

    def close(self):
        if self.sound:
            import winsound
            winsound.PlaySound(None, 0)
        close(self.client, m.T_ALARM_STATUS)


def main():
    sys.stdout.reconfigure(errors="replace")
    alarm = CentralAlarm(sound="--mute" not in sys.argv)
    if not alarm.connected.wait(5):
        print("Broker'a bağlanılamadı (broker çalışıyor mu?)")
    print("Merkezi alarm simülatörü | a = başlat, k = kapat, t = yalnızca test sesi (kalibrasyon), q = çık")
    tone_on = False
    try:
        while True:
            key = input("> ").strip().lower()
            if key == "a":
                tone_on = False
                alarm.start()
                print("ALARM AKTİF (oturum", alarm.state["session"], ")")
            elif key == "k":
                alarm.stop()
                print("alarm kapatıldı")
            elif key == "t" and not alarm.state["active"]:
                tone_on = not tone_on
                alarm.test_tone(tone_on)
                print("test sesi " + ("ÇALIYOR (alarm aktif değil)" if tone_on else "durdu"))
            elif key == "q":
                break
    except (KeyboardInterrupt, EOFError):
        pass
    finally:
        alarm.close()


if __name__ == "__main__":
    main()
