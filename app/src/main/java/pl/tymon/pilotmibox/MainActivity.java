package pl.tymon.pilotmibox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.security.GeneralSecurityException;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int BG = 0xFF14171C, SURFACE = 0xFF262C36, ACCENT = 0xFF5CC8B0,
            TEXT = 0xFFF2F4F7, MUTED = 0xFFA9B2C0, RED = 0xFFE5636B;

    /** TAP - raz, REPEAT - powtarza przy trzymaniu, HOLD - dlugie nacisniecie na telewizorze. */
    private enum Mode { TAP, REPEAT, HOLD }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> found = new HashSet<>();
    private SharedPreferences prefs;
    private Identity identity;
    private Devices devices;
    private Remote remote;
    private Finder miFinder, samsungFinder;
    private SamsungNet.Search search;
    private LinearLayout content, list;
    private TextView status, fix;
    private boolean started, onRemote, asked;
    private int pairingRun;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("pilot", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        FrameLayout center = new FrameLayout(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(20));
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(440));
        center.addView(content, new FrameLayout.LayoutParams(width, -2, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        // Android 15+ rysuje aplikacje pod paskami systemowymi, wiec zostawiamy na nie miejsce.
        scroll.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });
        setContentView(scroll);

        try {
            identity = loadIdentity();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        devices = new Devices(prefs);
        if (devices.current != null) showRemote(); else showDevices();
    }

    private Identity loadIdentity() throws GeneralSecurityException {
        String key = prefs.getString("key", null), cert = prefs.getString("cert", null);
        if (key != null && cert != null) {
            return new Identity(Base64.decode(key, Base64.NO_WRAP), Base64.decode(cert, Base64.NO_WRAP));
        }
        Identity created = Identity.create();
        prefs.edit().putString("key", Base64.encodeToString(created.keyDer, Base64.NO_WRAP))
                .putString("cert", Base64.encodeToString(created.certDer, Base64.NO_WRAP)).apply();
        return created;
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        resumeNetwork();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        stopNetwork();
    }

    @Override protected void onDestroy() {
        pairingRun++;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------- Siec ----------

    private boolean allowed() {
        return Build.VERSION.SDK_INT < 37
                || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED;
    }

    private void resumeNetwork() {
        if (!started) return;
        boolean infrared = onRemote && devices.current.type == Devices.Type.SAMSUNG_IR;
        if (!infrared && !allowed()) {
            if (!asked) {
                asked = true;
                requestPermissions(new String[]{LOCAL_NETWORK}, 1);
            } else {
                showProblem("Bez zgody na dostęp do sieci lokalnej pilot nie połączy się przez Wi-Fi.",
                        "Otwórz ustawienia zgody", () -> startActivity(new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null))));
            }
            return;
        }
        if (onRemote) connect(); else find();
    }

    private void stopNetwork() {
        if (miFinder != null) {
            miFinder.stop();
            samsungFinder.stop();
            search.stop();
            miFinder = null;
        }
        if (remote != null) { remote.close(); remote = null; }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        resumeNetwork();
    }

    private void find() {
        if (miFinder != null) return;
        status.setText("Szukam urządzeń w sieci Wi-Fi…");
        fix.setVisibility(View.GONE);
        miFinder = new Finder(this, "_androidtvremote2._tcp", (name, host) ->
                addFound(name, "Mi Box / Android TV · " + host, host, () -> pair(name, host)));
        samsungFinder = new Finder(this, "_samsungmsf._tcp", (name, host) -> checkSamsung(host));
        search = new SamsungNet.Search(this::checkSamsung);
        miFinder.start();
        samsungFinder.start();
        search.start();
    }

    /** Odpowiadaja rozne urzadzenia, wiec upewniamy sie, ze to telewizor Samsung. */
    private void checkSamsung(String host) {
        new Thread(() -> {
            SamsungNet.Info info = SamsungNet.info(identity, host);
            if (info != null) main.post(() -> addFound(info.name, "Samsung · " + host, host,
                    () -> addDevice(Devices.Type.SAMSUNG, info.name, host, info.mac)));
        }, "sprawdzanie").start();
    }

    private void addFound(String name, String detail, String host, Runnable onClick) {
        if (onRemote || devices.hasHost(host) || !found.add(host)) return;
        list.addView(row(name, detail, onClick), gap(8));
        status.setText("Wybierz urządzenie, aby je dodać:");
    }

    private void addDevice(Devices.Type type, String name, String host, String mac) {
        pairingRun++;
        devices.save(type, name, host, mac, null);
        openRemote();
    }

    private void openRemote() {
        stopNetwork();
        showRemote();
        resumeNetwork();
    }

    private void connect() {
        if (remote != null) return;
        fix.setVisibility(View.GONE);
        Devices.Device device = devices.current;
        Remote[] self = new Remote[1];
        Remote.Listener listener = new Remote.Listener() {
            @Override public void onState(Remote.State state) {
                main.post(() -> { if (remote == self[0]) showState(state); });
            }
            @Override public void onSecret(String secret) {
                main.post(() -> devices.secret(device, secret));
            }
        };
        switch (device.type) {
            case SAMSUNG:
                self[0] = new SamsungClient(identity, device.host, device.mac, device.secret, listener);
                break;
            case SAMSUNG_IR:
                self[0] = new SamsungIr(this, listener);
                break;
            default:
                self[0] = new RemoteClient(identity, device.host, 6466, device.secret, listener);
        }
        remote = self[0];
        remote.start();
    }

    private void showState(Remote.State state) {
        Devices.Device d = devices.current;
        switch (state) {
            case CONNECTING:
                status.setText("Łączę…");
                break;
            case WAITING:
                status.setText("Wybierz „Zezwól” na ekranie telewizora.");
                break;
            case READY:
                status.setText(d.type == Devices.Type.SAMSUNG_IR ? "Skieruj górę telefonu na telewizor." : "Połączono");
                fix.setVisibility(View.GONE);
                break;
            case OFFLINE:
                status.setText(d.type == Devices.Type.SAMSUNG_IR ? "Ten telefon nie wysłał sygnału podczerwieni."
                        : d.type == Devices.Type.SAMSUNG
                        ? "Brak połączenia. Jeśli telewizor jest wyłączony, naciśnij przycisk zasilania."
                        : "Brak połączenia. Sprawdź, czy Mi Box jest włączony i w tej samej sieci Wi-Fi.");
                break;
            case NEEDS_PAIRING:
                if (d.type == Devices.Type.SAMSUNG) {
                    showProblem("Telewizor nie dał zgody. Sprawdź w jego ustawieniach Menedżer połączeń urządzeń, "
                            + "czy „Pilot” nie jest zablokowany.", "Połącz ponownie", () -> {
                        stopNetwork();
                        resumeNetwork();
                    });
                } else {
                    showProblem("Mi Box nie przyjął połączenia. Sparuj go ponownie.", "Sparuj ponownie",
                            () -> pair(d.name, d.host));
                }
                break;
        }
    }

    private void showProblem(String message, String action, Runnable onClick) {
        status.setText(message);
        fix.setText(action);
        fix.setOnClickListener(v -> onClick.run());
        fix.setVisibility(View.VISIBLE);
    }

    private void send(int key, int direction) {
        if (remote != null) remote.key(key, direction);
    }

    // ---------- Parowanie ----------

    private void pair(String name, String host) {
        if (!allowed()) {
            resumeNetwork();
            return;
        }
        int run = ++pairingRun;
        status.setText("Łączę z: " + name + "…");
        String phone = Build.MODEL == null ? "Telefon" : Build.MODEL;
        new Thread(() -> {
            PairingClient client = null;
            try {
                client = new PairingClient(identity, host, 6467);
                client.start(phone);
                PairingClient ready = client;
                main.post(() -> {
                    if (run != pairingRun) closeLater(ready); else askCode(ready, name, host, run);
                });
            } catch (Exception e) {
                if (client != null) client.close();
                main.post(() -> {
                    if (run == pairingRun) {
                        status.setText("Nie udało się rozpocząć parowania. Sprawdź adres i czy Mi Box jest włączony.");
                    }
                });
            }
        }, "parowanie").start();
    }

    private void askCode(PairingClient client, String name, String host, int run) {
        EditText input = field("np. 4F2A9C");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Wpisz kod z telewizora")
                .setView(padded(input))
                .setPositiveButton("Sparuj", null)
                .setNegativeButton("Anuluj", (d, w) -> d.cancel())
                .setOnCancelListener(d -> {
                    pairingRun++;
                    closeLater(client);
                    status.setText("Parowanie anulowane.");
                })
                .create();
        dialog.setCanceledOnTouchOutside(false);
        showWithKeyboard(dialog, input);
        View ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> {
            String code = input.getText().toString().trim();
            ok.setEnabled(false);
            new Thread(() -> {
                try {
                    client.finish(code);
                    client.close();
                    main.post(() -> {
                        if (run != pairingRun) return;
                        dialog.dismiss();
                        devices.save(Devices.Type.MIBOX, name, host, null, null);
                        openRemote();
                    });
                } catch (PairingClient.WrongCode e) {
                    main.post(() -> {
                        ok.setEnabled(true);
                        input.setError("Kod się nie zgadza. Sprawdź i wpisz ponownie.");
                    });
                } catch (Exception e) {
                    client.close();
                    main.post(() -> {
                        if (run != pairingRun) return;
                        dialog.dismiss();
                        status.setText("Parowanie przerwane. Wybierz urządzenie jeszcze raz.");
                    });
                }
            }, "kod").start();
        });
    }

    private static void closeLater(PairingClient client) {
        new Thread(client::close).start();
    }

    // ---------- Ekran wyboru urzadzenia ----------

    private void showDevices() {
        stopNetwork();
        onRemote = false;
        found.clear();
        content.removeAllViews();
        content.addView(label("Pilot TV", 26, TEXT, true), gap(12));
        addStatus();
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list, gap(8));
        content.addView(row("Wpisz adres IP", "Gdy urządzenie nie pojawia się na liście", this::askAddress), gap(16));
        if (SamsungIr.available(this)) {
            content.addView(row("Samsung na podczerwień", "Także starsze telewizory bez Wi-Fi",
                    () -> addDevice(Devices.Type.SAMSUNG_IR, "Samsung IR", "ir", null)), gap(8));
        }
        if (devices.all.isEmpty()) return;
        content.addView(label("Twoje urządzenia", 18, TEXT, true), gap(28));
        for (Devices.Device d : devices.all) {
            LinearLayout line = line();
            line.addView(row(d.name, d.type == Devices.Type.MIBOX ? "Mi Box / Android TV"
                    : d.type == Devices.Type.SAMSUNG ? "Samsung · Wi-Fi" : "Samsung · podczerwień", () -> {
                pairingRun++;
                devices.select(d);
                openRemote();
            }), new LinearLayout.LayoutParams(0, -2, 1));
            line.addView(action("Usuń", () -> new AlertDialog.Builder(this)
                    .setTitle("Usunąć „" + d.name + "”?")
                    .setPositiveButton("Usuń", (x, w) -> {
                        devices.remove(d);
                        showDevices();
                        resumeNetwork();
                    })
                    .setNegativeButton("Anuluj", null)
                    .show()));
            content.addView(line, gap(8));
        }
    }

    private void askAddress() {
        EditText input = field("np. 192.168.1.50");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Adres IP urządzenia")
                .setMessage("Znajdziesz go w ustawieniach sieci na Mi Boxie lub telewizorze.")
                .setView(padded(input))
                .setPositiveButton("Połącz", (d, w) -> {
                    String host = input.getText().toString().trim();
                    if (!host.isEmpty()) addByAddress(host);
                })
                .setNegativeButton("Anuluj", null)
                .create();
        showWithKeyboard(dialog, input);
    }

    private void addByAddress(String host) {
        if (!allowed()) {
            resumeNetwork();
            return;
        }
        int run = ++pairingRun;
        status.setText("Sprawdzam " + host + "…");
        new Thread(() -> {
            SamsungNet.Info info = SamsungNet.info(identity, host);
            main.post(() -> {
                if (run != pairingRun) return;
                if (info != null) addDevice(Devices.Type.SAMSUNG, info.name, host, info.mac);
                else pair("Mi Box", host);
            });
        }, "adres").start();
    }

    // ---------- Ekran pilota ----------

    private void showRemote() {
        onRemote = true;
        content.removeAllViews();

        Devices.Type type = devices.current.type;
        boolean samsung = type != Devices.Type.MIBOX, wifi = type != Devices.Type.SAMSUNG_IR;

        LinearLayout top = line(), chips = line();
        for (Devices.Device d : devices.all) {
            boolean active = d == devices.current;
            TextView chip = label(d.name, 15, active ? BG : TEXT, true);
            chip.setMaxLines(1);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(dp(48));
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setBackground(shape(active ? ACCENT : SURFACE, 24));
            chip.setSelected(active);
            chip.setOnClickListener(v -> {
                if (d == devices.current) return;
                devices.select(d);
                openRemote();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = dp(8);
            chips.addView(chip, p);
        }
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(chips);
        top.addView(strip, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(action("Urządzenia", () -> { showDevices(); resumeNetwork(); }));
        content.addView(top);
        addStatus();

        View power = key(R.drawable.ic_power, "Zasilanie", KeyEvent.KEYCODE_POWER,
                samsung ? Mode.TAP : Mode.HOLD, SURFACE);
        ((ImageView) power).setColorFilter(RED);
        View keyboard = wifi ? icon(R.drawable.ic_keyboard, "Wpisz tekst", SURFACE, this::askText) : null;
        addRow(12, power, keyboard, samsung
                ? key(R.drawable.ic_source, "Źródło", KeyEvent.KEYCODE_TV_INPUT, Mode.TAP, SURFACE)
                : key(R.drawable.ic_menu, "Menu", KeyEvent.KEYCODE_MENU, Mode.TAP, SURFACE));

        content.addView(pad(), centered(264, 264, 16));

        addRow(16, key(R.drawable.ic_back, "Wstecz", KeyEvent.KEYCODE_BACK, Mode.TAP, SURFACE),
                key(R.drawable.ic_home, "Ekran główny", KeyEvent.KEYCODE_HOME, Mode.HOLD, SURFACE),
                key(R.drawable.ic_mute, "Wycisz", KeyEvent.KEYCODE_VOLUME_MUTE, Mode.TAP, SURFACE));
        addRow(12, key(R.drawable.ic_minus, "Ciszej", KeyEvent.KEYCODE_VOLUME_DOWN, Mode.REPEAT, SURFACE),
                caption("Głośność"),
                key(R.drawable.ic_plus, "Głośniej", KeyEvent.KEYCODE_VOLUME_UP, Mode.REPEAT, SURFACE));
        View rewind = key(R.drawable.ic_rew, "Przewiń w tył", KeyEvent.KEYCODE_MEDIA_REWIND, Mode.REPEAT, SURFACE);
        View forward = key(R.drawable.ic_ff, "Przewiń w przód", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, Mode.REPEAT, SURFACE);
        if (samsung) {
            addRow(12, key(R.drawable.ic_down, "Poprzedni kanał", KeyEvent.KEYCODE_CHANNEL_DOWN, Mode.REPEAT, SURFACE),
                    caption("Kanał"),
                    key(R.drawable.ic_up, "Następny kanał", KeyEvent.KEYCODE_CHANNEL_UP, Mode.REPEAT, SURFACE));
            addRow(12, rewind, key(R.drawable.ic_play, "Odtwórz", KeyEvent.KEYCODE_MEDIA_PLAY, Mode.TAP, SURFACE),
                    key(R.drawable.ic_pause, "Wstrzymaj", KeyEvent.KEYCODE_MEDIA_PAUSE, Mode.TAP, SURFACE), forward);
        } else {
            addRow(12, rewind, key(R.drawable.ic_playpause, "Odtwórz lub wstrzymaj",
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, Mode.TAP, SURFACE), forward);
        }
        if (wifi) {
            addRow(16, app(Remote.App.YOUTUBE), app(Remote.App.NETFLIX));
            addRow(8, app(Remote.App.PRIME), app(Remote.App.DISNEY));
        }
        if (samsung) {
            addRow(16, word("Menu", KeyEvent.KEYCODE_MENU, 15), word("Program", KeyEvent.KEYCODE_GUIDE, 15),
                    word("Info", KeyEvent.KEYCODE_INFO, 15));
            for (int i = 0; i < 3; i++) {
                View[] digits = new View[3];
                for (int k = 0; k < 3; k++) {
                    int n = 3 * i + k + 1;
                    digits[k] = word("" + n, KeyEvent.KEYCODE_0 + n, 20);
                }
                addRow(i == 0 ? 16 : 8, digits);
            }
            addRow(8, caption(""), word("0", KeyEvent.KEYCODE_0, 20), caption(""));
            addRow(16, color("Czerwony", KeyEvent.KEYCODE_PROG_RED, 0xFFD64550),
                    color("Zielony", KeyEvent.KEYCODE_PROG_GREEN, 0xFF3FA45B),
                    color("Żółty", KeyEvent.KEYCODE_PROG_YELLOW, 0xFFE0B83A),
                    color("Niebieski", KeyEvent.KEYCODE_PROG_BLUE, 0xFF3D78D6));
        }
    }

    private View pad() {
        FrameLayout pad = new FrameLayout(this);
        pad.setBackground(shape(SURFACE, 132));
        int[][] keys = {
                {R.drawable.ic_up, KeyEvent.KEYCODE_DPAD_UP, Gravity.TOP | Gravity.CENTER_HORIZONTAL},
                {R.drawable.ic_down, KeyEvent.KEYCODE_DPAD_DOWN, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL},
                {R.drawable.ic_left, KeyEvent.KEYCODE_DPAD_LEFT, Gravity.LEFT | Gravity.CENTER_VERTICAL},
                {R.drawable.ic_right, KeyEvent.KEYCODE_DPAD_RIGHT, Gravity.RIGHT | Gravity.CENTER_VERTICAL}};
        String[] names = {"W górę", "W dół", "W lewo", "W prawo"};
        for (int i = 0; i < keys.length; i++) {
            pad.addView(key(keys[i][0], names[i], keys[i][1], Mode.REPEAT, Color.TRANSPARENT),
                    new FrameLayout.LayoutParams(dp(84), dp(84), keys[i][2]));
        }
        TextView ok = label("OK", 20, BG, true);
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(shape(ACCENT, 44));
        bind(ok, KeyEvent.KEYCODE_DPAD_CENTER, Mode.HOLD);
        pad.addView(ok, new FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER));
        return pad;
    }

    private void askText() {
        // Samsung podmienia cala zawartosc pola, wiec usuwanie znakow nie jest potrzebne.
        boolean samsung = devices.current.type != Devices.Type.MIBOX;
        EditText input = field("Tekst");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Wpisz tekst na telewizorze")
                .setMessage("Najpierw zaznacz pole tekstowe na telewizorze.")
                .setView(padded(input))
                .setPositiveButton("Wyślij", (d, w) -> {
                    if (remote != null) remote.text(input.getText().toString());
                })
                .setNeutralButton(samsung ? null : "Usuń znak", null)
                .setNegativeButton("Zamknij", null)
                .create();
        showWithKeyboard(dialog, input);
        if (!samsung) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener(v -> send(KeyEvent.KEYCODE_DEL, Remote.SHORT));
        }
    }

    /** Przyciski glosnosci telefonu steruja glosnoscia wybranego urzadzenia. */
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (onRemote && isVolume(code)) {
            send(code, Remote.SHORT);
            return true;
        }
        return super.onKeyDown(code, event);
    }

    @Override public boolean onKeyUp(int code, KeyEvent event) {
        return onRemote && isVolume(code) || super.onKeyUp(code, event);
    }

    private static boolean isVolume(int code) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    private void bind(View view, int code, Mode mode) {
        view.setOnClickListener(v -> send(code, Remote.SHORT)); // takze dla TalkBack
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean held;
            private final Runnable hold = new Runnable() {
                @Override public void run() {
                    if (mode == Mode.REPEAT) {
                        send(code, Remote.SHORT);
                        main.postDelayed(this, 120);
                    } else {
                        held = true;
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        send(code, Remote.LONG_START);
                    }
                }
            };

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        held = false;
                        v.setPressed(true);
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (mode == Mode.REPEAT) send(code, Remote.SHORT);
                        if (mode != Mode.TAP) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                            main.postDelayed(hold, mode == Mode.REPEAT ? 400 : 550);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        main.removeCallbacks(hold);
                        v.setPressed(false);
                        if (held) send(code, Remote.LONG_END);
                        else if (mode != Mode.REPEAT && e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
                        held = false;
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    // ---------- Elementy interfejsu ----------

    private void addStatus() {
        status = label("", 15, MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status, gap(2));
        fix = label("", 16, BG, true);
        fix.setGravity(Gravity.CENTER);
        fix.setMinHeight(dp(48));
        fix.setBackground(shape(ACCENT, 24));
        fix.setVisibility(View.GONE);
        content.addView(fix, gap(10));
    }

    private View key(int icon, String name, int code, Mode mode, int color) {
        View v = icon(icon, name, color, null);
        bind(v, code, mode);
        return v;
    }

    private View icon(int icon, String name, int color, Runnable onClick) {
        ImageView v = new ImageView(this);
        v.setImageResource(icon);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(name);
        v.setBackground(shape(color, 42));
        if (onClick != null) v.setOnClickListener(x -> onClick.run());
        return v;
    }

    /** Uklada przyciski w rownych kolumnach; null pomija przycisk. */
    private void addRow(int top, View... keys) {
        LinearLayout row = line();
        for (View key : keys) {
            if (key == null) continue;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(56), 1);
            p.setMargins(dp(5), 0, dp(5), 0);
            row.addView(key, p);
        }
        content.addView(row, gap(top));
    }

    private View app(Remote.App app) {
        TextView v = button(app.label, 15, SURFACE);
        v.setOnClickListener(x -> {
            if (remote != null) remote.openApp(app);
        });
        return v;
    }

    private View word(String text, int code, int size) {
        TextView v = button(text, size, SURFACE);
        bind(v, code, Mode.TAP);
        return v;
    }

    private View color(String name, int code, int color) {
        TextView v = button("", 15, color);
        v.setContentDescription(name);
        bind(v, code, Mode.TAP);
        return v;
    }

    private TextView button(String text, int size, int color) {
        TextView v = label(text, size, TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(shape(color, 16));
        return v;
    }

    private View caption(String text) {
        TextView v = label(text, 14, MUTED, false);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private TextView action(String text, Runnable onClick) {
        TextView v = label(text, 15, ACCENT, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(48));
        v.setPadding(dp(12), 0, dp(12), 0);
        v.setBackground(shape(Color.TRANSPARENT, 24));
        v.setOnClickListener(x -> onClick.run());
        return v;
    }

    private View row(String title, String detail, Runnable onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(14));
        box.setBackground(shape(SURFACE, 16));
        box.addView(label(title, 17, TEXT, true));
        box.addView(label(detail, 14, MUTED, false));
        box.setOnClickListener(v -> onClick.run());
        return box;
    }

    private LinearLayout line() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        return e;
    }

    private View padded(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(v);
        return f;
    }

    private void showWithKeyboard(AlertDialog dialog, EditText input) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dialog.show();
        input.requestFocus();
    }

    private Drawable shape(int color, int radius) {
        GradientDrawable fill = new GradientDrawable(), mask = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(dp(radius));
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(radius));
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), fill, mask);
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        return p;
    }

    private LinearLayout.LayoutParams centered(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(w), dp(h));
        p.gravity = Gravity.CENTER_HORIZONTAL;
        p.topMargin = dp(top);
        return p;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
