package com.stentor.zone;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.util.Collection;
import java.util.List;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * TLS ayarı: telefon YALNIZCA projenin CA'sına güvenir ve sunucu sertifikasında "stentor-hub" adını arar.
 *
 * IP yerine ad kontrol edilir, çünkü hotspot her açılışta PC'ye farklı bir IP verebilir.
 * Sertifikayı IP'ye bağlamak yerine sabit bir ada bağladık; güvenlik aynıdır çünkü o adla
 * sertifikayı yalnızca projenin CA'sı (özel anahtarı PC'den çıkmaz) imzalayabilir.
 */
final class Tls {
    private Tls() {}

    /** Güven listesinde yalnızca verilen CA olan bir soket fabrikası. */
    static SSLSocketFactory socketFactory(String caPem) throws Exception {
        Certificate ca = CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(caPem.getBytes(StandardCharsets.US_ASCII)));
        KeyStore trusted = KeyStore.getInstance(KeyStore.getDefaultType());
        trusted.load(null, null);
        trusted.setCertificateEntry("stentor-ca", ca);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");  // ortak en yüksek sürüm; broker 1.2 altını reddeder
        context.init(null, tmf.getTrustManagers(), null);
        return context.getSocketFactory();
    }

    /** Bağlanılan IP ne olursa olsun, sunucu sertifikasında beklenen ad (Config.SERVER_NAME) var mı? */
    static HostnameVerifier nameVerifier(String expectedName) {
        return (host, session) -> {
            try {
                return certHasName((X509Certificate) session.getPeerCertificates()[0], expectedName);
            } catch (Exception e) {
                return false;
            }
        };
    }

    /** Sertifikanın "Subject Alternative Name" listesinde verilen DNS adı var mı? */
    static boolean certHasName(X509Certificate cert, String name) throws CertificateParsingException {
        Collection<List<?>> names = cert.getSubjectAlternativeNames();
        if (names == null) return false;
        for (List<?> entry : names) {
            boolean isDns = Integer.valueOf(2).equals(entry.get(0));  // 2 = dNSName
            if (isDns && name.equalsIgnoreCase(String.valueOf(entry.get(1)))) return true;
        }
        return false;
    }
}
