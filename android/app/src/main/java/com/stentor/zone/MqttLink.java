package com.stentor.zone;

import java.nio.charset.StandardCharsets;
import java.util.function.LongSupplier;
import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

/**
 * Broker bağlantısı (saf Java Paho istemcisi, TLS + kullanıcı/şifre + LWT).
 *
 * Gelen mesajları BackupLogic'e iletir; kararı kendisi vermez.
 * Yeniden bağlanma basit tutuldu: ses döngüsü 2 s'de bir ensureConnected() çağırır.
 */
final class MqttLink implements MqttCallbackExtended {

    private final MqttAsyncClient client;
    private final MqttConnectOptions options = new MqttConnectOptions();
    private final BackupLogic logic;
    private final LongSupplier clock;
    private volatile boolean connecting;
    volatile String lastError = "";
    volatile String lastCommandReason = "";

    MqttLink(String host, String user, String password, String caPem, BackupLogic logic, LongSupplier clock)
            throws Exception {
        this.logic = logic;
        this.clock = clock;
        // Bellekte kalıcılık: mesajlar diske yazılmaz.
        client = new MqttAsyncClient("ssl://" + host + ":" + Config.PORT, "stentor-phone1", new MemoryPersistence());
        client.setCallback(this);
        options.setUserName(user);
        options.setPassword(password.toCharArray());
        options.setSocketFactory(Tls.socketFactory(caPem));
        options.setHttpsHostnameVerificationEnabled(false);   // IP'ye göre değil...
        options.setSSLHostnameVerifier(Tls.nameVerifier(Config.SERVER_NAME));  // ...sertifikadaki "stentor-hub" adına göre
        options.setKeepAliveInterval(Config.KEEPALIVE_S);
        options.setConnectionTimeout(5);
        options.setCleanSession(true);
        options.setAutomaticReconnect(false);                   // yeniden bağlanmayı ensureConnected() yapar
        // LWT: telefon düzgün kapanmadan koparsa broker "offline" yayınlar → hub NO_DATA'ya geçer.
        options.setWill(Config.T_STATUS, "offline".getBytes(StandardCharsets.UTF_8), 1, true);
    }

    /** Bağlı değilsek ve bağlanma sürmüyorsa bağlanmayı dener. */
    void ensureConnected() {
        if (client.isConnected() || connecting) return;
        connecting = true;
        try {
            client.connect(options, null, new IMqttActionListener() {
                @Override
                public void onSuccess(IMqttToken token) {
                    connecting = false;
                    lastError = "";
                }

                @Override
                public void onFailure(IMqttToken token, Throwable e) {
                    connecting = false;
                    lastError = describe(e);
                }
            });
        } catch (MqttException e) {
            connecting = false;
            lastError = describe(e);
        }
    }

    boolean isConnected() {
        return client.isConnected();
    }

    void publishTelemetry(String json) {
        publish(Config.T_TELEMETRY, json, 0, false);   // QoS 0: 20 Hz akış, kaybolan çerçeve önemsiz
    }

    void publishAck(String json) {
        publish(Config.T_ACK, json, 1, false);
    }

    /** Düzgün kapanış: LWT gönderilmez, "offline" istemci tarafından yayınlanır. */
    void close() {
        try {
            if (client.isConnected()) {
                client.publish(Config.T_STATUS, "offline".getBytes(StandardCharsets.UTF_8), 1, true)
                        .waitForCompletion(1000);
                client.disconnect().waitForCompletion(1000);
            }
            client.close();
        } catch (MqttException ignored) {
            // uygulama kapanıyor; yapılacak başka bir şey yok
        }
    }

    // ------------------------------------------------------------------ Paho geri çağrıları (MQTT iş parçacığı)

    @Override
    public void connectComplete(boolean reconnect, String serverUri) {
        logic.onConnection(true, clock.getAsLong());
        try {
            client.subscribe(new String[]{Config.T_CMD, Config.T_ALARM_STATE, Config.T_HUB_STATUS}, new int[]{1, 1, 1});
        } catch (MqttException e) {
            lastError = describe(e);
        }
        publish(Config.T_STATUS, "online", 1, true);
    }

    @Override
    public void connectionLost(Throwable cause) {
        logic.onConnection(false, clock.getAsLong());
        lastError = "bağlantı koptu: " + describe(cause);
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        String text = new String(message.getPayload(), StandardCharsets.UTF_8);
        long now = clock.getAsLong();
        switch (topic) {
            case Config.T_CMD:
                Messages.Command cmd = Messages.parseCommand(text);
                if (cmd != null) {
                    logic.onCommand(cmd.backup, cmd.cmdId);
                    lastCommandReason = cmd.reason;
                }
                break;
            case Config.T_ALARM_STATE:
                Boolean active = Messages.parseAlarmActive(text);
                if (active != null) logic.onAlarmState(active);
                break;
            case Config.T_HUB_STATUS:
                logic.onHubStatus("online".equals(text), now);
                break;
            default:
                break;
        }
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
        // QoS 1 teslim onayı; ek işlem gerekmez
    }

    // ------------------------------------------------------------------ iç

    private void publish(String topic, String payload, int qos, boolean retained) {
        if (!client.isConnected()) return;   // bağlı değilken gönderilmez; telemetri zaten sürekli yenilenir
        try {
            client.publish(topic, payload.getBytes(StandardCharsets.UTF_8), qos, retained);
        } catch (MqttException e) {
            lastError = describe(e);
        }
    }

    private static String describe(Throwable e) {
        if (e == null) return "";
        Throwable root = e;
        while (root.getCause() != null) root = root.getCause();
        String msg = root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
        return e == root ? msg : e.getMessage() + " (" + msg + ")";
    }
}
