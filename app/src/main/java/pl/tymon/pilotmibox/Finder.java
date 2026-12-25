package pl.tymon.pilotmibox;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;

/** Szuka w sieci Wi-Fi urzadzen z usluga pilota Android TV. */
@SuppressWarnings("deprecation")
final class Finder {
    interface Listener { void onFound(String name, String host); }

    private final NsdManager nsd;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private NsdManager.DiscoveryListener discovery;
    private boolean resolving;

    Finder(Context context, Listener listener) {
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        this.listener = listener;
    }

    void start() {
        if (discovery != null || nsd == null) return;
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onServiceFound(NsdServiceInfo info) {
                main.post(() -> { queue.add(info); resolveNext(); });
            }
            @Override public void onServiceLost(NsdServiceInfo info) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onStartDiscoveryFailed(String type, int error) { main.post(() -> discovery = null); }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
        };
        try {
            nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            discovery = null; // brak zgody lub Wi-Fi: zostaje reczne wpisanie IP
        }
    }

    void stop() {
        NsdManager.DiscoveryListener d = discovery;
        discovery = null;
        queue.clear();
        if (d != null) try { nsd.stopServiceDiscovery(d); } catch (RuntimeException ignored) { }
    }

    /** System potrafi sprawdzac adres tylko jednego urzadzenia naraz. */
    private void resolveNext() {
        if (resolving || queue.isEmpty()) return;
        resolving = true;
        try {
            nsd.resolveService(queue.poll(), new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int error) { main.post(Finder.this::done); }
                @Override public void onServiceResolved(NsdServiceInfo info) {
                    String host = address(info);
                    main.post(() -> {
                        if (discovery != null && host != null) listener.onFound(info.getServiceName(), host);
                        done();
                    });
                }
            });
        } catch (RuntimeException e) {
            done();
        }
    }

    private void done() {
        resolving = false;
        resolveNext();
    }

    private static String address(NsdServiceInfo info) {
        List<InetAddress> all = Build.VERSION.SDK_INT >= 34
                ? info.getHostAddresses() : Collections.singletonList(info.getHost());
        String other = null;
        for (InetAddress a : all) {
            if (a instanceof Inet4Address) return a.getHostAddress();
            if (a != null) other = a.getHostAddress();
        }
        return other;
    }
}
