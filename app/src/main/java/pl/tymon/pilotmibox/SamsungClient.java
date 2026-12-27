package pl.tymon.pilotmibox;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Telewizory Samsung z systemem Tizen (od 2016 r.) przez Wi-Fi. */
final class SamsungClient implements Remote {
    /** Telewizor odmowil albo nikt nie wybral "Zezwol". */
    private static final class Denied extends IOException { }

    private static final int CLOSE = 8, PING = 9, PONG = 10, TEXT = 1;

    private final Identity identity;
    private final String host, mac;
    private final int securePort, plainPort;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile String token;
    private volatile Socket socket;
    private volatile int port;
    private volatile boolean closed, ready;

    SamsungClient(Identity identity, String host, String mac, String token, Listener listener) {
        this(identity, host, mac, token, 8002, 8001, listener);
    }

    SamsungClient(Identity identity, String host, String mac, String token, int securePort, int plainPort,
                  Listener listener) {
        this.identity = identity;
        this.host = host;
        this.mac = mac;
        this.token = token;
        this.securePort = securePort;
        this.plainPort = plainPort;
        this.listener = listener;
    }

    @Override public void start() { new Thread(this::run, "samsung").start(); }

    @Override public void close() {
        closed = true;
        ready = false;
        sender.execute(this::closeSocket);
        sender.shutdown();
    }

    @Override public void key(int code, int direction) {
        if (!ready) {
            if (code == 26 && direction != LONG_END) background(() -> SamsungNet.wake(mac, host));
            return;
        }
        String name = SamsungKeys.name(code);
        if (name == null) return;
        String command = direction == LONG_START ? "Press" : direction == LONG_END ? "Release" : "Click";
        post(control(command, name, "SendRemoteKey"));
    }

