# Stentor

**Closed-loop digital–acoustic verification with local failover for alarm dead zones.**
Educational prototype, not a certified life-safety system.

A central alarm can be "on" digitally and still be inaudible in some room. Stentor puts a phone in that
room as a sensor: it listens for the alarm's acoustic signature and reports scalar measurements over MQTT.
A hub decides whether the sound actually reaches the room. If it does not, the hub commands the phone to
play a local backup alarm.

```
 central alarm (PC)  ──state──►  MQTT broker (TLS)  ◄──telemetry──  phone (mic sensor)
   └─ plays 2-tone siren            │       ▲                         ▲   └─ backup alarm
                                    ▼       │ cmd                     │
                                  hub: store (SQLite) + rule (FSM) ───┘ + web dashboard
```

| Course requirement | Implementation |
|---|---|
| IoT device | Android phone (Xiaomi, Android 16), pure Java app in `android/` |
| Sensor | Microphone. Only scalar features leave the phone; raw audio is never stored or sent |
| Protocol | MQTT 3.1.1 over TLS (Mosquitto) |
| Application | Python hub in `hub/`: stores every frame in SQLite and evaluates a state machine |
| Action | Hub publishes a backup-alarm command; the phone plays it and acknowledges. The dashboard shows the state |
| Security | TLS, per-device random passwords, no anonymous access, ACL, secrets kept out of Git |

## Why verify instead of always sounding the backup

- **It fails safe.** The backup stays silent only when there is measured evidence that the central alarm
  is audible in the room. No data, a lost link, or no confirmation within 5 s all turn it on.
- **The evidence is the value.** Conventional systems supervise the speaker wiring, not whether sound
  reaches each room. Stentor turns "alarm sent" into "alarm heard" and logs it per zone with timestamps,
  so a dead zone becomes something that can be found and repaired. An always-on backup would hide it.
- **Dead zones change.** New machines, shelving or a closed door can mask an alarm that was audible at
  commissioning. Each frame is compared with the current noise floor, so masking by new noise is caught
  live, and a new obstruction shows up at the next alarm or alarm test.
- **Many uncoordinated sirens hurt.** Extra sound everywhere reduces the intelligibility of evacuation
  announcements. The backup plays only where it is needed.

Use cases: automated per-room audibility checks during routine alarm tests (schools, factories,
hospitals), noisy workplaces where machinery masks the alarm, and non-audible local actions (light,
vibration, notification) for hearing-impaired occupants on the same pipeline.

**Closed loop.** The central siren changes the room, the phone measures the room, the hub decides, the
phone's backup changes the room again, and the hub keeps measuring and withdraws the backup once the
siren is heard again. No person is in the loop. The phone acknowledges each command, and its own backup
sound, which its microphone also hears, is excluded from the decision.

## Why MQTT

- **Publish/subscribe:** the alarm, hub and phone never address each other directly, so each part can be
  replaced or restarted on its own.
- **Retained messages:** a phone that reconnects immediately receives the current alarm state and its
  current command.
- **Last Will (LWT):** the broker announces when a device drops off. The hub uses this to detect a lost
  link without inventing a heartbeat protocol.
- **QoS per topic:** telemetry at 20 Hz uses QoS 0 (a lost frame is replaced 50 ms later). Commands and
  acknowledgements use QoS 1.
- **Built-in TLS and username/password** in Mosquitto, which covers the security requirement directly.

HTTP polling would add latency and has no LWT. BLE would tie the hub to radio range and needs its own
pairing and security setup.

## Topics

| Topic | Direction | Notes |
|---|---|---|
| `stentor/alarm/state` | alarm → all | retained `{active, session, ts}` |
| `stentor/zone1/telemetry` | phone → hub | `{seq, ts, l1, l2, snr1, snr2, clip, valid, backup}` |
| `stentor/zone1/cmd` | hub → phone | retained `{backup, session, cmd_id, reason, ts}` |
| `stentor/zone1/ack` | phone → hub | `{cmd_id, backup, ts}`: playback started or stopped |
| `stentor/{alarm,hub,zone1}/status` | each client | retained `online` / LWT `offline` |

