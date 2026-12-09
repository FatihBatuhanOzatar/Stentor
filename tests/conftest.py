"""Testlerin ortak parçaları: broker'ı gerekirse başlatma ve MQTT bağlantı yardımcıları."""
import os
import socket
import subprocess
import time
import uuid

import paho.mqtt.client as mqtt
import pytest

from hub.config import ROOT, load_env

MOSQUITTO = r"C:\Program Files\mosquitto\mosquitto.exe"
CA_FILE = os.path.join(ROOT, "certs", "ca.crt")
TLS_PORT = 8883


def port_open(port):
    """127.0.0.1:port'ta dinleyen bir sunucu var mı?"""
    try:
        socket.create_connection(("127.0.0.1", port), timeout=0.5).close()
        return True
    except OSError:
        return False


@pytest.fixture(scope="session")
def env():
    """Broker çalışmıyorsa depo yapılandırmasıyla başlatır; .env değerlerini döndürür."""
    proc = None
    if not port_open(TLS_PORT):
        proc = subprocess.Popen([MOSQUITTO, "-c", "broker/mosquitto.conf"], cwd=ROOT,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(50):
            if port_open(TLS_PORT):
                break
            time.sleep(0.1)
        else:
            proc.kill()
            pytest.fail("Broker başlamadı (yapılandırma hatası olabilir: scripts\\start_broker.ps1 ile dene).")
    yield load_env()
    if proc:
        proc.terminate()
        proc.wait(timeout=5)


def new_client(username=None, password=None, ca_file=CA_FILE, tls=True):
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=f"test-{uuid.uuid4().hex[:8]}")
    if username:
        client.username_pw_set(username, password)
    if tls:
        client.tls_set(ca_certs=ca_file)  # ca_file=None → işletim sisteminin genel CA'ları
    return client


def try_connect(username=None, password=None, ca_file=CA_FILE, tls=True, timeout=3.0):
    """Bağlanmayı dener. Dönüş: CONNACK kodu (0 = kabul), CONNACK gelmediyse None,
    TLS/soket hatasında hata sınıfının adı (ör. 'SSLCertVerificationError')."""
    client = new_client(username, password, ca_file, tls)
    result = {}
    client.on_connect = lambda c, userdata, flags, reason_code, props: result.setdefault("rc", reason_code)
    try:
        client.connect("127.0.0.1", TLS_PORT, keepalive=5)
    except OSError as e:  # ssl.SSLError da OSError'dır
        return type(e).__name__
    deadline = time.time() + timeout
    while "rc" not in result and time.time() < deadline:
        client.loop(timeout=0.1)
    client.disconnect()
    return result.get("rc")


def connected_client(username, password):
    """Bağlanmış ve arka planda mesaj döngüsü çalışan bir istemci döndürür."""
    client = new_client(username, password)
    ready = []
    client.on_connect = lambda c, userdata, flags, reason_code, props: ready.append(reason_code)
    client.connect("127.0.0.1", TLS_PORT, keepalive=5)
    client.loop_start()
    deadline = time.time() + 3
    while not ready and time.time() < deadline:
        time.sleep(0.05)
    assert ready and ready[0] == 0, f"{username} bağlanamadı: {ready}"
    return client
