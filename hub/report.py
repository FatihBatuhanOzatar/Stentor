"""Kabul testi raporu: hub'ın SQLite kaydından her test koşusu için ölçümler.

Bir koşu panelden başlatılır ("Senaryo 4, başlat"), deney sırasında olaylar işaretlenir
("örtü kondu", "örtü kalktı") ve koşu bitirilir. Rapor her koşu için şunları hesaplar:
  - durum geçişleri (koşu başına göre zamanlarıyla)
  - yedek alarmın kaç kez açıldığı (S1/S2'de bu sayı = yanlış alarm sayısı)
  - her işaretten sonra yedek alarmın açılma (tetikleme) / kapanma (toparlanma) süresi
  - komut → telefon onayı (ack) süresi
  - senaryonun beklenen davranışının kayıtta GÖRÜLÜP GÖRÜLMEDİĞİ

"Görüldü" yalnızca kaydın beklenen geçişleri içerdiğini söyler; deneyin doğru kurulduğunu
(ör. hoparlörün gerçekten örtüldüğünü) deneyi yapan kişi not olarak yazar.

Kullanım:  python -m hub.report [results/stentor.db]   → results/report.md
"""
import os
import sqlite3
import sys
import time

from hub.config import ROOT
from hub.fsm import BACKUP_ON_STATES, COVERED, FAILOVER, IDLE, NO_DATA

SCENARIOS = {
    1: "Alarm kapalıyken ortam gürültüsü (yanlış tetikleme olmamalı)",
    2: "Alarm aktif, yeterli akustik erişim (yedek alarm açılmamalı)",
    3: "Alarm başından beri yetersiz erişim (yedek alarm açılmalı)",
    4: "Alarm sırasında sonradan oluşan engel (yedek alarm açılmalı)",
    5: "Yedek alarm çalarken merkezi sinyalin geri gelmesi (otomatik kapanmalı)",
    6: "Yedek alarm çalarken merkezi alarmın kapatılması (otomatik kapanmalı)",
    7: "Yedek alarmın kendi mikrofon ölçümünü etkilemesi (salınım olmamalı)",
    8: "Ağ bağlantısının kesilip yeniden kurulması (alarm kapandı sanılmamalı)",
    9: "Geçersiz kimlik bilgileriyle bağlantı denemesi (reddedilmeli)",
}


def build(db_path):
    """Her test koşusu için bir sözlük döndürür."""
    db = sqlite3.connect(db_path)
    try:
        runs = db.execute("SELECT id, scenario, note, start_t, end_t FROM test_runs ORDER BY id").fetchall()
        return [_analyze(db, *run) for run in runs]
    finally:
        db.close()


def _analyze(db, run_id, scenario, note, start, end):
    end = end or time.time()   # bitirilmemiş koşu: şu ana kadar
    before = db.execute("SELECT new FROM transitions WHERE t < ? ORDER BY t DESC LIMIT 1", (start,)).fetchone()
    trs = db.execute("SELECT t, old, new, reason FROM transitions WHERE t BETWEEN ? AND ? ORDER BY t",
                     (start, end)).fetchall()
    marks = db.execute("SELECT t, label FROM marks WHERE run_id = ? ORDER BY t", (run_id,)).fetchall()
    acks = db.execute("SELECT ack_t - t FROM commands WHERE t BETWEEN ? AND ? AND ack_t IS NOT NULL",
                      (start, end)).fetchall()
    alarm_off = db.execute("SELECT COUNT(*) FROM events WHERE kind = 'alarm' AND detail LIKE '%\"active\":false%'"
                           " AND t BETWEEN ? AND ?", (start, end)).fetchone()[0] > 0

    states = [before[0] if before else IDLE] + [tr[2] for tr in trs]
    turned_on = sum(1 for _, old, new, _ in trs if new in BACKUP_ON_STATES and old not in BACKUP_ON_STATES)
    turned_off = sum(1 for _, old, new, _ in trs if old in BACKUP_ON_STATES and new not in BACKUP_ON_STATES)
    observed, verdict = expectation(scenario, states, trs, turned_on, turned_off, alarm_off)

    reactions = []
    for t_mark, label in marks:
        change = next(((t, new) for t, old, new, _ in trs
                       if t >= t_mark and (old in BACKUP_ON_STATES) != (new in BACKUP_ON_STATES)), None)
        if change:
            kind = "tetikleme" if change[1] in BACKUP_ON_STATES else "toparlanma"
            reactions.append(f"{label}: {kind} {change[0] - t_mark:.2f} s")
        else:
            reactions.append(f"{label}: yedek alarmda değişiklik yok")

    return {
        "id": run_id, "scenario": scenario, "title": SCENARIOS.get(scenario, "?"), "note": note or "",
        "start": start, "duration": end - start,
        "transitions": [f"+{t - start:.2f} s {old} → {new} ({reason})" for t, old, new, reason in trs],
        "turned_on": turned_on,
        "false_alarms": turned_on if scenario in (1, 2) else None,
        "reactions": reactions,
        "ack_max": max((a[0] for a in acks), default=None),
        "observed": observed, "verdict": verdict,
    }


