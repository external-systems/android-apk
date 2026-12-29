package systems.external.wifi;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Picks the phone's Wi-Fi network, for a kiosk that does not show Android's
 * Settings: a list of the networks in range, a password question, the result.
 * It opens no other app or screen, so there is no way from here into the
 * rest of the phone.
 *
 * <p>Android lets an app save and join networks for the whole phone only when
 * the app targets Android 9 (SDK 28) or older: hence the deprecated calls and
 * the target in flake-parts/apk.nix. Do not raise it.
 */
@SuppressWarnings("deprecation")
public final class WifiActivity extends Activity {
    private static final int REQUEST_LOCATION = 1;
    private static final long SCAN_EVERY_MS = 31_000; // Android allows 4 scans in 2 minutes
    private static final long JOIN_TIMEOUT_MS = 25_000;
    private static final long PROBLEM_MS = 12_000;

    private static final int BLUE = Color.rgb(7, 118, 248);
    private static final int GREEN = Color.rgb(24, 128, 56);
    private static final int RED = Color.rgb(197, 34, 31);
    private static final int GREY = Color.rgb(95, 99, 104);

    /** How a network is protected, as far as this app can join it. */
    private enum Security { OPEN, PASSWORD, WPA3, UNSUPPORTED }

    /** One name in the list: the strongest access point with it. */
    private static final class Spot {
        final String ssid;
        final Security security;
        final int level;

