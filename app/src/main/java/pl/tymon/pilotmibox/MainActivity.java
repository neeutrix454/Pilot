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
    private RemoteClient remote;
    private Finder finder;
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
        if (prefs.contains("host")) showRemote(); else showDevices();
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
        if (!allowed()) {
            if (!asked) {
                asked = true;
                requestPermissions(new String[]{LOCAL_NETWORK}, 1);
            } else {
                showProblem("Bez zgody na dostęp do sieci lokalnej pilot nie połączy się z Mi Boxem.",
                        "Otwórz ustawienia zgody", () -> startActivity(new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null))));
            }
            return;
        }
        if (onRemote) connect(); else search();
    }

    private void stopNetwork() {
        if (finder != null) { finder.stop(); finder = null; }
        if (remote != null) { remote.close(); remote = null; }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        resumeNetwork();
    }

    private void search() {
        if (finder != null) return;
        status.setText("Szukam urządzeń w sieci Wi-Fi…");
        fix.setVisibility(View.GONE);
        finder = new Finder(this, (name, host) -> {
            if (onRemote || !found.add(host)) return;
            list.addView(row(name, host, () -> pair(name, host)), gap(8));
            status.setText("Wybierz swój Mi Box:");
        });
        finder.start();
    }

    private void connect() {
        if (remote != null) return;
        fix.setVisibility(View.GONE);
        RemoteClient[] self = new RemoteClient[1];
        self[0] = new RemoteClient(identity, prefs.getString("host", ""), 6466, prefs.getString("pin", null),
                new RemoteClient.Listener() {
                    @Override public void onState(RemoteClient.State state) {
                        main.post(() -> { if (remote == self[0]) showState(state); });
                    }
                    @Override public void onPin(String pin) {
                        main.post(() -> { if (remote == self[0]) prefs.edit().putString("pin", pin).apply(); });
                    }
                });
        remote = self[0];
        remote.start();
    }

    private void showState(RemoteClient.State state) {
        switch (state) {
            case CONNECTING:
                status.setText("Łączę…");
                break;
            case READY:
                status.setText("Połączono");
                fix.setVisibility(View.GONE);
                break;
            case OFFLINE:
                status.setText("Brak połączenia. Sprawdź, czy Mi Box jest włączony i w tej samej sieci Wi-Fi.");
                break;
            case NEEDS_PAIRING:
                showProblem("Mi Box nie przyjął połączenia. Sparuj go ponownie.", "Sparuj ponownie",
                        () -> pair(prefs.getString("name", "Mi Box"), prefs.getString("host", "")));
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
                        stopNetwork();
                        prefs.edit().putString("host", host).putString("name", name).remove("pin").apply();
                        showRemote();
                        resumeNetwork();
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
        content.addView(label("Pilot Mi Box", 26, TEXT, true), gap(12));
        addStatus();
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list, gap(8));
        content.addView(row("Wpisz adres IP", "Gdy Mi Box nie pojawia się na liście", this::askAddress), gap(24));
        if (prefs.contains("host")) {
            content.addView(row("Wróć do pilota", prefs.getString("name", "Mi Box"), () -> {
                pairingRun++;
                stopNetwork();
                showRemote();
                resumeNetwork();
            }), gap(8));
        }
    }

    private void askAddress() {
        EditText input = field("np. 192.168.1.50");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Adres IP Mi Boxa")
                .setMessage("Na Mi Boxie: Ustawienia → Sieć i internet → nazwa Twojej sieci.")
                .setView(padded(input))
                .setPositiveButton("Połącz", (d, w) -> {
                    String host = input.getText().toString().trim();
                    if (!host.isEmpty()) pair("Mi Box", host);
                })
                .setNegativeButton("Anuluj", null)
                .create();
        showWithKeyboard(dialog, input);
    }

    // ---------- Ekran pilota ----------

    private void showRemote() {
        onRemote = true;
        content.removeAllViews();

        LinearLayout top = line();
        TextView name = label(prefs.getString("name", "Mi Box"), 20, TEXT, true);
        name.setMaxLines(1);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView change = label("Zmień", 15, ACCENT, true);
        change.setGravity(Gravity.CENTER);
        change.setMinHeight(dp(48));
        change.setPadding(dp(12), 0, dp(12), 0);
        change.setBackground(shape(Color.TRANSPARENT, 24));
        change.setOnClickListener(v -> { showDevices(); resumeNetwork(); });
        top.addView(change);
        content.addView(top);
        addStatus();

        LinearLayout first = line();
        View power = key(R.drawable.ic_power, "Zasilanie", KeyEvent.KEYCODE_POWER, Mode.HOLD, SURFACE);
        ((ImageView) power).setColorFilter(RED);
        addKey(first, power);
        addKey(first, icon(R.drawable.ic_keyboard, "Wpisz tekst", SURFACE, this::askText));
        addKey(first, key(R.drawable.ic_menu, "Menu", KeyEvent.KEYCODE_MENU, Mode.TAP, SURFACE));
        content.addView(first, gap(12));

        content.addView(pad(), centered(264, 264, 16));

        LinearLayout nav = line();
        addKey(nav, key(R.drawable.ic_back, "Wstecz", KeyEvent.KEYCODE_BACK, Mode.TAP, SURFACE));
        addKey(nav, key(R.drawable.ic_home, "Ekran główny", KeyEvent.KEYCODE_HOME, Mode.HOLD, SURFACE));
        addKey(nav, key(R.drawable.ic_mute, "Wycisz", KeyEvent.KEYCODE_VOLUME_MUTE, Mode.TAP, SURFACE));
        content.addView(nav, gap(16));

        LinearLayout volume = line();
        addKey(volume, key(R.drawable.ic_minus, "Ciszej", KeyEvent.KEYCODE_VOLUME_DOWN, Mode.REPEAT, SURFACE));
        TextView caption = label("Głośność", 14, MUTED, false);
        caption.setGravity(Gravity.CENTER);
        volume.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
        addKey(volume, key(R.drawable.ic_plus, "Głośniej", KeyEvent.KEYCODE_VOLUME_UP, Mode.REPEAT, SURFACE));
        content.addView(volume, gap(12));

        LinearLayout media = line();
        addKey(media, key(R.drawable.ic_rew, "Przewiń w tył", KeyEvent.KEYCODE_MEDIA_REWIND, Mode.REPEAT, SURFACE));
        addKey(media, key(R.drawable.ic_playpause, "Odtwórz lub wstrzymaj", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, Mode.TAP, SURFACE));
        addKey(media, key(R.drawable.ic_ff, "Przewiń w przód", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, Mode.REPEAT, SURFACE));
        content.addView(media, gap(12));

        LinearLayout apps1 = line(), apps2 = line();
        addApp(apps1, "YouTube", "https://www.youtube.com");
        addApp(apps1, "Netflix", "https://www.netflix.com/title");
        addApp(apps2, "Prime Video", "https://app.primevideo.com");
        addApp(apps2, "Disney+", "https://www.disneyplus.com");
        content.addView(apps1, gap(16));
        content.addView(apps2, gap(8));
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
        EditText input = field("Tekst");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Wpisz tekst na telewizorze")
                .setMessage("Najpierw zaznacz pole tekstowe na telewizorze.")
                .setView(padded(input))
                .setPositiveButton("Wyślij", (d, w) -> {
                    if (remote != null) remote.text(input.getText().toString());
                })
                .setNeutralButton("Usuń znak", null)
                .setNegativeButton("Zamknij", null)
                .create();
        showWithKeyboard(dialog, input);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> send(KeyEvent.KEYCODE_DEL, RemoteClient.SHORT));
    }

    /** Przyciski glosnosci telefonu steruja glosnoscia Mi Boxa. */
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (onRemote && isVolume(code)) {
            send(code, RemoteClient.SHORT);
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
        view.setOnClickListener(v -> send(code, RemoteClient.SHORT)); // takze dla TalkBack
        view.setOnTouchListener(new View.OnTouchListener() {
            private boolean held;
            private final Runnable hold = new Runnable() {
                @Override public void run() {
                    if (mode == Mode.REPEAT) {
                        send(code, RemoteClient.SHORT);
                        main.postDelayed(this, 120);
                    } else {
                        held = true;
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        send(code, RemoteClient.LONG_START);
                    }
                }
            };

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        held = false;
                        v.setPressed(true);
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (mode == Mode.REPEAT) send(code, RemoteClient.SHORT);
                        if (mode != Mode.TAP) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                            main.postDelayed(hold, mode == Mode.REPEAT ? 400 : 550);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        main.removeCallbacks(hold);
                        v.setPressed(false);
                        if (held) send(code, RemoteClient.LONG_END);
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

    private void addKey(LinearLayout row, View key) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(60), 1);
        p.setMargins(dp(5), 0, dp(5), 0);
        row.addView(key, p);
    }

    private void addApp(LinearLayout row, String name, String link) {
        TextView v = label(name, 15, TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(shape(SURFACE, 16));
        v.setOnClickListener(x -> {
            if (remote != null) remote.openLink(link);
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(52), 1);
        p.setMargins(dp(5), 0, dp(5), 0);
        row.addView(v, p);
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
