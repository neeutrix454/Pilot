package pl.tymon.pilotmibox;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/** Klucz i certyfikat telefonu. Mi Box zapamietuje certyfikat podczas parowania. */
final class Identity {
    /** Urzadzenie odpowiada, ale nie zgadza sie na szyfrowane polaczenie. */
    static final class Rejected extends IOException {
        Rejected(IOException cause) { super(cause); }
    }

    final byte[] keyDer;
    final byte[] certDer;
    final X509Certificate cert;
    private final PrivateKey key;

    Identity(byte[] keyDer, byte[] certDer) throws GeneralSecurityException {
        this.keyDer = keyDer;
        this.certDer = certDer;
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyDer));
        cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
    }

    static Identity create() throws GeneralSecurityException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();

        byte[] algorithm = seq(new byte[]{0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86,
                (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00}); // SHA256withRSA
        byte[] name = seq(tlv(0x31, seq(new byte[]{0x06, 0x03, 0x55, 0x04, 0x03},
                tlv(0x0C, "atvremote".getBytes(StandardCharsets.UTF_8)))));
        byte[] validity = seq(time("200101000000Z"), time("491231235959Z"));
        byte[] serial = new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray();
        byte[] body = seq(tlv(0xA0, tlv(0x02, new byte[]{2})), tlv(0x02, serial), algorithm,
                name, validity, name, pair.getPublic().getEncoded());

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(body);
        byte[] cert = seq(body, algorithm, tlv(0x03, new byte[]{0}, signer.sign()));
        return new Identity(pair.getPrivate().getEncoded(), cert);
    }

    /** Laczy sie po TLS. Jesli pin nie jest null, certyfikat Mi Boxa musi byc ten sam co wczesniej. */
    SSLSocket connect(String host, int port, String pin) throws IOException, GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{new Keys()}, new TrustManager[]{new Trust(pin)}, null);
        Socket raw = new Socket();
        try {
            raw.setTcpNoDelay(true);
            raw.connect(new InetSocketAddress(host, port), 5000);
            raw.setSoTimeout(10000);
            SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(raw, host, port, true);
            tls.setUseClientMode(true);
            try {
                tls.startHandshake();
            } catch (SocketTimeoutException e) {
                throw e;
            } catch (IOException e) {
                throw new Rejected(e);
            }
            return tls;
        } catch (IOException | RuntimeException e) {
            raw.close();
            throw e;
        }
    }

    static X509Certificate peer(SSLSocket socket) throws IOException {
        return (X509Certificate) socket.getSession().getPeerCertificates()[0];
    }

    static String fingerprint(X509Certificate cert) throws GeneralSecurityException {
        StringBuilder s = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(cert.getEncoded())) {
            s.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        return s.toString();
    }

    private static byte[] time(String t) {
        return tlv(0x17, t.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] seq(byte[]... parts) {
        return tlv(0x30, parts);
    }

    private static byte[] tlv(int tag, byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) len += p.length;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        if (len < 128) {
            o.write(len);
        } else if (len < 256) {
            o.write(0x81);
            o.write(len);
        } else {
            o.write(0x82);
            o.write(len >> 8);
            o.write(len);
        }
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    /** Zawsze przedstawia nasz certyfikat, bez wzgledu na liste urzedow podana przez Mi Box. */
    private final class Keys extends X509ExtendedKeyManager {
        @Override public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return "k"; }
        @Override public String chooseEngineClientAlias(String[] t, Principal[] i, SSLEngine e) { return "k"; }
        @Override public String[] getClientAliases(String t, Principal[] i) { return new String[]{"k"}; }
        @Override public String[] getServerAliases(String t, Principal[] i) { return null; }
        @Override public String chooseServerAlias(String t, Principal[] i, Socket s) { return null; }
        @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{cert}; }
        @Override public PrivateKey getPrivateKey(String a) { return key; }
    }

    /**
     * Mi Box ma certyfikat podpisany sam przez siebie, wiec zwykla weryfikacja nie zadziala.
     * Przy parowaniu tozsamosc potwierdza kod z ekranu, a potem porownujemy odcisk certyfikatu.
     */
    private static final class Trust extends X509ExtendedTrustManager {
        private final String pin;

        Trust(String pin) { this.pin = pin; }

        private void check(X509Certificate[] chain) throws CertificateException {
            if (pin == null) return;
            try {
                if (pin.equals(fingerprint(chain[0]))) return;
            } catch (GeneralSecurityException e) {
                throw new CertificateException(e);
            }
            throw new CertificateException("Certyfikat Mi Boxa sie zmienil");
        }

        @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException { check(c); }
        @Override public void checkServerTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException { check(c); }
        @Override public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException { check(c); }
        @Override public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { throw new CertificateException(); }
        @Override public void checkClientTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException { throw new CertificateException(); }
        @Override public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException { throw new CertificateException(); }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
