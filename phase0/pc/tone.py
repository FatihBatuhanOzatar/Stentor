"""Stentor Faz 0 - PC test tonu ureticisi.

Iki eszamanli sinus (varsayilan 2430 Hz + 3570 Hz) uretir, WAV dosyasina yazar ve
Windows'un yerlesik `winsound` modulu ile dongude calar. Harici kutuphane yok.

Kullanim:
  python tone.py              # sabit test tonu; Enter ile durur
  python tone.py --step 12    # AGC testi: 4 s tam seviye / 4 s 12 dB alcak, donusumlu

Neden bu frekanslar? Ikisi de 50'nin kati degil: 50/100 Hz sebeke ugultusunun
harmonikleri iki tonun tam ustune dusmez. Telefon uygulamasindaki Config.F1/F2 ile ayni olmali.
"""
import argparse
import array
import math
import os
import wave
import winsound

SAMPLE_RATE = 48000  # Hz


def tone_segment(freqs, seconds, peak):
    """`seconds` saniyelik ornekler: tonlarin toplami, tepe degeri en fazla `peak` (0..1).

    Frekanslar tam sayi Hz ve sure tam sayi saniye oldugu icin her bolum sifir fazda biter;
    dongu ve seviye degisimi "tik" sesi cikarmaz.
    """
    amp = peak / len(freqs)  # tonlar ust uste binince tepe `peak`'i asmasin
    n = SAMPLE_RATE * seconds
    return [amp * sum(math.sin(2 * math.pi * f * i / SAMPLE_RATE) for f in freqs) for i in range(n)]


def write_wav(path, samples):
    """Mono, 16 bit WAV yazar."""
    pcm = array.array("h", (int(s * 32767) for s in samples))
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SAMPLE_RATE)
        w.writeframes(pcm.tobytes())


def main():
    p = argparse.ArgumentParser(description="Stentor Faz 0 test tonu")
    p.add_argument("--freqs", type=int, nargs="+", default=[2430, 3570], help="ton frekanslari, Hz (tam sayi)")
    p.add_argument("--level", type=float, default=-3.0, help="tepe seviye, dBFS (varsayilan -3)")
    p.add_argument("--step", type=float, default=0.0, help="AGC testi: alcak bolumun kac dB dusuk olacagi (0 = kapali)")
    p.add_argument("--period", type=int, default=4, help="--step ile her bolumun suresi, saniye")
    args = p.parse_args()

    peak = 10 ** (args.level / 20)
    if args.step > 0:
        low = peak * 10 ** (-args.step / 20)
        samples = tone_segment(args.freqs, args.period, peak) + tone_segment(args.freqs, args.period, low)
        mode = f"ADIM: {args.period} s tam / {args.period} s -{args.step:g} dB"
    else:
        samples = tone_segment(args.freqs, 1, peak)
        mode = "SABIT"

    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, "tone.wav")
    write_wav(path, samples)

    winsound.PlaySound(path, winsound.SND_FILENAME | winsound.SND_ASYNC | winsound.SND_LOOP)
    print(f"Caliyor ({mode}) - tonlar {args.freqs} Hz, tepe {args.level:g} dBFS. Durdurmak icin Enter.")
    try:
        input()
    except KeyboardInterrupt:
        pass
    finally:
        winsound.PlaySound(None, 0)
        print("Durdu.")


if __name__ == "__main__":
    main()
