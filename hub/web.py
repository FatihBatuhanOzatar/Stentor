"""Panel: hub ile aynı süreçte çalışan küçük bir Flask sunucusu.

Yalnızca 127.0.0.1'i dinler: panele yalnızca PC'nin kendisinden erişilir (ağa açık değil).
Değişiklik yapan istekler (POST) yalnızca JSON kabul eder; başka bir sitenin sayfası tarayıcı
üzerinden düz form göndererek kalibrasyonu ya da test kaydını değiştiremez.
"""
import os
import threading

from flask import Flask, jsonify, request, send_from_directory
from werkzeug.serving import make_server

from hub import report
from hub.calibration import KINDS
from hub.report import SCENARIOS

STATIC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "static")


def create_app(hub):
    app = Flask(__name__)

    def body():
        return request.get_json(force=False, silent=False) or {}   # JSON değilse 415 hatası

    @app.get("/")
    def index():
        return send_from_directory(STATIC, "index.html")

    @app.get("/api/state")
    def state():
        return jsonify(hub.snapshot())

    @app.post("/api/calibration/start")
    def calibration_start():
        kind = body().get("kind")
        if kind not in KINDS:
            return jsonify(error="bilinmeyen ölçüm türü"), 400
        hub.start_calibration(kind)
        return jsonify(ok=True)

    @app.post("/api/calibration/save")
    def calibration_save():
        body()
        threshold, problems = hub.save_calibration()
        return jsonify(threshold=threshold, problems=problems), (200 if threshold is not None else 409)

    @app.get("/api/scenarios")
    def scenarios():
        return jsonify(SCENARIOS)

    @app.post("/api/run/start")
    def run_start():
        data = body()
        scenario = data.get("scenario")
        if scenario not in SCENARIOS:
            return jsonify(error="senaryo 1-9 olmalı"), 400
        hub.start_run(scenario, str(data.get("note", ""))[:200])
        return jsonify(ok=True)

    @app.post("/api/run/mark")
    def run_mark():
        label = str(body().get("label", "olay"))[:60]
        return jsonify(ok=hub.mark(label)), 200

    @app.post("/api/run/end")
    def run_end():
        body()
        hub.end_run()
        return jsonify(ok=True)

    @app.get("/api/report")
    def report_json():
        with hub.lock:
            hub.store.commit()   # son kayıtlar rapora girsin
        return jsonify(report.build(hub.store.path))

    return app


def serve_in_background(hub, port):
    """Paneli arka planda başlatır; durdurmak için dönen sunucunun shutdown()'u çağrılır."""
    server = make_server("127.0.0.1", port, create_app(hub), threaded=True)
    threading.Thread(target=server.serve_forever, daemon=True, name="panel").start()
    return server
