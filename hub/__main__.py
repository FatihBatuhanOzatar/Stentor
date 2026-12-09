"""Hub'ı ve paneli başlatır:  python -m hub  [--db results/stentor.db] [--threshold -79.5] [--port 8080]"""
import argparse
import sys

from hub.service import Hub
from hub.web import serve_in_background


def main():
    sys.stdout.reconfigure(errors="replace")   # Windows konsolu bazı karakterleri basamazsa çökmesin
    p = argparse.ArgumentParser(description="Stentor hub")
    p.add_argument("--db", default="results/stentor.db", help="SQLite dosyası")
    p.add_argument("--threshold", type=float, default=None,
                   help="yeterlilik eşiği T, dBFS (verilmezse kayıtlı kalibrasyon, o da yoksa Faz 0 değeri)")
    p.add_argument("--port", type=int, default=8080, help="panel portu (yalnızca 127.0.0.1)")
    args = p.parse_args()

    hub = Hub(args.db, args.threshold)
    panel = serve_in_background(hub, args.port)
    print(f"Stentor hub | eşik T = {hub.fsm.threshold_db:.1f} dBFS | kayıt: {args.db}")
    print(f"Panel: http://127.0.0.1:{args.port}  | durdurmak için Ctrl+C")
    hub.start()
    try:
        hub.run()
    except KeyboardInterrupt:
        pass
    finally:
        panel.shutdown()
        hub.stop()


if __name__ == "__main__":
    main()