Payloads are validated against a fixed schema (exact keys and types, 512-byte limit) in `hub/messages.py`.

## Decision logic

The phone computes, every 50 ms, the level of two tones (2430 Hz and 3570 Hz) with a Goertzel filter. A
frame carries the alarm signature only if both tones are at least 15 dB above the local noise floor, so
speech and clapping do not count. The hub (`hub/fsm.py`) runs this state machine:

| State | Meaning | Backup alarm |
|---|---|---|
| IDLE | Central alarm off | off |
| VERIFYING | Alarm just started; waiting up to 5 s for acoustic evidence | off |
| COVERED | The siren reaches the room | off |
| FAILOVER | The siren does not reach the room (dead zone) | **on** |
| NO_DATA | Alarm on but no telemetry from the phone | **on** (fail-safe) |

- **Threshold** T comes from a 3-point calibration (ambient, open, obstructed), placed at the midpoint
  of the open and obstructed levels. A ±2 dB hysteresis band, a 5-frame median and consecutive-frame
  counts prevent flapping.
- **Self-hearing:** while the backup plays, the phone cycles 1 s play / 0.6 s guard / 0.6 s listen. Frames
  outside the listen window are `valid=false`: they are neither evidence nor insufficiency.
- **Only an explicit `active:false` ends an alarm.** A dropped link leads to NO_DATA, never to IDLE.
- **Phone-side fail-safe:** if the phone loses the hub while the alarm is active, it turns the backup
  on by itself after 5 s.

## Setup (Windows, once)

1. Install Mosquitto (`winget install --id EclipseFoundation.Mosquitto --source winget`) and Python 3.12,
   then run `python -m pip install -r requirements.txt`. OpenSSL ships with Git for Windows.
2. Generate a private CA and the broker certificate (SAN `stentor-hub`, `localhost`, `127.0.0.1`) into `certs/`:
   `powershell -ExecutionPolicy Bypass -File scripts\make_certs.ps1`
3. Generate random passwords into `.env` and the hashed `broker/passwd`:
   `powershell -ExecutionPolicy Bypass -File scripts\make_credentials.ps1`
4. Build and install the Android app (reads `.env` and `certs/ca.crt` at build time):
   `cd android; .\gradlew.bat assembleDebug; adb install -r app\build\outputs\apk\debug\app-debug.apk`

## Run

Double-click `start_demo.bat`. It opens the broker, the hub and the central alarm in their own windows,
opens the dashboard and prints the PC's Wi-Fi address for the phone. The same commands by hand, each in
its own terminal from the repository root:

| Command | Role |
|---|---|
| `powershell -ExecutionPolicy Bypass -File scripts\start_broker.ps1` | MQTT broker, TLS on port 8883 only |
| `python -m hub` | Hub and dashboard at http://127.0.0.1:8080. Data goes to `results/stentor.db` |
| `python -m sim.central_alarm` | Central alarm: `a` start, `k` stop, `t` test tone only (for calibration) |
| `python -m sim.phone` | Optional software phone when no real phone is available |

On the phone, start the app, enter the PC's IP on the phone hotspot (or `127.0.0.1` with
`adb reverse tcp:8883 tcp:8883` over USB) and press Start. The PC firewall must allow inbound 8883. The
phone validates the server certificate against the private CA and the name `stentor-hub`, so the
hotspot IP may change freely.

Calibrate once per setup in the dashboard: Ambient, Open (test tone on), Obstructed (test tone on,
laptop fully wrapped in a coat), then Save. The threshold is stored in `results/calibration.json`.
Acceptance runs can be recorded in the dashboard; `python -m hub.report` writes a summary to
`results/report.md`.

