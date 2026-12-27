package pl.tymon.pilotmibox;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Zapisane urzadzenia. */
final class Devices {
    enum Type { MIBOX, SAMSUNG, SAMSUNG_IR }

    static final class Device {
        final int id;
        final Type type;
        final String name, host, mac;
        String secret;

        Device(int id, Type type, String name, String host, String mac, String secret) {
            this.id = id;
            this.type = type;
            this.name = name;
            this.host = host;
            this.mac = mac;
            this.secret = secret;
        }
    }

    private final SharedPreferences prefs;
    final List<Device> all = new ArrayList<>();
    Device current;

    Devices(SharedPreferences prefs) {
        this.prefs = prefs;
        for (String s : prefs.getString("ids", "").split(",")) {
            if (s.isEmpty()) continue;
            String k = "d" + s + ".";
            all.add(new Device(Integer.parseInt(s), Type.valueOf(prefs.getString(k + "type", "MIBOX")),
                    prefs.getString(k + "name", ""), prefs.getString(k + "host", ""),
                    prefs.getString(k + "mac", null), prefs.getString(k + "secret", null)));
        }
        if (all.isEmpty() && prefs.contains("host")) { // dane z wersji 1.0
            save(Type.MIBOX, prefs.getString("name", "Mi Box"), prefs.getString("host", ""), null,
                    prefs.getString("pin", null));
            prefs.edit().remove("host").remove("name").remove("pin").apply();
        }
        String cur = prefs.getString("current", "");
        for (Device d : all) if (cur.equals("" + d.id)) current = d;
        if (current == null && !all.isEmpty()) current = all.get(0);
    }

    /** Dodaje urzadzenie albo zastepuje to o tym samym typie i adresie. */
    void save(Type type, String name, String host, String mac, String secret) {
        int id = 0, place = all.size();
        for (int i = 0; i < all.size(); i++) {
            Device d = all.get(i);
            if (d.type == type && d.host.equals(host)) {
                place = i;
                id = d.id;
            }
        }
        if (id == 0) for (Device d : all) id = Math.max(id, d.id);
        if (place == all.size()) id++;
        Device d = new Device(id, type, name, host, mac, secret);
        if (place == all.size()) all.add(d); else all.set(place, d);
        String k = "d" + id + ".";
        prefs.edit().putString(k + "type", type.name()).putString(k + "name", name).putString(k + "host", host)
                .putString(k + "mac", mac).putString(k + "secret", secret).putString("ids", ids()).apply();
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
