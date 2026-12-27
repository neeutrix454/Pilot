package pl.tymon.pilotmibox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Wyszukiwanie telewizorow Samsung, ich opis i budzenie przez siec. */
final class SamsungNet {
    static final class Info {
        final String name, mac;

        Info(String name, String mac) {
            this.name = name;
            this.mac = mac;
        }
    }

    interface Listener { void onHost(String host); }

    private SamsungNet() { }

    /** Zwraca null, jesli pod tym adresem nie ma telewizora Samsung z Wi-Fi. */
    static Info info(Identity identity, String host) {
        for (int port : new int[]{8001, 8002}) {
            try {
                String body = http(identity, host, port, port == 8002, "GET");
                if (!body.contains("Samsung")) continue;
                String name = field(body, "name");
                return new Info(name == null ? "Telewizor Samsung" : name.replace("[TV] ", ""), field(body, "wifiMac"));
            } catch (IOException | GeneralSecurityException ignored) { }
        }
        return null;
    }

    static boolean launch(Identity identity, String host, int port, boolean secure, String appId)
            throws IOException, GeneralSecurityException {
        return http(identity, host, port, secure, "POST", "applications/" + appId).matches("(?s)HTTP/1\\.[01] 20\\d.*");
    }

    private static String http(Identity identity, String host, int port, boolean secure, String method, String... path)
            throws IOException, GeneralSecurityException {
        try (Socket s = open(identity, host, port, secure)) {
            s.setSoTimeout(4000);
            s.getOutputStream().write((method + " /api/v2/" + String.join("", path) + " HTTP/1.1\r\nHost: "
                    + host + ":" + port + "\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            InputStream in = s.getInputStream();
            try {
                for (int n; all.size() < 65536 && (n = in.read(buffer)) > 0; ) all.write(buffer, 0, n);
            } catch (SocketTimeoutException e) {
                if (all.size() == 0) throw e; // niektore telewizory nie zamykaja polaczenia
            }
            return new String(all.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Port 8002 jest szyfrowany, starszy 8001 nie. */
    static Socket open(Identity identity, String host, int port, boolean secure) throws IOException, GeneralSecurityException {
        if (secure) return identity.connect(host, port, null);
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), 3000);
        } catch (IOException e) {
            s.close();
            throw e;
        }
        return s;
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1).replaceAll("\\\\(.)", "$1") : null;
    }

    /** Rozsyla zapytanie SSDP; kazdy odpowiadajacy adres trafia do sluchacza raz. */
    static final class Search {
        private final Listener listener;
        private volatile boolean stopped;

        Search(Listener listener) { this.listener = listener; }

        void start() { new Thread(this::run, "ssdp").start(); }
        void stop() { stopped = true; }

        private void run() {
            Set<String> seen = new HashSet<>();
            while (!stopped) {
                try (DatagramSocket s = new DatagramSocket()) {
                    s.setSoTimeout(1000);
                    InetAddress group = InetAddress.getByName("239.255.255.250");
                    for (String target : new String[]{"urn:samsung.com:device:RemoteControlReceiver:1",
                            "urn:dial-multiscreen-org:service:dial:1"}) {
                        byte[] q = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n"
                                + "MX: 2\r\nST: " + target + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                        s.send(new DatagramPacket(q, q.length, group, 1900));
                    }
                    long end = System.nanoTime() + 5_000_000_000L;
                    while (!stopped && System.nanoTime() < end) {
                        DatagramPacket p = new DatagramPacket(new byte[2048], 2048);
                        try {
                            s.receive(p);
                        } catch (SocketTimeoutException e) {
                            continue;
                        }
                        String host = p.getAddress().getHostAddress();
                        if (seen.add(host) && !stopped) listener.onHost(host);
                    }
                } catch (IOException | RuntimeException e) {
                    try { Thread.sleep(3000); } catch (InterruptedException x) { return; }
                }
            }
        }
    }

    static byte[] wakePacket(String mac) {
        String hex = mac.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() != 12) return null;
        byte[] p = new byte[102];
        for (int i = 0; i < 6; i++) p[i] = (byte) 0xFF;
        for (int i = 6; i < p.length; i++) {
            int k = i % 6 * 2;
            p[i] = (byte) Integer.parseInt(hex.substring(k, k + 2), 16);
        }
        return p;
    }

    static void wake(String mac, String host) {
        byte[] p = mac == null ? null : wakePacket(mac);
        if (p == null) return;
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            String subnet = host.replaceAll("\\.\\d+$", ".255");
            for (String target : new String[]{"255.255.255.255", subnet, host}) {
                try {
                    s.send(new DatagramPacket(p, p.length, InetAddress.getByName(target), 9));
                } catch (IOException ignored) { }
            }
        } catch (IOException ignored) { }
    }
}
