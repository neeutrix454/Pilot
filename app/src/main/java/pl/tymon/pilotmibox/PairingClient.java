package pl.tymon.pilotmibox;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;

import javax.net.ssl.SSLSocket;

/** Parowanie (port 6467): Mi Box pokazuje 6-znakowy kod, ktory wpisuje sie w telefonie. */
final class PairingClient implements Closeable {
    static final class WrongCode extends IOException {
        WrongCode() { super("Kod się nie zgadza"); }
    }

    private static final int PAIRING_ACK = 11, OPTIONS = 20, CONFIG = 30, CONFIG_ACK = 31,
            SECRET = 40, SECRET_ACK = 41;

    private final Identity identity;
    private final SSLSocket socket;

    PairingClient(Identity identity, String host, int port) throws IOException, GeneralSecurityException {
        this.identity = identity;
        socket = identity.connect(host, port, null);
    }

    /** Po powrocie z tej metody kod jest widoczny na ekranie telewizora. */
    void start(String phoneName) throws IOException {
        envelope().msg(10, new Pb().str(1, "atvremote").str(2, phoneName)).writeTo(socket.getOutputStream());
        expect(PAIRING_ACK);
        // Kod szesnastkowy (3) o dlugosci 6, telefon w roli wprowadzajacego (1).
        envelope().msg(OPTIONS, new Pb().msg(1, new Pb().num(1, 3).num(2, 6)).num(3, 1))
                .writeTo(socket.getOutputStream());
        expect(OPTIONS);
        envelope().msg(CONFIG, new Pb().msg(1, new Pb().num(1, 3).num(2, 6)).num(2, 1))
                .writeTo(socket.getOutputStream());
        expect(CONFIG_ACK);
    }

    /** Rzuca WrongCode, gdy kod jest bledny - mozna wtedy sprobowac jeszcze raz. */
    void finish(String code) throws IOException, GeneralSecurityException {
        if (!code.matches("[0-9A-Fa-f]{6}")) throw new WrongCode();
        byte[] c = new byte[3];
        for (int i = 0; i < 3; i++) c[i] = (byte) Integer.parseInt(code.substring(2 * i, 2 * i + 2), 16);

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        addKey(sha, identity.cert);
        addKey(sha, Identity.peer(socket));
        sha.update(c, 1, 2);
        byte[] secret = sha.digest();
        if (secret[0] != c[0]) throw new WrongCode(); // pierwszy bajt kodu to suma kontrolna

        envelope().msg(SECRET, new Pb().bytes(1, secret)).writeTo(socket.getOutputStream());
        expect(SECRET_ACK);
    }

    private static void addKey(MessageDigest sha, X509Certificate cert) throws GeneralSecurityException {
        if (!(cert.getPublicKey() instanceof RSAPublicKey)) {
            throw new GeneralSecurityException("Nieobsługiwany klucz urządzenia");
        }
        RSAPublicKey key = (RSAPublicKey) cert.getPublicKey();
        sha.update(magnitude(key.getModulus()));
        sha.update(magnitude(key.getPublicExponent()));
    }

    private static byte[] magnitude(BigInteger n) {
        byte[] b = n.toByteArray();
        return b[0] == 0 ? java.util.Arrays.copyOfRange(b, 1, b.length) : b;
    }

    private static Pb envelope() {
        return new Pb().num(1, 2).num(2, 200);
    }

    private void expect(int field) throws IOException {
        while (true) {
            Pb.Reader r = new Pb.Reader(Pb.readFrame(socket.getInputStream()));
            boolean found = false;
            while (r.next()) {
                if (r.field == 2 && r.num != 200) {
                    if (r.num == 402) throw new WrongCode();
                    throw new IOException("Mi Box odrzucił parowanie (błąd " + r.num + ")");
                }
                if (r.field == field) found = true;
            }
            if (found) return;
        }
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
