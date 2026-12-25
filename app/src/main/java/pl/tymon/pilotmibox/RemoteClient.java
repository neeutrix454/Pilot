package pl.tymon.pilotmibox;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.net.ssl.SSLSocket;

/** Stale polaczenie pilota (port 6466). Samo laczy sie ponownie po zerwaniu. */
final class RemoteClient {
    enum State { CONNECTING, READY, OFFLINE, NEEDS_PAIRING }

    /** Metody sa wolane z watku w tle. */
    interface Listener {
        void onState(State state);
        void onPin(String fingerprint);
    }

    static final int SHORT = 3, LONG_START = 1, LONG_END = 2;

    // ping | klawisze | tekst | zasilanie | glosnosc | linki aplikacji
    private static final int FEATURES = 1 | 2 | 4 | 32 | 64 | 512;

    private final Identity identity;
    private final String host;
    private final int port;
    private final Listener listener;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile String pin;
    private volatile boolean closed;
    private volatile SSLSocket socket;
    private volatile boolean ready;
    private volatile int imeCounter, fieldCounter;
    private int features = FEATURES;

    RemoteClient(Identity identity, String host, int port, String pin, Listener listener) {
        this.identity = identity;
        this.host = host;
        this.port = port;
        this.pin = pin;
        this.listener = listener;
    }

    void start() {
        new Thread(this::run, "pilot").start();
    }

    void close() {
        closed = true;
        ready = false;
        sender.execute(this::closeSocket);
        sender.shutdown();
    }

    void key(int code, int direction) {
        post(new Pb().msg(10, new Pb().num(1, code).num(2, direction)));
    }

    void openLink(String link) {
        post(new Pb().msg(90, new Pb().str(1, link)));
    }

    /** Wpisuje tekst do pola, ktore jest aktywne na telewizorze. */
    void text(String value) {
        if (value.isEmpty()) return;
        int cursor = value.length() - 1;
        Pb object = new Pb().num(1, cursor).num(2, cursor).str(3, value);
        post(new Pb().msg(21, new Pb().num(1, imeCounter).num(2, fieldCounter)
                .msg(3, new Pb().num(1, 1).msg(2, object))));
    }

    private void post(Pb message) {
        if (!ready || closed) return;
        try {
            sender.execute(() -> write(message));
        } catch (RejectedExecutionException ignored) { }
    }

    private void write(Pb message) {
        SSLSocket s = socket;
        if (s == null) return;
        try {
            message.writeTo(s.getOutputStream());
        } catch (IOException e) {
            closeSocket(); // watek odczytu zauwazy to i polaczy sie ponownie
        }
    }

    private void run() {
        int rejections = 0;
        while (!closed) {
            report(State.CONNECTING);
            boolean rejected = false;
            try {
                session();
            } catch (Identity.Rejected e) {
                rejected = true;
            } catch (IOException | GeneralSecurityException | RuntimeException ignored) {
            }
            if (ready) rejections = 0;
            ready = false;
            closeSocket();
            if (closed) return;
            // Dwa odrzucenia z rzedu to brak parowania, a nie chwilowy problem z Wi-Fi.
            rejections = rejected ? rejections + 1 : rejections;
            if (rejections >= 2) {
                report(State.NEEDS_PAIRING);
                return;
            }
            if (!rejected) report(State.OFFLINE);
            try {
                Thread.sleep(rejected ? 700 : 2500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void session() throws IOException, GeneralSecurityException {
        SSLSocket s = identity.connect(host, port, pin);
        socket = s;
        if (closed) return;
        s.setSoTimeout(20000); // Mi Box wysyla ping co kilka sekund
        while (!closed) {
            Pb.Reader r = new Pb.Reader(readFrame(s));
            while (r.next()) handle(s, r.field, r.bytes);
        }
    }

    private byte[] readFrame(SSLSocket s) throws IOException {
        try {
            return Pb.readFrame(s.getInputStream());
        } catch (SocketTimeoutException e) {
            throw e;
        } catch (IOException e) {
            // W TLS 1.3 odmowa przychodzi dopiero przy pierwszym odczycie.
            throw ready || closed ? e : new Identity.Rejected(e);
        }
    }

    private void handle(SSLSocket s, int field, byte[] body) throws IOException, GeneralSecurityException {
        switch (field) {
            case 1: { // konfiguracja
                long offered = first(body, 1);
                if (offered != 0) features = (int) (offered & FEATURES);
                Pb info = new Pb().num(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0");
                reply(new Pb().msg(1, new Pb().num(1, features).msg(2, info)));
                break;
            }
            case 2: // aktywacja
                reply(new Pb().msg(2, new Pb().num(1, features)));
                if (!ready) {
                    if (pin == null) {
                        pin = Identity.fingerprint(Identity.peer(s));
                        listener.onPin(pin);
                    }
                    ready = true;
                    report(State.READY);
                }
                break;
            case 8: // ping
                reply(new Pb().msg(9, new Pb().num(1, first(body, 1))));
                break;
            case 21: // liczniki aktywnego pola tekstowego
                imeCounter = (int) first(body, 1);
                fieldCounter = (int) first(body, 2);
                break;
            default:
                break;
        }
    }

    private void reply(Pb message) {
        try {
            sender.execute(() -> write(message));
        } catch (RejectedExecutionException ignored) { }
    }

    private static long first(byte[] body, int field) throws IOException {
        Pb.Reader r = new Pb.Reader(body);
        while (r.next()) if (r.field == field) return r.num;
        return 0;
    }

    private void report(State state) {
        if (!closed) listener.onState(state);
    }

    private void closeSocket() {
        SSLSocket s = socket;
        socket = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }
}
