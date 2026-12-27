package pl.tymon.pilotmibox;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Zapisane urzadzenia. */
final class Devices {
    static final class Device {
        final int id;
        final String name, host;
        String secret;

        Device(int id, String name, String host, String secret) {
            this.id = id;
            this.name = name;
            this.host = host;
            this.secret = secret;
        }
    }

    private final SharedPreferences prefs;
    final List<Device> all = new ArrayList<>();
    Device current;

    Devices(SharedPreferences prefs) {
        this.prefs = prefs;
        List<Device> old = new ArrayList<>();
        for (String s : prefs.getString("ids", "").split(",")) {
            if (s.isEmpty()) continue;
            String k = "d" + s + ".";
            Device d = new Device(Integer.parseInt(s), prefs.getString(k + "name", ""),
                    prefs.getString(k + "host", ""), prefs.getString(k + "secret", null));
            all.add(d);
            // Samsungi z wersji 2.0 obsluguje teraz SmartThings.
            if (!"MIBOX".equals(prefs.getString(k + "type", "MIBOX"))) old.add(d);
        }
        for (Device d : old) remove(d);
        if (all.isEmpty() && prefs.contains("host")) { // dane z wersji 1.0
            save(prefs.getString("name", "Mi Box"), prefs.getString("host", ""), prefs.getString("pin", null));
            prefs.edit().remove("host").remove("name").remove("pin").apply();
        }
        String cur = prefs.getString("current", "");
        for (Device d : all) if (cur.equals("" + d.id)) current = d;
        if (current == null && !all.isEmpty()) current = all.get(0);
    }

    /** Dodaje urzadzenie albo zastepuje to o tym samym adresie. */
    void save(String name, String host, String secret) {
        int id = 0, place = all.size();
        for (int i = 0; i < all.size(); i++) {
            Device d = all.get(i);
            if (d.host.equals(host)) {
                place = i;
                id = d.id;
            }
        }
        if (id == 0) for (Device d : all) id = Math.max(id, d.id);
        if (place == all.size()) id++;
        Device d = new Device(id, name, host, secret);
        if (place == all.size()) all.add(d); else all.set(place, d);
        String k = "d" + id + ".";
        prefs.edit().putString(k + "name", name).putString(k + "host", host)
                .putString(k + "secret", secret).putString("ids", ids()).apply();
        select(d);
    }

    void select(Device d) {
        current = d;
        prefs.edit().putString("current", d == null ? "" : "" + d.id).apply();
    }

    void secret(Device d, String secret) {
        if (!all.contains(d)) return;
        d.secret = secret;
        prefs.edit().putString("d" + d.id + ".secret", secret).apply();
    }

    void remove(Device d) {
        all.remove(d);
        SharedPreferences.Editor e = prefs.edit().putString("ids", ids());
        for (String f : new String[]{"type", "name", "host", "mac", "secret"}) e.remove("d" + d.id + "." + f);
        e.apply();
        if (current == d) select(all.isEmpty() ? null : all.get(0));
    }

    boolean hasHost(String host) {
        for (Device d : all) if (d.host.equals(host)) return true;
        return false;
    }

    private String ids() {
        StringBuilder s = new StringBuilder();
        for (Device d : all) s.append(s.length() == 0 ? "" : ",").append(d.id);
        return s.toString();
    }
}
