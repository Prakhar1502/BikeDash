package com.bikedash.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;
    private static final int REQ_CALL = 2;
    private static final int REQ_PICK_CONTACT = 3;

    private static final String PREFS = "bikedash";
    private static final String KEY_HOME = "home_address";
    private static final String KEY_FAV_NAME = "fav_name";
    private static final String KEY_FAV_NUMBER = "fav_number";
    private static final String KEY_MUSIC_PKG = "music_pkg";

    private static final String MAPS_PKG = "com.google.android.apps.maps";
    private static final String[] MUSIC_APPS = {
            "com.google.android.apps.youtube.music",
            "com.spotify.music",
            "com.jio.media.jiobeats",   // JioSaavn
            "com.bsbportal.music",      // Wynk
            "com.gaana",
            "com.amazon.mp3"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private SharedPreferences prefs;
    private TextView tvSpeed, tvClock, tvGps, tvBattery, tvDistance, tvTime, tvAvg, tvMax;
    private Button btnPause, btnFav;
    private String pendingCallNumber;
    private int tick;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        tvSpeed = findViewById(R.id.tvSpeed);
        tvClock = findViewById(R.id.tvClock);
        tvGps = findViewById(R.id.tvGps);
        tvBattery = findViewById(R.id.tvBattery);
        tvDistance = findViewById(R.id.tvDistance);
        tvTime = findViewById(R.id.tvTime);
        tvAvg = findViewById(R.id.tvAvg);
        tvMax = findViewById(R.id.tvMax);
        btnPause = findViewById(R.id.btnPause);
        btnFav = findViewById(R.id.btnFav);

        // Trip controls
        btnPause.setOnClickListener(v -> {
            TripState st = TripState.INSTANCE;
            st.setPaused(!st.isPaused(), SystemClock.elapsedRealtime());
            refresh();
        });
        findViewById(R.id.btnReset).setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.reset_title)
                .setMessage(R.string.reset_msg)
                .setPositiveButton(R.string.reset, (d, w) -> {
                    TripState.INSTANCE.reset();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        findViewById(R.id.btnEnd).setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.end_title)
                .setMessage(R.string.end_msg)
                .setPositiveButton(R.string.end, (d, w) -> {
                    startService(new Intent(this, TripService.class).setAction(TripService.ACTION_STOP));
                    TripState.INSTANCE.reset();
                    finish();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        // Navigation
        findViewById(R.id.btnMaps).setOnClickListener(v -> openMaps());
        View home = findViewById(R.id.btnHome);
        home.setOnClickListener(v -> {
            String addr = prefs.getString(KEY_HOME, "");
            if (addr.isEmpty()) promptHome();
            else navigateTo(addr);
        });
        home.setOnLongClickListener(v -> {
            promptHome();
            return true;
        });

        // Music
        View music = findViewById(R.id.btnMusic);
        music.setOnClickListener(v -> openMusic());
        music.setOnLongClickListener(v -> {
            chooseMusicApp();
            return true;
        });
        findViewById(R.id.btnPrev).setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        findViewById(R.id.btnPlay).setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        findViewById(R.id.btnNext).setOnClickListener(v -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT));

        // Calls
        findViewById(R.id.btnDialer).setOnClickListener(v -> safeStart(new Intent(Intent.ACTION_DIAL)));
        findViewById(R.id.btnContacts).setOnClickListener(v ->
                safeStart(new Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)));
        btnFav.setOnClickListener(v -> {
            String number = prefs.getString(KEY_FAV_NUMBER, "");
            if (number.isEmpty()) promptFavourite();
            else callNumber(number);
        });
        btnFav.setOnLongClickListener(v -> {
            promptFavourite();
            return true;
        });

        tvGps.setOnClickListener(v -> {
            LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            if (lm != null && !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                safeStart(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            } else if (!hasLocationPermission()) {
                requestNeededPermissions();
            }
        });

        requestNeededPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateFavLabel();
        if (hasLocationPermission()) startTripService();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    // ---------------- Permissions & service ----------------

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNeededPermissions() {
        List<String> need = new ArrayList<>();
        if (!hasLocationPermission()) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_PERMS) {
            if (hasLocationPermission()) startTripService();
        } else if (requestCode == REQ_CALL && pendingCallNumber != null) {
            String number = pendingCallNumber;
            pendingCallNumber = null;
            callNumber(number);
        }
    }

    private void startTripService() {
        Intent i = new Intent(this, TripService.class).setAction(TripService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.service_failed, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- Dashboard refresh ----------------

    private void refresh() {
        long now = SystemClock.elapsedRealtime();
        TripState.Snapshot s = TripState.INSTANCE.snapshot(now);
        boolean fresh = s.lastFixAt > 0 && (now - s.lastFixAt) < 5000;

        tvSpeed.setText(fresh ? String.valueOf(Math.round(s.speedMps * 3.6f)) : "--");
        tvDistance.setText(String.format(Locale.US, "%.2f", s.distanceM / 1000.0));
        tvTime.setText(formatDuration(s.tripMs));
        double avgKmh = s.movingMs > 0 ? (s.distanceM / (s.movingMs / 1000.0)) * 3.6 : 0;
        tvAvg.setText(String.format(Locale.US, "%.0f", avgKmh));
        tvMax.setText(String.format(Locale.US, "%.0f", s.maxSpeedMps * 3.6f));
        btnPause.setText(s.paused ? R.string.resume : R.string.pause);

        // GPS status
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (!hasLocationPermission()) {
            tvGps.setText(R.string.gps_no_permission);
            tvGps.setTextColor(getColor(R.color.warn));
        } else if (lm != null && !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            tvGps.setText(R.string.gps_off);
            tvGps.setTextColor(getColor(R.color.warn));
        } else if (!fresh) {
            tvGps.setText(R.string.gps_searching);
            tvGps.setTextColor(getColor(R.color.warn));
        } else {
            tvGps.setText(getString(R.string.gps_ok, Math.round(s.accuracyM)));
            tvGps.setTextColor(getColor(R.color.accent));
        }

        tvClock.setText(clockFormat.format(new Date()));
        if (tick++ % 10 == 0) {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm != null) {
                int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                tvBattery.setText(pct > 0 ? pct + "%" : "");
            }
        }
    }

    static String formatDuration(long ms) {
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long sec = totalSec % 60;
        return h > 0
                ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.US, "%02d:%02d", m, sec);
    }

    // ---------------- Maps ----------------

    private void openMaps() {
        Intent i = getPackageManager().getLaunchIntentForPackage(MAPS_PKG);
        if (i == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q="));
        safeStart(i);
    }

    private void navigateTo(String address) {
        // mode=l = two-wheeler navigation in Google Maps (India); falls back to driving elsewhere.
        Intent nav = new Intent(Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=" + Uri.encode(address) + "&mode=l"));
        nav.setPackage(MAPS_PKG);
        try {
            startActivity(nav);
        } catch (ActivityNotFoundException e) {
            safeStart(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(address))));
        }
    }

    private void promptHome() {
        EditText input = new EditText(this);
        input.setHint(R.string.home_hint);
        input.setText(prefs.getString(KEY_HOME, ""));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS);
        new AlertDialog.Builder(this)
                .setTitle(R.string.home_title)
                .setView(wrap(input))
                .setPositiveButton(R.string.save, (d, w) ->
                        prefs.edit().putString(KEY_HOME, input.getText().toString().trim()).apply())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---------------- Music ----------------

    private void openMusic() {
        PackageManager pm = getPackageManager();
        String saved = prefs.getString(KEY_MUSIC_PKG, "");
        Intent i = saved.isEmpty() ? null : pm.getLaunchIntentForPackage(saved);
        for (int k = 0; i == null && k < MUSIC_APPS.length; k++) {
            i = pm.getLaunchIntentForPackage(MUSIC_APPS[k]);
        }
        if (i == null) {
            i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC);
        }
        if (!safeStart(i)) chooseMusicApp();
    }

    private void chooseMusicApp() {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(launcher, 0);
        final List<String[]> items = new ArrayList<>();   // {label, package}
        for (ResolveInfo ri : apps) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            items.add(new String[]{ri.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(items, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[items.size()];
        for (int k = 0; k < labels.length; k++) labels[k] = items.get(k)[0];

        new AlertDialog.Builder(this)
                .setTitle(R.string.choose_music)
                .setItems(labels, (d, which) -> {
                    prefs.edit().putString(KEY_MUSIC_PKG, items.get(which)[1]).apply();
                    openMusic();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void sendMediaKey(int keyCode) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
    }

    // ---------------- Calls ----------------

    private void callNumber(String number) {
        Uri uri = Uri.parse("tel:" + Uri.encode(number));
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            if (!safeStart(new Intent(Intent.ACTION_CALL, uri))) safeStart(new Intent(Intent.ACTION_DIAL, uri));
        } else if (pendingCallNumber == null && !prefs.getBoolean("call_perm_asked", false)) {
            pendingCallNumber = number;
            prefs.edit().putBoolean("call_perm_asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
        } else {
            safeStart(new Intent(Intent.ACTION_DIAL, uri));   // one extra tap, no permission needed
        }
    }

    private void promptFavourite() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        EditText name = new EditText(this);
        name.setHint(R.string.fav_name_hint);
        name.setText(prefs.getString(KEY_FAV_NAME, ""));
        EditText number = new EditText(this);
        number.setHint(R.string.fav_number_hint);
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        number.setText(prefs.getString(KEY_FAV_NUMBER, ""));
        box.addView(name);
        box.addView(number);

        new AlertDialog.Builder(this)
                .setTitle(R.string.fav_title)
                .setView(wrap(box))
                .setPositiveButton(R.string.save, (d, w) -> {
                    prefs.edit()
                            .putString(KEY_FAV_NAME, name.getText().toString().trim())
                            .putString(KEY_FAV_NUMBER, number.getText().toString().trim())
                            .apply();
                    updateFavLabel();
                })
                .setNeutralButton(R.string.from_contacts, (d, w) -> {
                    Intent pick = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                    try {
                        startActivityForResult(pick, REQ_PICK_CONTACT);
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_CONTACT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String[] cols = {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
        };
        try (Cursor c = getContentResolver().query(data.getData(), cols, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                prefs.edit()
                        .putString(KEY_FAV_NAME, c.getString(0))
                        .putString(KEY_FAV_NUMBER, c.getString(1))
                        .apply();
                updateFavLabel();
            }
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.contact_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void updateFavLabel() {
        String name = prefs.getString(KEY_FAV_NAME, "");
        String number = prefs.getString(KEY_FAV_NUMBER, "");
        if (number.isEmpty()) btnFav.setText(R.string.fav_unset);
        else btnFav.setText("⭐ " + (name.isEmpty() ? number : name));
    }

    // ---------------- Helpers ----------------

    private boolean safeStart(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private View wrap(View content) {
        LinearLayout frame = new LinearLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        frame.setPadding(pad, pad / 2, pad, 0);
        frame.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return frame;
    }
}
