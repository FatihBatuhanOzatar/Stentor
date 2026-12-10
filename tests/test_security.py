"""Kabul senaryosu 9 ve temel güvenlik maddeleri (şartname madde 6), gerçek yerel broker'a karşı.

Bu testler telefon gerektirmez: PC'deki Mosquitto'ya TLS ile bağlanmayı farklı kimlik bilgileriyle dener.
"""
import subprocess
import time

from conftest import connected_client, port_open, try_connect
from hub.config import ROOT


def assert_rejected_by_broker(rc):
    # Broker CONNACK ile reddetmeli. Metin dönerse TLS kurulamamıştır (ör. antivirüs araya girmiş).
    assert not isinstance(rc, str), f"TLS kurulamadı ({rc}); broker'ın cevabına ulaşılamadı"
    assert rc is not None and rc.is_failure, f"beklenen: ret, gelen: {rc}"


def test_valid_login_over_tls_is_accepted(env):
    # Pozitif kontrol: aşağıdaki retlerin "broker zaten çalışmıyor" yüzünden olmadığını kanıtlar.
    assert try_connect("hub", env["STENTOR_HUB_PASSWORD"]) == 0


def test_wrong_password_is_rejected(env):
    assert_rejected_by_broker(try_connect("hub", "yanlis-sifre"))


def test_unknown_user_is_rejected(env):
    assert_rejected_by_broker(try_connect("saldirgan", env["STENTOR_HUB_PASSWORD"]))


def test_anonymous_login_is_rejected(env):
    assert_rejected_by_broker(try_connect())  # kullanıcı adı ve şifre yok


def test_plaintext_mqtt_port_is_closed(env):
    # Şifresiz standart MQTT portu (1883) hiç dinlenmiyor olmalı.
    assert not port_open(1883)


def test_plaintext_client_gets_no_answer_on_tls_port(env):
    # Doğru şifreyle bile TLS'siz konuşan istemci kabul edilmez (CONNACK gelmez).
    assert try_connect("hub", env["STENTOR_HUB_PASSWORD"], tls=False) is None


def test_client_refuses_server_not_signed_by_our_ca(env):
    # İstemci yalnızca bizim CA'mıza güveniyorsa sahte sunucuyu reddeder.
    # Tersini kanıtlıyoruz: genel (işletim sistemi) CA'larıyla bizim sunucumuz doğrulanamıyor.
    assert try_connect("hub", env["STENTOR_HUB_PASSWORD"], ca_file=None) == "SSLCertVerificationError"


def test_phone_cannot_publish_alarm_state(env):
    hub = connected_client("hub", env["STENTOR_HUB_PASSWORD"])
    phone = connected_client("phone1", env["STENTOR_PHONE1_PASSWORD"])
    received = []
    # Broker'da önceden kalmış retained mesajlar (abone olunca hemen gelir) sayılmaz; yalnızca canlı yayınlar.
    hub.on_message = lambda c, userdata, msg: None if msg.retain else received.append(msg.topic)
    hub.subscribe([("stentor/alarm/state", 1), ("stentor/zone1/telemetry", 1)])
    time.sleep(0.5)

    phone.publish("stentor/alarm/state", '{"active": false}', qos=1)  # yasak: telefon alarmı kapatamaz
    phone.publish("stentor/zone1/telemetry", '{"seq": 1}', qos=1)     # izinli (pozitif kontrol)
    time.sleep(1.0)
    for client in (hub, phone):
        client.loop_stop()
        client.disconnect()

    assert "stentor/zone1/telemetry" in received  # abonelik gerçekten çalışıyor
    assert "stentor/alarm/state" not in received  # ACL yasak yayını düşürdü


def test_secret_files_are_ignored_by_git(env):
    secrets = [".env", "certs/ca.key", "certs/server.key", "broker/passwd"]
    ignored = subprocess.run(["git", "check-ignore", *secrets], cwd=ROOT,
                             capture_output=True, text=True).stdout.split()
    assert sorted(ignored) == sorted(secrets)


def test_passwords_are_long_random_and_distinct(env):
    passwords = [env[k] for k in ("STENTOR_HUB_PASSWORD", "STENTOR_ALARM_PASSWORD", "STENTOR_PHONE1_PASSWORD")]
    assert all(len(p) >= 20 for p in passwords)
    assert len(set(passwords)) == len(passwords)  # her kullanıcının şifresi farklı


def test_tests_run_on_isolated_broker_port(env):
    # Test trafiği gerçek sistemin portuna (8883) gitmez; telefon test komutlarını göremez.
    assert env["STENTOR_BROKER_PORT"] == "18883" and env["STENTOR_BROKER_HOST"] == "127.0.0.1"
