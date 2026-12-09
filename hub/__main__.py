"""Hub'ı başlatır:  python -m hub  [--db results/stentor.db] [--threshold -79.5]"""
import argparse
import sys

from hub.fsm import DEFAULT_THRESHOLD_DB
from hub.service import Hub


def main():
    sys.stdout.reconfigure(errors="replace")   # Windows konsolu bazı karakterleri basamazsa çökmesin
    p = argparse.ArgumentParser(description="Stentor hub")
    p.add_argument("--db", default="results/stentor.db", help="SQLite dosyası")
    p.add_argument("--threshold", type=float, default=DEFAULT_THRESHOLD_DB,
                   help="yeterlilik eşiği T, dBFS (kalibrasyondan)")
    args = p.parse_args()

    hub = Hub(args.db, args.threshold)
    print(f"Stentor hub | eşik T = {args.threshold:.1f} dBFS | kayıt: {args.db} | durdurmak için Ctrl+C")
    hub.start()
    try:
        hub.run()
    except KeyboardInterrupt:
        pass
    finally:
        hub.stop()


if __name__ == "__main__":
    main()
