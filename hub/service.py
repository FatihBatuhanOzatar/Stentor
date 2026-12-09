"""Hub servisi: MQTT mesajlarını durum makinesine verir, kararı telefona komut olarak gönderir, her şeyi kaydeder.

İki iş parçacığı vardır:
  - paho'nun ağ döngüsü: mesaj geldikçe _on_message çağrılır
  - ana döngü (run): saniyede 10 kez step() → zaman aşımı kontrolleri ve diske yazma
İkisi aynı kilidi kullanır; durum makinesine aynı anda tek kişi dokunur.
"""
import threading
import time

from hub import messages as m
from hub.fsm import ZoneFsm, frame_level
from hub.mqttutil import close, make_client
from hub.storage import Storage


def log(text):
    print(time.strftime("%H:%M:%S"), text, flush=True)


class Hub:
    def __init__(self, db_path, threshold_db=None, verbose=True):
        self.fsm = ZoneFsm() if threshold_db is None else ZoneFsm(threshold_db)
        self.store = Storage(db_path)
        self.lock = threading.Lock()
        self.verbose = verbose
        self.sent_backup = None   # telefona en son gönderilen istek (None = henüz gönderilmedi)
        self.last_ack = None      # telefonun en son onayladığı komut
        self.cmd_id = m.now_ms()  # artan komut numarası; saatle başlar ki hub yeniden başlayınca çakışmasın
        self.client = make_client("hub", "stentor-hub", m.T_HUB_STATUS)
        self.client.on_connect = self._on_connect
        self.client.on_message = self._on_message

    # ------------------------------------------------------------------ yaşam döngüsü

    def start(self):
        self.client.loop_start()

    def run(self, stop_event=None):
        """Ctrl+C ya da stop_event gelene kadar çalışır."""
        stop_event = stop_event or threading.Event()
        while not stop_event.is_set():
            self.step()
            stop_event.wait(0.1)

    def stop(self):
        close(self.client, m.T_HUB_STATUS)
        with self.lock:
            self.store.close()

    def step(self):
        now = time.time()
        with self.lock:
            self._apply(self.fsm.tick(now), now)
            self.store.commit()

    # ------------------------------------------------------------------ MQTT

    def _on_connect(self, client, userdata, flags, reason_code, properties):
        if reason_code.is_failure:
            self._log(f"broker bağlantıyı reddetti: {reason_code}")
            return
        client.subscribe([(m.T_ALARM_STATE, 1), (m.T_ALARM_STATUS, 1), (m.T_TELEMETRY, 0),
                          (m.T_ACK, 1), (m.T_ZONE_STATUS, 1)])
        client.publish(m.T_HUB_STATUS, "online", qos=1, retain=True)
        with self.lock:
            self.sent_backup = None   # broker yeniden başlamış olabilir: komutu tekrar yayınla
        self._log("broker'a bağlandı (TLS)")

    def _on_message(self, client, userdata, msg):
        now = time.time()
        with self.lock:
            if msg.topic == m.T_TELEMETRY:
                frame = m.parse(msg.payload, m.TELEMETRY_SCHEMA)
                if frame is None:
                    return self._reject(msg, now)
                tr = self.fsm.on_frame(frame, now)
                self.store.telemetry(now, self.fsm.session, frame, frame_level(frame), self.fsm.state)
                self._apply(tr, now)

            elif msg.topic == m.T_ALARM_STATE:
                alarm = m.parse(msg.payload, m.ALARM_SCHEMA)
                if alarm is None:
                    return self._reject(msg, now)
                self.store.event(now, "alarm", m.encode(alarm))
                self._apply(self.fsm.on_alarm(alarm["active"], alarm["session"], now), now)

            elif msg.topic == m.T_ZONE_STATUS:
                online = msg.payload == b"online"
                self.store.event(now, "phone", "online" if online else "offline")
                self._log(f"telefon {'çevrimiçi' if online else 'ÇEVRİMDIŞI'}")
                self._apply(self.fsm.on_phone_status(online, now), now)

            elif msg.topic == m.T_ACK:
                ack = m.parse(msg.payload, m.ACK_SCHEMA)
                if ack is None:
                    return self._reject(msg, now)
                self.store.ack(now, ack["cmd_id"])
                self.last_ack = ack
                self._log(f"telefon onayladı: yedek alarm {'AÇIK' if ack['backup'] else 'kapalı'}")

            elif msg.topic == m.T_ALARM_STATUS:
                # Simülatörün kopması alarmı KAPATMAZ; yalnızca kaydedilir.
                self.store.event(now, "alarm_status", msg.payload.decode(errors="replace"))

    # ------------------------------------------------------------------ iç

    def _apply(self, tr, now):
        """Geçiş olduysa kaydet; yedek alarm isteği değiştiyse telefona komut gönder."""
        if tr:
            self.store.transition(tr, self.fsm.session)
            self._log(f"{tr.old} -> {tr.new}: {tr.reason}")
        # Bağlı değilken gönderme: bağlanınca _on_connect sent_backup'ı sıfırlar, güncel istek o an gider.
        if self.fsm.backup != self.sent_backup and self.client.is_connected():
            self._send_command(now, tr.reason if tr else "güncel durum (bağlantı kuruldu)")

    def _send_command(self, now, reason):
        self.cmd_id += 1
        cmd = {"backup": self.fsm.backup, "session": self.fsm.session or 0,
               "cmd_id": self.cmd_id, "reason": reason, "ts": m.now_ms()}
        # retained: telefon sonradan bağlansa bile güncel isteği hemen alır
        self.client.publish(m.T_CMD, m.encode(cmd), qos=1, retain=True)
        self.store.command(now, cmd["cmd_id"], cmd["session"], cmd["backup"], reason)
        self.sent_backup = self.fsm.backup
        self._log(f"komut: yedek alarm {'AÇ' if cmd['backup'] else 'KAPAT'}")

    def _reject(self, msg, now):
        self.store.event(now, "rejected", msg.topic)   # içeriği saklamıyoruz, yalnızca konu
        self._log(f"şemaya uymayan mesaj atıldı: {msg.topic}")

    def _log(self, text):
        if self.verbose:
            log(text)
