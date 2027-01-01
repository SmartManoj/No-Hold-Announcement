package com.smartmanoj.noholdannouncement;

import android.Manifest;
import android.app.Activity;
import android.companion.AssociationInfo;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.companion.WifiDeviceFilter;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.MacAddress;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private TextView checks, log;
    private Button pair, alert;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static boolean asked; // about notifications, once per app start

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);

        TextView about = new TextView(this);
        about.setTextSize(15);
        about.setText("When the other person puts you on hold, your side holds too, so you don't hear "
                + "the hold announcement. When they come back, your side resumes automatically.\n\n"
                + "One-time setup: tap Pair, allow notifications (you get an alert if the pairing is "
                + "removed), pick your Wi-Fi network in the list, then scroll the permission list to "
                + "the end and tap Allow. A Bluetooth device works too, but \"Forget\" in the "
                + "Bluetooth settings also removes the pairing. Android only lets a watch-companion "
                + "app follow calls; the device is just the key.\n");
        col.addView(about);

        pair = new Button(this);
        pair.setText("Pair (one-time setup)");
        pair.setOnClickListener(v -> {
            if (mayNotify()) pair(); else askToNotify(); // in this order, see PairingAlert.userDecided()
        });
        col.addView(pair);

        alert = new Button(this);
        alert.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        col.addView(alert);

        Switch autoHold = new Switch(this);
        autoHold.setText("Auto-hold me when they hold (skip the hold announcement)");
        autoHold.setChecked(getSharedPreferences("p", MODE_PRIVATE).getBoolean("auto_hold", true));
        autoHold.setOnCheckedChangeListener((v, on) ->
                getSharedPreferences("p", MODE_PRIVATE).edit().putBoolean("auto_hold", on).apply());
        autoHold.setPadding(0, pad, 0, pad);
        col.addView(autoHold);

        checks = new TextView(this);
        checks.setTextSize(15);
        col.addView(checks);

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(12);
        col.addView(log);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        // Target 35+ draws edge to edge: without this, the title bar hides the first lines
        sv.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume();
        if (pairedWith() != null) {
            PairingAlert.update(this);
            if (!mayNotify() && !PairingAlert.userDecided(this) && !asked) askToNotify(); // paired before 6.5
        }
        ui.post(refresh);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    private boolean mayNotify() {
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void askToNotify() {
        asked = true;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        // Not granted and no rationale = the question was closed without an answer
        if (mayNotify() || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            PairingAlert.setUserDecided(this);
        }
        if (pairedWith() == null) pair();
    }

    /**
     * Watch-profile companion association: Android grants the COMPANION_DEVICE_WATCH role, which
     * includes MANAGE_ONGOING_CALLS, so Telecom binds CallWatchService (no adb needed).
     * Any device works. A Bluetooth-only filter lists just devices in pairing mode (often an empty
     * list), so also list BLE devices and Wi-Fi networks. Only named ones, so the list (and the
     * paired name, which the system copies from the list) shows names, not MAC addresses.
     */
    private void pair() {
        Pattern named = Pattern.compile("\\S");
        AssociationRequest req = new AssociationRequest.Builder()
                .addDeviceFilter(new BluetoothDeviceFilter.Builder().setNamePattern(named).build())
                .addDeviceFilter(new BluetoothLeDeviceFilter.Builder().setNamePattern(named).build())
                .addDeviceFilter(new WifiDeviceFilter.Builder().setNamePattern(named).build())
                .setDeviceProfile(AssociationRequest.DEVICE_PROFILE_WATCH)
                .build();
        getSystemService(CompanionDeviceManager.class).associate(req, getMainExecutor(),
                new CompanionDeviceManager.Callback() {
                    @Override public void onAssociationPending(IntentSender chooser) {
                        try {
                            startIntentSenderForResult(chooser, 2, null, 0, 0, 0);
                        } catch (IntentSender.SendIntentException e) {
                            CallWatchService.log("pairing failed: " + e);
                        }
                    }

                    @Override public void onAssociationCreated(AssociationInfo info) {
                        CallWatchService.log("paired with " + info.getDisplayName());
                        PairingAlert.update(MainActivity.this);
                    }

                    @Override public void onFailure(CharSequence error) {
                        CallWatchService.log("pairing failed: " + error
                                + " (empty list? turn on Wi-Fi or Bluetooth, then tap Pair again)");
                    }
                });
    }

    /** null = not paired; "" = paired with a device that has no name (older versions allowed it). */
    private String pairedWith() {
        List<AssociationInfo> a = getSystemService(CompanionDeviceManager.class).getMyAssociations();
        if (a.isEmpty()) return null;
        CharSequence name = a.get(0).getDisplayName();
        MacAddress mac = a.get(0).getDeviceMacAddress();
        // For a device without a name, the system stores its MAC address as the name
        if (name == null || (mac != null && mac.toString().equalsIgnoreCase(name.toString().trim()))) return "";
        return name.toString();
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            String paired = pairedWith();
            pair.setVisibility(paired == null ? View.VISIBLE : View.GONE);
            boolean alertOn = mayNotify() && (Build.VERSION.SDK_INT < 35 || PairingAlert.userDecided(MainActivity.this));
            alert.setVisibility(paired == null || alertOn ? View.GONE : View.VISIBLE);
            alert.setText(mayNotify() ? "Turn on the alert: switch notifications off and on"
                    : "Turn on the alert: allow notifications");
            checks.setText((paired == null ? "❌ Not paired (tap Pair)\n"
                    : (paired.isEmpty() ? "✅ Paired\n" : "✅ Paired with " + paired + "\n")
                    + (alertOn ? "✅ You get an alert if the pairing is removed\n"
                    : "⚠️ No alert if the pairing is removed\n"))
                    + (CallWatchService.bound
                    ? "✅ Receiving calls from Android\n"
                    : "⏳ Not seen a call yet (normal until your next call)\n"));
            StringBuilder sb = new StringBuilder();
            synchronized (CallWatchService.LOG) { for (String s : CallWatchService.LOG) sb.append(s).append('\n'); }
            log.setText(sb);
            ui.postDelayed(this, 1000);
        }
    };
}