**Demo:** press `a` in the alarm window. The siren plays and the dashboard shows COVERED. Wrap the laptop
in the coat: the dashboard shows FAILOVER and the phone plays the backup alarm. Unwrap it: COVERED again
and the phone stops. Press `k` to end the alarm.

## Security

| Item | How |
|---|---|
| Encryption | TLS 1.2+ on 8883. Clients trust only the project CA. No plaintext listener |
| No default credentials | Each client has its own random 24-character password. Anonymous access is disabled |
| Least privilege | `broker/acl`: e.g. the phone cannot publish `stentor/alarm/state` |
| Secrets out of Git | `.env`, `certs/`, `broker/passwd`, keys are git-ignored; a test checks this. The app gets its password at build time |
| Privacy | No raw audio is stored or transmitted, only scalar features |

## Tests

`python -m pytest` runs 66 tests: state machine, message schema, calibration, report, dashboard API,
broker security (wrong password, anonymous, plaintext, untrusted CA, ACL) and end-to-end runs with the
software phone. The tests start their own broker on `127.0.0.1:18883`, so they never reach a real phone
connected to 8883. Android JVM tests: `cd android; .\gradlew.bat testDebugUnitTest`.

## Verification status

| Scenario | Software tests | Real phone |
|---|---|---|
| S1 noise while alarm off, no false trigger | pass | **pass**: 30 s of speech and clapping, 602 frames, 0 signature frames, 0 transitions |
| S2 alarm audible, backup stays off | pass | **pass**: COVERED 4.1 s after the alarm started (siren onset included) |
| S3 alarm inaudible from the start | pass | not yet verified |
| S4 obstruction during the alarm | pass | **pass**: laptop wrapped in a coat, FAILOVER after ~1.5 s, phone ack 113 ms |
| S5 obstruction removed | pass | **pass**: backed off to COVERED automatically, ack 66 ms |
| S6 alarm stopped while backup plays | pass | **pass**: backup off on alarm stop, acks 60–95 ms (3 runs) |
| S7 backup does not fool the sensor | pass | **pass**: 192 of 265 FAILOVER frames marked invalid by the duty cycle; the valid ones stayed below the threshold while covered; no oscillation |
| S8 link loss | pass | LWT and reconnect verified over USB; fail-safe during an active alarm not yet verified |
| S9 invalid credentials | pass (pytest, JUnit, real broker) | not tried from the phone |

S2, S4, S5 and S7 were verified together in one run on 2026-12-10, indoors, with the phone on its own
hotspot (TLS 1.3). Calibration for that setup: ambient −118.6 dBFS, open −63.6 dBFS, laptop wrapped
−77.3 dBFS, separation 13.7 dB, threshold −70.5 dBFS.

Field findings that changed the design:

1. **The siren starts late.** The digital alarm message arrives at once but the laptop's audio begins
   about 1.5–2 s later. The hub used to declare FAILOVER after 1.5 s of missing signal, before the sound
   had started. VERIFYING now fails over only after a 5 s timeout
   (`test_s2_late_siren_onset_does_not_trigger_backup`).
2. **The obstacle must fully enclose the laptop.** The speakers sit under and beside the body. A coat
   laid loosely on top reduced the level by only 2–7 dB; wrapping the whole laptop tightly gave 15.9 dB
   in Phase 0. The dashboard's calibration refuses less than 6 dB and says what to change.
3. **Calibrate per installation.** A threshold carried over from another setup let a wrapped laptop
   still count as audible; after calibrating in place the same coat triggered the backup. Once
   calibrated, the setup must not move: a few centimetres shift the level into the hysteresis band.
4. **Recovery is deliberately slower than failover.** While the backup plays, the phone listens only in
   0.6 s windows and the hub needs 0.8 s of good evidence. In the verified run, the backup stopped about
   5 s after the level began to rise again. Stopping late is the safe direction.

Phase 0 feasibility measurements are in `phase0/`.
