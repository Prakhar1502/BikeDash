package com.bikedash.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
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
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Hosts the cockpit screen (assets/index.html) in a full-screen WebView and
 * feeds it live data: GPS trip (TripService), lean angle (LeanSensor), music
 * (MediaHub) and Google Maps turn-by-turn (NavState). Buttons on the page call
 * back into this activity through the "Android" JavaScript bridge.
 */
public class MainActivity extends Activity {

    static final String PREFS = "bikedash";
    static final String KEY_AUTOSTART = "autostart";
    private static final String KEY_HOME = "home_address";
    private static final String KEY_FAV_NAME = "fav_name";
    private static final String KEY_FAV_NUMBER = "fav_number";
    private static final String KEY_MUSIC_PKG = "music_pkg";
    private static final String KEY_LEAN_FLIP = "lean_flip";

    private static final int REQ_PERMS = 1;
    private static final int REQ_CALL = 2;
    private static final int REQ_PICK_CONTACT = 3;

    private static final String MAPS_PKG = MediaListener.MAPS_PKG;
    private static final String[] MUSIC_APPS = {
            "com.google.android.apps.youtube.music",
            "com.spotify.music",
            "com.jio.media.jiobeats",
            "com.bsbportal.music",
            "com.gaana",
            "com.amazon.mp3",
            "com.sec.android.app.music"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private WebView web;
    private MediaHub media;
    private LeanSensor lean;
    private boolean pageReady;
    private String pendingCallNumber;
    private String artKey = "";
    private int navIconVersion = -1;
    private int tick;
    private int battery = -1;
    private boolean charging;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            push();
            handler.postDelayed(this, 250);
        }
    };

    // =====================================================================
    // Lifecycle
    // =====================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }

        web = new WebView(this);
        web.setBackgroundColor(0xFF0D100C);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                artKey = "";
                navIconVersion = -1;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                safeStart(new Intent(Intent.ACTION_VIEW, req.getUrl()));
                return true;
            }
        });
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");

        media = new MediaHub(this, () -> { });
        lean = new LeanSensor(this, prefs.getBoolean(KEY_LEAN_FLIP, false));

        requestNeededPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        goImmersive();
        media.start();
        lean.start();
        if (hasLocationPermission()) startTripService();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        lean.stop();
        media.stop();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    @Override
    public void onBackPressed() {
        // Back on a dashboard is almost always an accidental glove tap: go home instead of closing.
        moveTaskToBack(true);
    }

    @SuppressWarnings("deprecation")
    private void goImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    // =====================================================================
    // Live data -> page
    // =====================================================================

    private void push() {
        if (!pageReady) return;
        long now = SystemClock.elapsedRealtime();
        TripState.Snapshot t = TripState.INSTANCE.snapshot(now);
        boolean fresh = t.lastFixAt > 0 && now - t.lastFixAt < 5000;
        float spd = fresh ? t.speedMps : 0f;

        if (tick++ % 8 == 0) readBattery();

        JSONObject o = new JSONObject();
        try {
            o.put("gpsOk", fresh && t.accuracyM >= 0 && t.accuracyM < 50);
            o.put("acc", t.accuracyM);
            o.put("spd", spd * 3.6);
            o.put("km", t.distanceM / 1000.0);
            o.put("ms", t.tripMs);
            o.put("max", t.maxSpeedMps * 3.6);
            o.put("paused", t.paused);
            o.put("lean", lean.available() ? lean.leanDeg(spd) : 0);
            o.put("batt", battery);
            o.put("chg", charging);

            JSONObject p = new JSONObject();
            p.put("loc", hasLocationPermission());
            p.put("gpsOn", gpsEnabled());
            p.put("notif", media.hasAccess());
            p.put("overlay", Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this));
            o.put("perm", p);

            JSONObject m = new JSONObject();
            MediaController c = media.controller();
            Bitmap art = null;
            String key = "";
            if (c != null) {
                MediaMetadata md = c.getMetadata();
                if (md != null) {
                    String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                    String artist = firstNonEmpty(md.getString(MediaMetadata.METADATA_KEY_ARTIST),
                            md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
                    m.put("title", title == null ? "" : title);
                    m.put("artist", artist == null ? "" : artist);
                    key = title + "|" + artist;
                    art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                    if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                    if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                }
                m.put("playing", media.isPlaying());
                m.put("prog", media.progress());
                m.put("app", appLabel(c.getPackageName()));
            }
            o.put("media", m);
            if (!key.equals(artKey)) {
                artKey = key;
                js("bdArt", art != null ? dataUrl(art, Bitmap.CompressFormat.JPEG, 160) : "");
            }

            JSONObject n = new JSONObject();
            NavState nav = NavState.INSTANCE;
            n.put("active", nav.active());
            n.put("title", nav.title());
            n.put("text", nav.text());
            n.put("sub", nav.sub());
            o.put("nav", n);
            int iv = nav.iconVersion();
            if (iv != navIconVersion) {
                navIconVersion = iv;
                Bitmap ic = nav.icon();
                js("bdNavIcon", ic != null ? dataUrl(ic, Bitmap.CompressFormat.PNG, 128) : "");
            }
        } catch (JSONException ignored) {
        }
        web.evaluateJavascript("window.bdUpdate&&bdUpdate(" + o + ")", null);
    }

    private void js(String fn, String arg) {
        web.evaluateJavascript("window." + fn + "&&" + fn + "(" + JSONObject.quote(arg) + ")", null);
    }

    private static String dataUrl(Bitmap b, Bitmap.CompressFormat fmt, int maxSide) {
        try {
            int w = b.getWidth(), h = b.getHeight();
            float k = Math.min(1f, (float) maxSide / Math.max(w, h));
            Bitmap s = k < 1f ? Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true) : b;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            s.compress(fmt, 85, out);
            String mime = fmt == Bitmap.CompressFormat.PNG ? "image/png" : "image/jpeg";
            return "data:" + mime + ";base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void readBattery() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        battery = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
        charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    // =====================================================================
    // Page -> native
    // =====================================================================

    private class Bridge {
        @JavascriptInterface public void openMaps() { ui(MainActivity.this::openMaps); }
        @JavascriptInterface public void goHome() { ui(MainActivity.this::goHome); }
        @JavascriptInterface public void setHome() { ui(MainActivity.this::promptHome); }
        @JavascriptInterface public void openMusic() { ui(MainActivity.this::openMusic); }
        @JavascriptInterface public void pickMusicApp() { ui(MainActivity.this::chooseMusicApp); }
        @JavascriptInterface public void media(String cmd) { ui(() -> mediaCommand(cmd)); }
        @JavascriptInterface public void callFav() { ui(MainActivity.this::callFavourite); }
        @JavascriptInterface public void setFav() { ui(MainActivity.this::promptFavourite); }
        @JavascriptInterface public String favName() {
            String n = prefs.getString(KEY_FAV_NAME, "");
            return n.isEmpty() ? prefs.getString(KEY_FAV_NUMBER, "") : n;
        }
        @JavascriptInterface public void grantNotif() {
            ui(() -> safeStart(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));
        }
        @JavascriptInterface public void grantOverlay() {
            ui(() -> {
                if (Build.VERSION.SDK_INT >= 23) {
                    safeStart(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                }
            });
        }
        @JavascriptInterface public void grantLocation() {
            ui(() -> {
                if (!hasLocationPermission()) requestNeededPermissions();
                else if (!gpsEnabled()) safeStart(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                else safeStart(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
            });
        }
        @JavascriptInterface public void flipLean() {
            boolean f = !prefs.getBoolean(KEY_LEAN_FLIP, false);
            prefs.edit().putBoolean(KEY_LEAN_FLIP, f).apply();
            lean.setFlip(f);
        }
        @JavascriptInterface public void tripPause() {
            long now = SystemClock.elapsedRealtime();
            TripState.INSTANCE.setPaused(!TripState.INSTANCE.isPaused(), now);
        }
        @JavascriptInterface public void tripReset() { TripState.INSTANCE.reset(); }
        @JavascriptInterface public boolean getAutoStart() { return prefs.getBoolean(KEY_AUTOSTART, false); }
        @JavascriptInterface public void setAutoStart(boolean on) {
            prefs.edit().putBoolean(KEY_AUTOSTART, on).apply();
            if (on) ui(() -> {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(MainActivity.this)) {
                    Toast.makeText(MainActivity.this, "Also allow \"Display over other apps\"", Toast.LENGTH_LONG).show();
                }
            });
        }
        @JavascriptInterface public String version() {
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                return pi.versionName;
            } catch (PackageManager.NameNotFoundException e) {
                return "";
            }
        }
    }

    private void ui(Runnable r) {
        runOnUiThread(r);
    }

    private void mediaCommand(String cmd) {
        MediaController c = media.controller();
        if (c != null) {
            MediaController.TransportControls tc = c.getTransportControls();
            switch (cmd) {
                case "next": tc.skipToNext(); return;
                case "prev": tc.skipToPrevious(); return;
                default:
                    if (media.isPlaying()) tc.pause(); else tc.play();
                    return;
            }
        }
        int key = "next".equals(cmd) ? KeyEvent.KEYCODE_MEDIA_NEXT
                : "prev".equals(cmd) ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null) {
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
        }
    }

    // =====================================================================
    // Permissions & trip service
    // =====================================================================

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean gpsEnabled() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        return lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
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

    // =====================================================================
    // Maps & navigation
    // =====================================================================

    private void openMaps() {
        Intent i = getPackageManager().getLaunchIntentForPackage(MAPS_PKG);
        if (i == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q="));
        safeStart(i);
    }

    private void goHome() {
        String home = prefs.getString(KEY_HOME, "");
        if (home.isEmpty()) promptHome();
        else navigateTo(home);
    }

    private void navigateTo(String address) {
        // mode=l = two-wheeler navigation in Google Maps (India).
        Intent nav = new Intent(Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=" + Uri.encode(address) + "&mode=l"));
        nav.setPackage(MAPS_PKG);
        if (!safeStart(nav, false)) {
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

    // =====================================================================
    // Music app
    // =====================================================================

    private String musicPackage() {
        PackageManager pm = getPackageManager();
        String saved = prefs.getString(KEY_MUSIC_PKG, "");
        if (!saved.isEmpty() && pm.getLaunchIntentForPackage(saved) != null) return saved;
        MediaController c = media.controller();
        if (c != null && pm.getLaunchIntentForPackage(c.getPackageName()) != null) return c.getPackageName();
        for (String pkg : MUSIC_APPS) {
            if (pm.getLaunchIntentForPackage(pkg) != null) return pkg;
        }
        return null;
    }

    private void openMusic() {
        String pkg = musicPackage();
        Intent i = pkg != null ? getPackageManager().getLaunchIntentForPackage(pkg) : null;
        if (i == null) i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC);
        if (!safeStart(i, false)) chooseMusicApp();
    }

    private void chooseMusicApp() {
        final PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        final List<ResolveInfo> apps = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            if (!ri.activityInfo.packageName.equals(getPackageName())) apps.add(ri);
        }
        Collections.sort(apps, (a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).loadLabel(pm).toString();
        new AlertDialog.Builder(this)
                .setTitle(R.string.choose_music)
                .setItems(labels, (d, which) -> {
                    prefs.edit().putString(KEY_MUSIC_PKG, apps.get(which).activityInfo.packageName).apply();
                    openMusic();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    // =====================================================================
    // Calls
    // =====================================================================

    private void callFavourite() {
        String number = prefs.getString(KEY_FAV_NUMBER, "");
        if (number.isEmpty()) promptFavourite();
        else callNumber(number);
    }

    private void callNumber(String number) {
        Uri uri = Uri.parse("tel:" + Uri.encode(number));
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            if (!safeStart(new Intent(Intent.ACTION_CALL, uri), false)) safeStart(new Intent(Intent.ACTION_DIAL, uri));
        } else if (!prefs.getBoolean("call_perm_asked", false)) {
            pendingCallNumber = number;
            prefs.edit().putBoolean("call_perm_asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
        } else {
            safeStart(new Intent(Intent.ACTION_DIAL, uri));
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
                .setPositiveButton(R.string.save, (d, w) -> prefs.edit()
                        .putString(KEY_FAV_NAME, name.getText().toString().trim())
                        .putString(KEY_FAV_NUMBER, number.getText().toString().trim())
                        .apply())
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
            }
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.contact_failed, Toast.LENGTH_SHORT).show();
        }
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    static String formatDuration(long ms) {
        long s = ms / 1000;
        long h = s / 3600;
        long m = (s % 3600) / 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d h", h, m);
        return String.format(Locale.US, "%d:%02d", m, s % 60);
    }

    private boolean safeStart(Intent i) {
        return safeStart(i, true);
    }

    private boolean safeStart(Intent i, boolean toastOnFail) {
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            if (toastOnFail) Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return null;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private View wrap(View content) {
        LinearLayout frame = new LinearLayout(this);
        int pad = dp(20);
        frame.setPadding(pad, pad / 2, pad, 0);
        frame.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return frame;
    }
}
