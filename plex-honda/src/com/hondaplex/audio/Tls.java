package com.hondaplex.audio;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.KeyStore;
import java.security.Provider;
import java.security.cert.CertificateFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/** Normal certificate checking, against a current CA list instead of the car's 2013 one. */
class Tls {
    static KeyStore roots(InputStream pem) throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        BufferedReader r = new BufferedReader(new InputStreamReader(pem, "UTF-8"));
        StringBuilder one = null;
        int n = 0;
        for (String l; (l = r.readLine()) != null; ) {
            if (l.startsWith("-----BEGIN")) one = new StringBuilder();
            if (one != null) one.append(l).append('\n');
            if (l.startsWith("-----END")) {
                ks.setCertificateEntry("ca" + n++, cf.generateCertificate(
                        new ByteArrayInputStream(one.toString().getBytes("US-ASCII"))));
                one = null;
            }
        }
        return ks;
    }

    static SSLSocketFactory factory(InputStream pem, Provider provider) throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(roots(pem));
        SSLContext c = SSLContext.getInstance("TLS", provider);
        c.init(null, tmf.getTrustManagers(), null);
        return c.getSocketFactory();
    }
}
