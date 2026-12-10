"""Yerel yapılandırma: depo kökündeki .env dosyasını okur (harici kütüphane yok)."""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load_env(path=os.path.join(ROOT, ".env")):
    """ANAHTAR=DEĞER satırlarını sözlüğe çevirir; boş ve # ile başlayan satırları atlar."""
    values = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    # Ortam değişkeni .env'deki değeri ezer (testler bununla ayrı bir broker portu kullanır).
    values.update({k: v for k, v in os.environ.items() if k.startswith("STENTOR_")})
    return values
