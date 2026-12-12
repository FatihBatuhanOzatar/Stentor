package com.stentor.zone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.FileInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.Test;

/**
 * TLS ayarının gerçek sertifika ve gerçek broker'la denenmesi (bilgisayarda, telefonun kullandığı aynı kodla).
 * Sertifikalar üretilmemişse veya broker çalışmıyorsa bu testler ATLANIR (başarılı sayılmaz).
 */
public class TlsTest {

    private static final File SERVER_CRT = new File("../../certs/server.crt");   // çalışma dizini: android/app

    private static boolean brokerRunning() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", Config.PORT), 300);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    public void serverCertificateCarriesTheExpectedName() throws Exception {
        assumeTrue("certs/server.crt yok", SERVER_CRT.exists());
        X509Certificate cert;
        try (FileInputStream in = new FileInputStream(SERVER_CRT)) {
            cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        assertTrue(Tls.certHasName(cert, Config.SERVER_NAME));
        assertFalse(Tls.certHasName(cert, "evil-hub"));
    }

    /** Telefonun bağlantı ayarlarıyla bağlanmayı dener; beklenen sunucu adı parametre. Dönüş: başarıda null, yoksa hata. */
    private static MqttException connect(String expectedName, String password) throws Exception {
        MqttClient client = new MqttClient("ssl://127.0.0.1:" + Config.PORT, "stentor-junit", new MemoryPersistence());
        MqttConnectOptions o = new MqttConnectOptions();
        o.setUserName(BuildConfig.MQTT_USER);
        o.setPassword(password.toCharArray());
        o.setSocketFactory(Tls.socketFactory(BuildConfig.CA_PEM));
        o.setHttpsHostnameVerificationEnabled(false);
        o.setSSLHostnameVerifier(Tls.nameVerifier(expectedName));
        o.setConnectionTimeout(3);
        try {
            client.connect(o);
            client.disconnect();
            return null;
        } catch (MqttException e) {
            return e;
        } finally {
            client.close();
        }
    }

    @Test
    public void phoneSettingsConnectToRealBroker() throws Exception {
        assumeTrue("broker çalışmıyor", brokerRunning());
        assertNull(connect(Config.SERVER_NAME, BuildConfig.MQTT_PASSWORD));
    }

    @Test
    public void wrongServerNameIsRefused() throws Exception {
        assumeTrue("broker çalışmıyor", brokerRunning());
        // Sertifika projenin CA'sından ama "evil-hub" adını taşımıyor → TLS aşamasında reddedilmeli.
        MqttException e = connect("evil-hub", BuildConfig.MQTT_PASSWORD);
        assertNotNull(e);
        assertTrue(String.valueOf(e.getCause()), e.getCause() instanceof SSLPeerUnverifiedException);
    }

    @Test
    public void wrongPasswordIsRefused() throws Exception {
        assumeTrue("broker çalışmıyor", brokerRunning());
        MqttException e = connect(Config.SERVER_NAME, "yanlis-sifre");
        assertNotNull(e);
        assertEquals(MqttException.REASON_CODE_NOT_AUTHORIZED, e.getReasonCode());   // broker: CONNACK 5
    }
}
