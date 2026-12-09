"""Hub, alarm simülatörü ve test telefonu için ortak MQTT bağlantı kurulumu (TLS + şifre + LWT)."""
import os

import paho.mqtt.client as mqtt

from hub.config import ROOT, load_env


def make_client(user, client_id, status_topic, keepalive=5):
    """TLS'li, kimlik bilgili ve LWT'li bir istemci hazırlar (henüz bağlanmaz).

    LWT (Last Will): istemci düzgün kapanmadan koparsa broker `status_topic`'e kalıcı
    (retained) "offline" yayınlar. Böylece canlılık için ayrıca bir protokol yazmıyoruz.
    """
    env = load_env()
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=client_id)
    client.username_pw_set(user, env[f"STENTOR_{user.upper()}_PASSWORD"])
    client.tls_set(ca_certs=os.path.join(ROOT, env["STENTOR_CA_FILE"]))
    client.will_set(status_topic, "offline", qos=1, retain=True)
    client.reconnect_delay_set(min_delay=1, max_delay=5)
    client.connect_async(env["STENTOR_BROKER_HOST"], int(env["STENTOR_BROKER_PORT"]), keepalive=keepalive)
    return client


def close(client, status_topic):
    """Düzgün kapanış: LWT gönderilmez, bu yüzden "offline"ı kendimiz yayınlarız."""
    info = client.publish(status_topic, "offline", qos=1, retain=True)
    try:
        info.wait_for_publish(timeout=2)
    except RuntimeError:   # bağlı değilken yayın kuyruğa alınamaz; kapanışı engellemesin
        pass
    client.disconnect()
    client.loop_stop()