    @Override public void text(String value) {
        if (value.isEmpty()) return;
        post(control(Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)),
                "base64", "SendInputString"));
    }

    private static String control(String command, String data, String type) {
        return "{\"method\":\"ms.remote.control\",\"params\":{\"Cmd\":\"" + command + "\",\"DataOfCmd\":\"" + data
                + "\",\"Option\":\"false\",\"TypeOfRemote\":\"" + type + "\"}}";
    }

    @Override public void openApp(App app) {
        if (!ready) return;
        // Osobny watek, zeby czekanie na odpowiedz nie blokowalo strzalek.
        new Thread(() -> {
            for (String id : app.samsungIds) {
                try {
                    if (SamsungNet.launch(identity, host, port, port == securePort, id)) return;
                } catch (IOException | GeneralSecurityException ignored) { }
            }
            post("{\"method\":\"ms.channel.emit\",\"params\":{\"event\":\"ed.apps.launch\",\"to\":\"host\","
                    + "\"data\":{\"appId\":\"" + app.samsungIds[0] + "\",\"action_type\":\"DEEP_LINK\"}}}");
        }, "aplikacja").start();
    }

    private void post(String json) {
        if (ready) background(() -> write(TEXT, json.getBytes(StandardCharsets.UTF_8)));
    }

    private void background(Runnable r) {
        try {
            sender.execute(r);
        } catch (RejectedExecutionException ignored) { }
    }

    private void run() {
        while (!closed) {
            report(State.CONNECTING);
            try {
                session();
            } catch (Denied e) {
                closeSocket();
                if (closed) return;
                if (token == null) {
                    report(State.NEEDS_PAIRING);
                    return;
                }
                token = null; // stara zgoda wygasla: popros o nowa
                listener.onSecret(null);
                continue;
            } catch (IOException | GeneralSecurityException | RuntimeException ignored) { }
            ready = false;
            closeSocket();
            report(State.OFFLINE);
            try {
                Thread.sleep(2500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void session() throws IOException, GeneralSecurityException {
        Socket s;
        port = securePort;
        try {
            s = SamsungNet.open(identity, host, securePort, true);
        } catch (IOException e) {
            port = plainPort; // modele z 2016 r.
            s = SamsungNet.open(identity, host, plainPort, false);
        }
        socket = s;
        if (closed) return;
        s.setTcpNoDelay(true);
        s.setSoTimeout(10000);
        upgrade(s);
        if (token == null) report(State.WAITING);
        s.setSoTimeout(40000); // czas na wybranie "Zezwol" na telewizorze
        InputStream in = s.getInputStream();
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (!closed) {
            int head;
            try {
                head = in.read();
            } catch (SocketTimeoutException e) {
                if (!ready) throw new Denied();
                background(() -> write(PING, new byte[0])); // wykrywa zerwane polaczenie
                continue;
            }
            if (head < 0) throw new EOFException();
            byte[] body = readBody(in);
            int op = head & 15;
            if (op == CLOSE) throw new EOFException();
            if (op == PING) background(() -> write(PONG, body));
            if (op > 2) continue;
            message.write(body, 0, body.length);
            if (message.size() > 1 << 20) throw new IOException("Za duza wiadomosc");
            if ((head & 0x80) != 0) {
                handle(s, new String(message.toByteArray(), StandardCharsets.UTF_8));
                message.reset();
            }
        }
    }

    private void upgrade(Socket s) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String name = Base64.getEncoder().encodeToString("Pilot".getBytes(StandardCharsets.UTF_8));
        String request = "GET /api/v2/channels/samsung.remote.control?name=" + name
                + (token == null ? "" : "&token=" + token) + " HTTP/1.1\r\nHost: " + host + ":" + port
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
                + Base64.getEncoder().encodeToString(nonce) + "\r\n\r\n";
        s.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        StringBuilder reply = new StringBuilder();
        while (reply.indexOf("\r\n\r\n") < 0) {
            int c = s.getInputStream().read();
            if (c < 0 || reply.length() > 8192) throw new EOFException();
            reply.append((char) c);
        }
        if (!reply.toString().matches("(?s)HTTP/1\\.1 101.*")) throw new IOException("Brak zgody na WebSocket");
    }

    private void handle(Socket s, String json) throws IOException {
        String event = SamsungNet.field(json, "event");
        if ("ms.channel.connect".equals(event)) {
            String fresh = SamsungNet.field(json, "token");
            if (fresh != null && fresh.matches("[A-Za-z0-9_-]+") && !fresh.equals(token)) {
                token = fresh;
                listener.onSecret(fresh);
            }
            s.setSoTimeout(25000);
            ready = true;
            report(State.READY);
        } else if ("ms.channel.unauthorized".equals(event) || "ms.channel.timeOut".equals(event)) {
            throw new Denied();
        }
    }

    private static byte[] readBody(InputStream in) throws IOException {
        int second = need(in);
        long len = second & 127;
        int extra = len == 126 ? 2 : len == 127 ? 8 : 0;
        if (extra > 0) len = 0;
        for (int i = 0; i < extra; i++) len = len << 8 | need(in);
        if (len < 0 || len > 1 << 20) throw new IOException("Za duza ramka");
        byte[] mask = new byte[4];
        boolean masked = (second & 128) != 0;
        if (masked) for (int i = 0; i < 4; i++) mask[i] = (byte) need(in);
        byte[] body = new byte[(int) len];
        for (int pos = 0; pos < body.length; ) {
            int n = in.read(body, pos, body.length - pos);
            if (n < 0) throw new EOFException();
            pos += n;
        }
        for (int i = 0; masked && i < body.length; i++) body[i] ^= mask[i & 3];
        return body;
    }

    private static int need(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private void write(int op, byte[] body) {
        Socket s = socket;
        if (s == null) return;
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x80 | op);
        if (body.length < 126) {
            f.write(0x80 | body.length);
        } else {
            f.write(0x80 | 126);
            f.write(body.length >> 8);
            f.write(body.length);
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        f.write(mask, 0, 4);
        for (int i = 0; i < body.length; i++) f.write(body[i] ^ mask[i & 3]);
        try {
            s.getOutputStream().write(f.toByteArray());
        } catch (IOException e) {
            closeSocket();
        }
    }

    private void report(State state) {
        if (!closed) listener.onState(state);
    }

    private void closeSocket() {
        Socket s = socket;
        socket = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }
}
