"""3 noktalı kalibrasyon: eşik hesabı ve hatalı ölçümleri yakalama."""
from hub import calibration as cal


def frame(level, snr=40.0, valid=True):
    return {"seq": 0, "ts": 0, "l1": level, "l2": level, "snr1": snr, "snr2": snr,
            "clip": 0.0, "valid": valid, "backup": False}


def measure(c, kind, level, snr=40.0):
    c.start(kind)
    done = False
    for _ in range(cal.FRAMES_NEEDED):
        done = c.on_frame(frame(level, snr))
    assert done and c.active is None


def test_threshold_is_midpoint_of_open_and_blocked():
    c = cal.Calibration()
    measure(c, "ambient", -110.0, snr=1.0)
    measure(c, "open", -71.5)
    measure(c, "blocked", -87.4)
    threshold, problems = c.proposal()
    assert problems == [] and threshold == round((-71.5 - 87.4) / 2, 1)


def test_invalid_frames_are_not_counted():
    c = cal.Calibration()
    c.start("open")
    for _ in range(cal.FRAMES_NEEDED):
        c.on_frame(frame(-40.0, valid=False))   # yedek alarm/kırpılma: ölçüme girmez
    assert c.active == "open" and c.progress() == 0


def test_too_small_separation_is_refused():
    c = cal.Calibration()
    measure(c, "open", -75.0)
    measure(c, "blocked", -78.0)              # 3 dB: histerezis bandına bile sığmaz
    threshold, problems = c.proposal()
    assert threshold is None and "fark" in problems[0]


def test_open_without_signature_is_refused():
    c = cal.Calibration()
    measure(c, "open", -71.5, snr=5.0)        # ton çalmıyordu
    measure(c, "blocked", -90.0, snr=5.0)
    threshold, problems = c.proposal()
    assert threshold is None and any("imza" in p for p in problems)


def test_tone_in_ambient_is_refused():
    c = cal.Calibration()
    measure(c, "ambient", -71.5)              # "ortam" ölçülürken ton açık unutulmuş
    measure(c, "open", -71.5)
    measure(c, "blocked", -87.4)
    assert c.proposal()[0] is None


def test_missing_measurement_gives_no_threshold():
    c = cal.Calibration()
    measure(c, "open", -71.5)
    assert c.proposal()[0] is None


def test_saved_threshold_is_loaded_back(tmp_path):
    path = str(tmp_path / "cal.json")
    assert cal.load_threshold(path) is None
    cal.save(path, -80.2, {"open": {"level": -72.0}})
    assert cal.load_threshold(path) == -80.2