def expectation(scenario, states, trs, turned_on, turned_off, alarm_off):
    """Senaryonun beklenen davranışı kayıtta var mı? Dönüş: (True/False/None, açıklama)."""
    def appears_in_order(a, b):
        return any(s == a and b in states[i + 1:] for i, s in enumerate(states))

    if scenario == 1:
        return turned_on == 0, ("yedek alarm hiç açılmadı" if turned_on == 0
                                else f"yedek alarm {turned_on} kez açıldı (yanlış alarm)")
    if scenario == 2:
        ok = COVERED in states and turned_on == 0
        return ok, "COVERED'a ulaşıldı, yedek alarm açılmadı" if ok else "COVERED yok ya da yedek alarm açıldı"
    if scenario == 3:
        first_fail = states.index(FAILOVER) if FAILOVER in states else None
        ok = first_fail is not None and COVERED not in states[:first_fail]
        return ok, "COVERED olmadan FAILOVER'a geçildi" if ok else "beklenen FAILOVER görülmedi"
    if scenario == 4:
        ok = appears_in_order(COVERED, FAILOVER)
        return ok, "COVERED → FAILOVER görüldü" if ok else "COVERED → FAILOVER görülmedi"
    if scenario == 5:
        ok = appears_in_order(FAILOVER, COVERED)
        return ok, "FAILOVER → COVERED (otomatik toparlanma) görüldü" if ok else "toparlanma görülmedi"
    if scenario == 6:
        ok = any(old in BACKUP_ON_STATES and new == IDLE for _, old, new, _ in trs)
        return ok, "yedek alarm açıkken alarm kapatıldı → IDLE" if ok else "beklenen geçiş görülmedi"
    if scenario == 7:
        ok = FAILOVER in states and turned_on <= 1 and turned_off <= 1
        return ok, (f"salınım yok (açılma {turned_on}, kapanma {turned_off})" if ok
                    else f"FAILOVER yok ya da salınım var (açılma {turned_on}, kapanma {turned_off})")
    if scenario == 8:
        wrongly_idle = IDLE in states[1:] and not alarm_off
        ok = NO_DATA in states and not wrongly_idle and states[-1] != NO_DATA
        return ok, ("NO_DATA'ya geçildi, alarm kapandı sanılmadı, toparlandı" if ok
                    else "NO_DATA yok, alarm yanlışlıkla IDLE oldu ya da toparlanmadı")
    return None, "hub kaydıyla ölçülmez: `python -m pytest tests/test_security.py -v` ve broker günlüğü"


def to_markdown(runs):
    lines = ["# Stentor kabul testi raporu", "",
             f"Oluşturulma: {time.strftime('%Y-%m-%d %H:%M:%S')}. Yalnızca gerçekten çalıştırılan koşular listelenir.", "",
             "| # | Senaryo | Not | Süre | Beklenen davranış | Yedek açılma | Yanlış alarm | Tepki süreleri | En uzun ack |",
             "|---|---|---|---|---|---|---|---|---|"]
    for r in runs:
        mark = {True: "görüldü", False: "GÖRÜLMEDİ", None: "—"}[r["observed"]]
        lines.append("| {id} | S{scenario} | {note} | {dur:.0f} s | {mark}: {verdict} | {on} | {fa} | {react} | {ack} |".format(
            id=r["id"], scenario=r["scenario"], note=r["note"] or "—", dur=r["duration"], mark=mark,
            verdict=r["verdict"], on=r["turned_on"],
            fa="—" if r["false_alarms"] is None else r["false_alarms"],
            react="<br>".join(r["reactions"]) or "—",
            ack="—" if r["ack_max"] is None else f"{r['ack_max'] * 1000:.0f} ms"))
    lines += ["", "## Geçişler", ""]
    for r in runs:
        lines.append(f"**Koşu {r['id']} — S{r['scenario']}: {r['title']}**")
        lines += [f"- {t}" for t in r["transitions"]] or ["- (geçiş yok)"]
        lines.append("")
    return "\n".join(lines)


def main():
    db_path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "results", "stentor.db")
    text = to_markdown(build(db_path))
    out = os.path.join(ROOT, "results", "report.md")
    with open(out, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"Rapor yazıldı: {out}")


if __name__ == "__main__":
    main()
