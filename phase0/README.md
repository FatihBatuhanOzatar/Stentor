# Phase 0: Acoustic Feasibility

Measurements taken on the real phone before the rest of the system was built:

1. **Separation:** how many dB does the signature level drop when the PC speaker is obstructed?
2. **Gain control:** does the `UNPROCESSED` microphone source apply AGC? A 12 dB step at the PC should
   measure about 12 dB on the phone.
3. **Self-hearing:** how long after the phone stops its own alarm is the microphone clean again?

| File | Purpose |
|---|---|
| `pc/tone.py` | Test-tone generator (2430 + 3570 Hz), Python standard library only |
| `android/` | Single-Activity Java measurement app, no external libraries, no network permission |
| `measurements/` | Results of the two measurement runs |

Every 50 ms the app computes the level and SNR of both tones, the level of the 1 kHz backup tone, the RMS
level and the clipping ratio. Raw audio is processed in a single memory buffer and is never stored.

## Results

| Measurement | Result | Parameter |
|---|---|---|
| Signature in ambient noise / speech | 0.0 % / 0.2 % of frames, SNR p90 ≤ 3.1 dB | Signature rule: SNR ≥ 15 dB on both tones |
| Signature with the tone on | 100 % of frames, SNR p10 ≥ 41 dB | same |
| Level, open → laptop wrapped | −71.5 → −87.4 dBFS (15.9 dB) | Threshold at the midpoint, ±2 dB hysteresis |
| 12 dB step, `UNPROCESSED` | 11.8 dB | Microphone source: `UNPROCESSED` |
| Recovery from own alarm | at most 500 ms (5 trials) | Guard time: 600 ms |

## Reproducing the measurements

Setup: turn off audio enhancements in Windows, fix the speaker volume, then install the app with
`cd phase0\android` and `.\gradlew.bat installDebug`. Place the phone on a table with the screen up and do
not move it. Select the `UNPROCESSED` source and press **Başlat** (Start).

| # | PC | Label in the app | Duration |
|---|---|---|---|
| 1 | Tone off, quiet room | **Ortam** (ambient) | 20 s |
| 2 | Tone off, normal speech about 1 m from the phone | **Konuşma** (speech) | 20 s |
| 3 | `python phase0\pc\tone.py` | **Açık** (open) | 20 s |
| 4 | Tone on, laptop fully wrapped in a jacket | **Engelli** (obstructed) | 20 s |
| 5 | `python phase0\pc\tone.py --step 12`, laptop uncovered | **Adım** (step) | 32 s |
| 6 | `python phase0\pc\tone.py`, laptop uncovered | **Kendini duyma testi** (self-hearing test) | 35 s |

Select **Etiketsiz** (no label) while changing the setup. The first second after each label change is
skipped. Results can be exported with **Paylaş** (share) or copied over USB:
`adb pull /sdcard/Android/data/com.stentor.probe/files/`

Unit tests (no phone needed): `cd phase0\android` and `.\gradlew.bat testDebugUnitTest`.
