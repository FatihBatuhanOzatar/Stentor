"""SQLite kaydı: telemetri, durum geçişleri, komutlar/onaylar ve olaylar.

Yalnızca skaler ölçümler saklanır; ses verisi için tablo yoktur.
Raporlama (Faz 4) bu tablolardan gecikme, toparlanma süresi ve yanlış alarm sayısını hesaplar.
"""
import os
import sqlite3

SCHEMA = """
CREATE TABLE IF NOT EXISTS telemetry (
    t REAL, session INTEGER, seq INTEGER, l1 REAL, l2 REAL, snr1 REAL, snr2 REAL,
    clip REAL, valid INTEGER, backup INTEGER, level REAL, state TEXT);
CREATE TABLE IF NOT EXISTS transitions (
    t REAL, session INTEGER, old TEXT, new TEXT, reason TEXT);
CREATE TABLE IF NOT EXISTS commands (
    cmd_id INTEGER PRIMARY KEY, t REAL, session INTEGER, backup INTEGER, reason TEXT, ack_t REAL);
CREATE TABLE IF NOT EXISTS events (
    t REAL, kind TEXT, detail TEXT);
"""


class Storage:
    def __init__(self, path):
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        # Hub'da MQTT ve zamanlayıcı ayrı iş parçacıklarında çalışır; erişimi hub'ın kilidi sıralar.
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.executescript(SCHEMA)

    def telemetry(self, t, session, f, level, state):
        self.db.execute("INSERT INTO telemetry VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                        (t, session, f["seq"], f["l1"], f["l2"], f["snr1"], f["snr2"], f["clip"],
                         f["valid"], f["backup"], level, state))

    def transition(self, tr, session):
        self.db.execute("INSERT INTO transitions VALUES (?,?,?,?,?)", (tr.time, session, tr.old, tr.new, tr.reason))

    def command(self, t, cmd_id, session, backup, reason):
        self.db.execute("INSERT INTO commands VALUES (?,?,?,?,?,NULL)", (cmd_id, t, session, backup, reason))

    def ack(self, t, cmd_id):
        self.db.execute("UPDATE commands SET ack_t = ? WHERE cmd_id = ? AND ack_t IS NULL", (t, cmd_id))

    def event(self, t, kind, detail=""):
        self.db.execute("INSERT INTO events VALUES (?,?,?)", (t, kind, detail))

    def commit(self):
        self.db.commit()

    def close(self):
        self.db.commit()
        self.db.close()