        Spot(String ssid, Security security, int level) {
            this.ssid = ssid;
            this.security = security;
            this.level = level;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WifiManager wifi;
    private ConnectivityManager connectivity;
    private TextView status;
    private TextView hint;
    private Button turnOn;
    private LinearLayout list;

    // The network being joined; null when none is.
    private String joining;
    private Security joiningSecurity;
    private int joiningId = -1;
    private boolean joiningIsNew;
    // What went wrong last, for a moment.
    private String problem;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (WifiManager.SUPPLICANT_STATE_CHANGED_ACTION.equals(intent.getAction())
                    && intent.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, 0)
                            == WifiManager.ERROR_AUTHENTICATING
                    && joining != null) {
                wrongPassword();
            }
            show();
        }
    };

    private final Runnable scan = new Runnable() {
        @Override
        public void run() {
            if (wifi.isWifiEnabled()) {
                wifi.startScan();
            }
            show();
            handler.postDelayed(this, SCAN_EVERY_MS);
        }
    };

    /** The state "has internet" comes without a broadcast. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            show();
            handler.postDelayed(this, 2_000);
        }
    };

    /** Back to what the phone is connected to now. */
    private final Runnable problemRead = new Runnable() {
        @Override
        public void run() {
            problem = null;
            show();
        }
    };

    private final Runnable joinTimeout = new Runnable() {
        @Override
        public void run() {
            if (joining != null) {
                failed("Could not connect to " + joining + ". Move closer and try again.");
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        connectivity = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(20), dp(20), dp(12));
        page.setBackgroundColor(Color.WHITE);

        TextView title = text("Wi-Fi", 28, Color.BLACK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title);

        status = text("", 18, GREY);
        status.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams card = row();
        card.topMargin = dp(12);
        page.addView(status, card);

        turnOn = new Button(this);
        turnOn.setAllCaps(false);
        turnOn.setText("Turn on Wi-Fi");
        turnOn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                wifi.setWifiEnabled(true);
            }
        });
        page.addView(turnOn, row());

        hint = text("", 15, GREY);
        hint.setPadding(0, dp(16), 0, dp(4));
        page.addView(hint);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        Button other = new Button(this);
        other.setAllCaps(false);
        other.setText("Other network\u2026");
        other.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                askNetwork();
            }
        });
        page.addView(other, row());
        setContentView(page);
        // Dark clock and battery on the white page.
        page.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        if (!mayScan()) {
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        filter.addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION);
        registerReceiver(changes, filter);
        handler.post(scan);
        handler.post(tick);
    }

    @Override
    protected void onStop() {
        unregisterReceiver(changes);
        handler.removeCallbacks(scan);
        handler.removeCallbacks(tick);
        super.onStop();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        handler.removeCallbacks(scan);
        handler.post(scan);
    }

    // ---- What is on the screen ----

    private void show() {
        String connected = connectedSsid();
        if (joining != null && joining.equals(connected)) {
            joined();
        }
        boolean on = wifi.isWifiEnabled();
        turnOn.setVisibility(on ? View.GONE : View.VISIBLE);
        if (!on) {
            card("Wi-Fi is off", GREY);
        } else if (joining != null) {
            card("Connecting to " + joining + "\u2026", BLUE);
        } else if (problem != null) {
            card(problem, RED);
        } else if (connected != null) {
            showConnected(connected);
        } else {
            card("Not connected", GREY);
        }
        showList(on, connected);
    }

    private void showConnected(String ssid) {
        String name = ssid.isEmpty() ? "Wi-Fi" : ssid;
        NetworkCapabilities state = wifiCapabilities();
        if (state != null && state.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
            card(name + " wants a sign-in page, which this phone cannot open", RED);
        } else if (state != null && state.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            card("Connected to " + name, GREEN);
        } else {
            card("Connected to " + name + ", no internet yet", GREY);
        }
    }

    private void showList(boolean on, String connected) {
        list.removeAllViews();
        if (!on) {
            hint.setText("");
            return;
        }
        if (!mayScan()) {
            hint.setText("Allow location for this app to see the networks, or use Other network.");
            return;
        }
        if (!locationOn()) {
            hint.setText("Location is off on this phone, so Android hides the networks. Use Other network.");
            return;
        }
        List<Spot> spots = spots();
        hint.setText(spots.isEmpty() ? "Looking for networks\u2026" : "Tap a network to join it");
        Map<String, WifiConfiguration> saved = saved();
        for (final Spot spot : spots) {
            final boolean known = saved.containsKey(spot.ssid);
            String detail = spot.ssid.equals(connected) ? "Connected"
                    : known ? "Saved"
                    : spot.security == Security.OPEN ? "No password"
                    : spot.security == Security.UNSUPPORTED ? "Needs a work account, not supported"
                    : "Password needed";
            View view = spotView(spot, detail);
            view.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View clicked) {
                    tapped(spot, known);
                }
            });
            list.addView(view, row());
        }
    }

    private View spotView(Spot spot, String detail) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(4), dp(12), dp(4), dp(12));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(text(spot.ssid, 18, Color.BLACK));
        names.addView(text(detail, 14, detail.equals("Connected") ? GREEN : GREY));
        line.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        int bars = WifiManager.calculateSignalLevel(spot.level, 4);
        line.addView(text(bars >= 3 ? "Strong" : bars == 2 ? "Good" : "Weak", 14, GREY));
        return line;
    }

    private void card(String message, int color) {
        status.setText(message);
        status.setTextColor(color);
        GradientDrawable box = new GradientDrawable();
        box.setCornerRadius(dp(12));
        box.setColor(Color.argb(24, Color.red(color), Color.green(color), Color.blue(color)));
        status.setBackground(box);
    }

    // ---- What a tap does ----

    private void tapped(Spot spot, boolean known) {
        if (spot.ssid.equals(connectedSsid())) {
            return;
        }
        if (spot.security == Security.UNSUPPORTED) {
            problem(spot.ssid + " needs a work account. This app cannot join it.");
        } else if (known) {
            join(spot.ssid, spot.security, null);
        } else if (spot.security == Security.OPEN) {
            join(spot.ssid, spot.security, "");
        } else {
            askPassword(spot.ssid, spot.security, null);
        }
    }

    private void askPassword(final String ssid, final Security security, String message) {
        final EditText password = passwordField();
        LinearLayout form = form(message);
        form.addView(password, row());
        form.addView(showPassword(password));
        ask(ssid, form, password, new Runnable() {
            @Override
            public void run() {
                join(ssid, security, password.getText().toString());
            }
        });
    }

    /** A network that hides its name, or any network while the list is empty. */
    private void askNetwork() {
        final EditText name = new EditText(this);
        name.setHint("Network name");
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final EditText password = passwordField();
        password.setHint("Password (empty if none)");
        LinearLayout form = form(null);
        form.addView(name, row());
        form.addView(password, row());
        form.addView(showPassword(password));
        ask("Other network", form, name, new Runnable() {
            @Override
            public void run() {
                String ssid = name.getText().toString().trim();
                String key = password.getText().toString();
                if (!ssid.isEmpty()) {
                    join(ssid, key.isEmpty() ? Security.OPEN : Security.PASSWORD, key);
                }
            }
        });
    }

    private void ask(String title, View form, View first, final Runnable connect) {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface clicked, int which) {
                        connect.run();
                    }
                }).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        first.requestFocus();
    }

    // ---- Joining ----

    /** Joins a network. A null password: with what the phone has saved for it. */
    private void join(String ssid, Security security, String password) {
        problem = null;
        WifiConfiguration old = saved().get(ssid);
        if (password != null && security != Security.OPEN && password.length() < 8) {
            askPassword(ssid, security, "The password has at least 8 characters.");
            return;
        }
        int id;
        if (password == null && old != null) {
            id = old.networkId;
        } else {
            // A network this app saved before is replaced. One saved in
            // Android's own Settings stays, and may refuse a new password.
            if (old != null) {
                wifi.removeNetwork(old.networkId);
            }
            id = wifi.addNetwork(configuration(ssid, security, password == null ? "" : password, !inRange(ssid)));
        }
        joining = ssid;
        joiningSecurity = security;
        joiningId = id;
        joiningIsNew = password != null;
        if (id == -1 || !wifi.enableNetwork(id, true)) {
            failed("This phone does not allow joining " + ssid + " from here.");
            return;
        }
        wifi.reconnect();
        handler.removeCallbacks(joinTimeout);
        handler.postDelayed(joinTimeout, JOIN_TIMEOUT_MS);
        show();
    }

    private static WifiConfiguration configuration(
            String ssid, Security security, String password, boolean hidden) {
        WifiConfiguration network = new WifiConfiguration();
        network.SSID = "\"" + ssid + "\"";
        network.hiddenSSID = hidden;
        if (security == Security.OPEN) {
            network.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        } else {
            if (security == Security.WPA3 && Build.VERSION.SDK_INT >= 30) {
                network.setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE);
            } else {
                network.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
            }
            network.preSharedKey = "\"" + password + "\"";
        }
        return network;
    }

    private void joined() {
        endJoin();
        // Old Androids switch the other networks off when one is chosen.
        // On again, so the phone changes between them by itself.
        for (WifiConfiguration network : saved().values()) {
            wifi.enableNetwork(network.networkId, false);
        }
    }

    private void wrongPassword() {
        String ssid = joining;
        Security security = joiningSecurity;
        forgetNew();
        endJoin();
        if (!isFinishing()) {
            askPassword(ssid, security, "Wrong password. Try again.");
        }
    }

    private void failed(String message) {
        forgetNew();
        endJoin();
        problem(message);
    }

    private void problem(String message) {
        problem = message;
        handler.removeCallbacks(problemRead);
        handler.postDelayed(problemRead, PROBLEM_MS);
        show();
    }

    /** A network that never worked is not kept; the phone goes back to one that did. */
    private void forgetNew() {
        if (joiningIsNew && joiningId != -1) {
            wifi.removeNetwork(joiningId);
        }
        for (WifiConfiguration network : saved().values()) {
            wifi.enableNetwork(network.networkId, false);
        }
        wifi.reconnect();
    }

    private void endJoin() {
        handler.removeCallbacks(joinTimeout);
        joining = null;
        joiningId = -1;
    }

    // ---- What Android knows ----

    /** The network's name, "" when Android hides it, null when not connected. */
    private String connectedSsid() {
        WifiInfo info = wifi.getConnectionInfo();
        if (info == null || info.getNetworkId() == -1 && wifiCapabilities() == null
                || info.getSupplicantState() != SupplicantState.COMPLETED || wifiCapabilities() == null) {
            return null;
        }
        String ssid = info.getSSID();
        return ssid == null || ssid.equals("<unknown ssid>") ? "" : unquote(ssid);
    }

    private NetworkCapabilities wifiCapabilities() {
        for (Network network : connectivity.getAllNetworks()) {
            NetworkCapabilities state = connectivity.getNetworkCapabilities(network);
            if (state != null && state.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return state;
            }
        }
        return null;
    }

    private Map<String, WifiConfiguration> saved() {
        Map<String, WifiConfiguration> saved = new HashMap<>();
        List<WifiConfiguration> all = mayScan() ? wifi.getConfiguredNetworks() : null;
        if (all != null) {
            for (WifiConfiguration network : all) {
                saved.put(unquote(network.SSID), network);
            }
        }
        return saved;
    }

    private List<Spot> spots() {
        Map<String, Spot> best = new HashMap<>();
        for (ScanResult found : wifi.getScanResults()) {
            String ssid = found.SSID;
            if (ssid == null || ssid.isEmpty()) {
                continue;
            }
            Spot other = best.get(ssid);
            if (other == null || found.level > other.level) {
                best.put(ssid, new Spot(ssid, security(found.capabilities), found.level));
            }
        }
        List<Spot> spots = new ArrayList<>(best.values());
        Collections.sort(spots, new Comparator<Spot>() {
            @Override
            public int compare(Spot a, Spot b) {
                return a.level != b.level ? b.level - a.level : a.ssid.compareTo(b.ssid);
            }
        });
        return spots;
    }

    private boolean inRange(String ssid) {
        for (Spot spot : spots()) {
            if (spot.ssid.equals(ssid)) {
                return true;
            }
        }
        return false;
    }

    private static Security security(String capabilities) {
        if (capabilities.contains("PSK")) {
            return Security.PASSWORD;
        }
        if (capabilities.contains("SAE")) {
            return Security.WPA3;
        }
        return capabilities.contains("EAP") || capabilities.contains("WEP")
                ? Security.UNSUPPORTED : Security.OPEN;
    }

    private boolean mayScan() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean locationOn() {
        LocationManager location = (LocationManager) getSystemService(LOCATION_SERVICE);
        return Build.VERSION.SDK_INT < 28 || location.isLocationEnabled();
    }

    private static String unquote(String ssid) {
        return ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")
                ? ssid.substring(1, ssid.length() - 1) : ssid;
    }

    // ---- Small views ----

    private EditText passwordField() {
        EditText field = new EditText(this);
        field.setHint("Password");
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    private CheckBox showPassword(final EditText field) {
        CheckBox box = new CheckBox(this);
        box.setText("Show password");
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean visible) {
                field.setInputType(InputType.TYPE_CLASS_TEXT | (visible
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                field.setSelection(field.length());
            }
        });
        return box;
    }

    private LinearLayout form(String message) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        if (message != null) {
            form.addView(text(message, 16, RED));
        }
        return form;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private static LinearLayout.LayoutParams row() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
