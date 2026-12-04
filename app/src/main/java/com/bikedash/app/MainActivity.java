package com.bikedash.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.File;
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
    private MediaHub media;
    private MapView map;
    private MyLocationNewOverlay myLocation;

    private TextView tvClock, tvBattery, tvGps, tvSpeed, tvTrip, tvTitle, tvArtist, tvSource, tvCallLabel;
    private ImageView dockMaps, dockMusic, dockPhone, dockApps, ivArt, btnPlay;
    private ProgressBar pbMedia;

    private String pendingCallNumber;
    private int tick;
    private Boolean lastPlaying;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    interface AppPicked {
        void onPicked(ResolveInfo app);
    }

    // =====================================================================
    // Lifecycle
    // =====================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Map tile cache lives in app-private storage (no storage permission needed).
        IConfigurationProvider osm = Configuration.getInstance();
        osm.setUserAgentValue(getPackageName());
        File base = new File(getFilesDir(), "osmdroid");
        osm.setOsmdroidBasePath(base);
        osm.setOsmdroidTileCache(new File(base, "tiles"));

        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        media = new MediaHub(this, this::renderMedia);

        tvClock = findViewById(R.id.tvClock);
        tvBattery = findViewById(R.id.tvBattery);
        tvGps = findViewById(R.id.tvGps);
        tvSpeed = findViewById(R.id.tvSpeed);
        tvTrip = findViewById(R.id.tvTrip);
        tvTitle = findViewById(R.id.tvTitle);
        tvArtist = findViewById(R.id.tvArtist);
        tvSource = findViewById(R.id.tvSource);
        tvCallLabel = findViewById(R.id.tvCallLabel);
        dockMaps = findViewById(R.id.dockMaps);
        dockMusic = findViewById(R.id.dockMusic);
        dockPhone = findViewById(R.id.dockPhone);
        dockApps = findViewById(R.id.dockApps);
        ivArt = findViewById(R.id.ivArt);
        btnPlay = findViewById(R.id.btnPlay);
        pbMedia = findViewById(R.id.pbMedia);

        ivArt.setClipToOutline(true);
        styleActionIcon(R.id.icGo, R.color.go);
        styleActionIcon(R.id.icVoice, R.color.voice);
        styleActionIcon(R.id.icCall, R.color.call);

        setupMap();
        wireDock();
        wireActions();
        wireMedia();

        tvTrip.setOnClickListener(v -> showTripDialog());
        findViewById(R.id.speedCard).setOnClickListener(v -> showTripDialog());
        tvGps.setOnClickListener(v -> {
            if (!hasLocationPermission()) requestNeededPermissions();
            else if (!gpsEnabled()) safeStart(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        });

        requestNeededPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        goImmersive();
        map.onResume();
        if (hasLocationPermission()) {
            myLocation.enableMyLocation();
            startTripService();
        }
        refreshDockIcons();
        updateFavLabel();
        media.start();
        renderMedia();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        media.stop();
        myLocation.disableMyLocation();
        map.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    @SuppressWarnings("deprecation")
    private void goImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    // =====================================================================
    // Map
    // =====================================================================

    private void setupMap() {
        map = findViewById(R.id.map);
        findViewById(R.id.mapFrame).setClipToOutline(true);

        XYTileSource dark = new XYTileSource("CartoDark", 1, 19, 256, ".png", new String[]{
                "https://a.basemaps.cartocdn.com/dark_all/",
                "https://b.basemaps.cartocdn.com/dark_all/",
                "https://c.basemaps.cartocdn.com/dark_all/",
                "https://d.basemaps.cartocdn.com/dark_all/"
        }, "© OpenStreetMap contributors © CARTO");
        map.setTileSource(dark);
        map.setTilesScaledToDpi(true);
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.setMinZoomLevel(3.0);
        map.setMaxZoomLevel(19.0);
        map.getController().setZoom(5.0);
        map.getController().setCenter(new GeoPoint(22.5, 79.0)); // India until GPS fixes

        myLocation = new MyLocationNewOverlay(new GpsMyLocationProvider(this), map);
        Bitmap dot = locationBitmap(false);
        Bitmap arrow = locationBitmap(true);
        myLocation.setDirectionArrow(dot, arrow);
        myLocation.setPersonHotspot(dot.getWidth() / 2f, dot.getHeight() / 2f);
        myLocation.setDrawAccuracyEnabled(false);
        myLocation.enableFollowLocation();
        myLocation.runOnFirstFix(() -> runOnUiThread(() -> {
            GeoPoint p = myLocation.getMyLocation();
            if (p != null) {
                map.getController().setZoom(17.0);
                map.getController().animateTo(p);
            }
        }));
        map.getOverlays().add(myLocation);

        findViewById(R.id.btnRecenter).setOnClickListener(v -> {
            myLocation.enableFollowLocation();
            GeoPoint p = myLocation.getMyLocation();
            if (map.getZoomLevelDouble() < 14) map.getController().setZoom(17.0);
            if (p != null) map.getController().animateTo(p);
        });
    }

    /** Blue location puck; with an arrow when moving (shows heading). */
    private Bitmap locationBitmap(boolean withArrow) {
        int s = dp(40);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = s / 2f;
        float r = s / 2f - dp(3);
        p.setColor(0x401E88E5);
        c.drawCircle(cx, cx, s / 2f, p);
        p.setColor(getColor(R.color.go));
        c.drawCircle(cx, cx, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(3));
        p.setColor(Color.WHITE);
        c.drawCircle(cx, cx, r, p);
        if (withArrow) {
            p.setStyle(Paint.Style.FILL);
            float a = r * 0.62f;
            Path path = new Path();
            path.moveTo(cx, cx - a);
            path.lineTo(cx + a * 0.75f, cx + a);
            path.lineTo(cx, cx + a * 0.45f);
            path.lineTo(cx - a * 0.75f, cx + a);
            path.close();
            c.drawPath(path, p);
        }
        return b;
    }

    // =====================================================================
    // Dock
    // =====================================================================

    private void wireDock() {
        dockMaps.setOnClickListener(v -> openMaps());
        dockMusic.setOnClickListener(v -> openMusic());
        dockMusic.setOnLongClickListener(v -> {
            chooseMusicApp();
            return true;
        });
        dockPhone.setOnClickListener(v -> safeStart(new Intent(Intent.ACTION_DIAL)));
        dockPhone.setOnLongClickListener(v -> {
            safeStart(new Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI));
            return true;
        });
        dockApps.setOnClickListener(v -> showAppGrid(null, app -> safeStart(launchIntent(app))));
    }

    private void refreshDockIcons() {
        PackageManager pm = getPackageManager();
        setDockIcon(dockMaps, appIcon(MAPS_PKG), R.drawable.ic_map, R.color.maps);
        String musicPkg = musicPackage();
        setDockIcon(dockMusic, musicPkg != null ? appIcon(musicPkg) : null, R.drawable.ic_music, R.color.music);
        Drawable dialer = null;
        ResolveInfo ri = pm.resolveActivity(new Intent(Intent.ACTION_DIAL), 0);
        if (ri != null && ri.activityInfo != null && !"android".equals(ri.activityInfo.packageName)) {
            dialer = ri.loadIcon(pm);
        }
        setDockIcon(dockPhone, dialer, R.drawable.ic_call, R.color.call);
        setDockIcon(dockApps, null, R.drawable.ic_apps, R.color.apps);
    }

    private void setDockIcon(ImageView v, Drawable appIcon, int fallbackRes, int colorRes) {
        if (appIcon != null) {
            v.setImageDrawable(appIcon);
            v.setBackground(null);
            v.setPadding(dp(2), dp(2), dp(2), dp(2));
        } else {
            v.setImageResource(fallbackRes);
            v.setBackground(roundRect(getColor(colorRes), dp(14)));
            v.setPadding(dp(13), dp(13), dp(13), dp(13));
        }
    }

    private Drawable appIcon(String pkg) {
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    // =====================================================================
    // Quick actions: Go / Voice / Favourite call
    // =====================================================================

    private void wireActions() {
        View go = findViewById(R.id.actGo);
        go.setOnClickListener(v -> {
            String addr = prefs.getString(KEY_HOME, "");
            if (addr.isEmpty()) promptHome();
            else navigateTo(addr);
        });
        go.setOnLongClickListener(v -> {
            promptHome();
            return true;
        });

        findViewById(R.id.actVoice).setOnClickListener(v -> openVoice());

        View call = findViewById(R.id.actCall);
        call.setOnClickListener(v -> {
            String number = prefs.getString(KEY_FAV_NUMBER, "");
            if (number.isEmpty()) promptFavourite();
            else callNumber(number);
        });
        call.setOnLongClickListener(v -> {
            promptFavourite();
            return true;
        });
    }

    private void styleActionIcon(int id, int colorRes) {
        ImageView iv = findViewById(id);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(getColor(colorRes));
        iv.setBackground(circle);
    }

    private void openVoice() {
        if (!safeStart(new Intent(Intent.ACTION_VOICE_COMMAND), false)) {
            safeStart(new Intent(RecognizerIntent.ACTION_WEB_SEARCH));
        }
    }

    // =====================================================================
    // Now playing
    // =====================================================================

    private void wireMedia() {
        findViewById(R.id.btnPrev).setOnClickListener(v -> {
            MediaController c = media.controller();
            if (c != null) c.getTransportControls().skipToPrevious();
            else sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        });
        btnPlay.setOnClickListener(v -> {
            MediaController c = media.controller();
            if (c == null) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            else if (media.isPlaying()) c.getTransportControls().pause();
            else c.getTransportControls().play();
        });
        findViewById(R.id.btnNext).setOnClickListener(v -> {
            MediaController c = media.controller();
            if (c != null) c.getTransportControls().skipToNext();
            else sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        });
        findViewById(R.id.mediaCard).setOnClickListener(v -> {
            if (!media.hasAccess()) {
                safeStart(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                return;
            }
            MediaController c = media.controller();
            Intent i = c != null ? getPackageManager().getLaunchIntentForPackage(c.getPackageName()) : null;
            if (i != null) safeStart(i);
            else openMusic();
        });
    }

    private void renderMedia() {
        if (!media.hasAccess()) {
            tvTitle.setText(R.string.media_access_title);
            tvArtist.setText(R.string.media_access_sub);
            tvSource.setText("");
            setDefaultArt(null);
            return;
        }
        MediaController c = media.controller();
        if (c == null) {
            tvTitle.setText(R.string.nothing_playing);
            tvArtist.setText(R.string.tap_open_music);
            tvSource.setText("");
            setDefaultArt(null);
            return;
        }
        MediaMetadata md = c.getMetadata();
        String title = null, artist = null;
        Bitmap art = null;
        if (md != null) {
            title = firstNonEmpty(md.getString(MediaMetadata.METADATA_KEY_TITLE),
                    md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
            artist = firstNonEmpty(md.getString(MediaMetadata.METADATA_KEY_ARTIST),
                    md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                    md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
            art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        tvTitle.setText(title != null ? title : getString(R.string.nothing_playing));
        tvArtist.setText(artist != null ? artist : "");
        tvSource.setText(appLabel(c.getPackageName()));
        if (art != null) {
            ivArt.setImageBitmap(art);
            ivArt.setPadding(0, 0, 0, 0);
        } else {
            setDefaultArt(appIcon(c.getPackageName()));
        }
    }

    private void setDefaultArt(Drawable icon) {
        if (icon != null) {
            ivArt.setImageDrawable(icon);
            ivArt.setPadding(dp(10), dp(10), dp(10), dp(10));
        } else {
            ivArt.setImageResource(R.drawable.ic_music);
            ivArt.setPadding(dp(18), dp(18), dp(18), dp(18));
        }
    }

    private void updateMediaProgress() {
        int p = media.progress();
        pbMedia.setProgress(Math.max(p, 0));
        boolean playing = media.isPlaying();
        if (lastPlaying == null || lastPlaying != playing) {
            btnPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            lastPlaying = playing;
        }
    }

    private void sendMediaKey(int keyCode) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
    }

    // =====================================================================
    // Live refresh (every 0.5 s)
    // =====================================================================

    private void refresh() {
        long now = SystemClock.elapsedRealtime();
        TripState.Snapshot s = TripState.INSTANCE.snapshot(now);
        boolean fresh = s.lastFixAt > 0 && (now - s.lastFixAt) < 5000;

        tvSpeed.setText(fresh ? String.valueOf(Math.round(s.speedMps * 3.6f)) : "--");
        tvTrip.setText(String.format(Locale.US, "%.2f km  •  %s%s",
                s.distanceM / 1000.0, formatDuration(s.tripMs), s.paused ? "  •  ❚❚" : ""));

        int gpsColor;
        if (!hasLocationPermission() || !gpsEnabled()) gpsColor = R.color.voice;
        else if (!fresh) gpsColor = R.color.warn;
        else gpsColor = R.color.accent;
        tvGps.setTextColor(getColor(gpsColor));

        tvClock.setText(clockFormat.format(new Date()));
        if (tick++ % 10 == 0) {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm != null) {
                int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                tvBattery.setText(pct > 0 ? pct + "%" : "");
            }
        }
        updateMediaProgress();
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

    private void showTripDialog() {
        long now = SystemClock.elapsedRealtime();
        TripState.Snapshot s = TripState.INSTANCE.snapshot(now);
        double avgKmh = s.movingMs > 0 ? (s.distanceM / (s.movingMs / 1000.0)) * 3.6 : 0;
        String msg = getString(R.string.trip_stats, s.distanceM / 1000.0, formatDuration(s.tripMs),
                avgKmh, s.maxSpeedMps * 3.6f);
        new AlertDialog.Builder(this)
                .setTitle(R.string.trip_title)
                .setMessage(msg)
                .setPositiveButton(s.paused ? R.string.resume : R.string.pause, (d, w) ->
                        TripState.INSTANCE.setPaused(!s.paused, SystemClock.elapsedRealtime()))
                .setNeutralButton(R.string.reset, (d, w) -> new AlertDialog.Builder(this)
                        .setTitle(R.string.reset_title)
                        .setMessage(R.string.reset_msg)
                        .setPositiveButton(R.string.reset, (d2, w2) -> TripState.INSTANCE.reset())
                        .setNegativeButton(android.R.string.cancel, null)
                        .show())
                .setNegativeButton(R.string.end, (d, w) -> new AlertDialog.Builder(this)
                        .setTitle(R.string.end_title)
                        .setMessage(R.string.end_msg)
                        .setPositiveButton(R.string.end, (d2, w2) -> {
                            startService(new Intent(this, TripService.class).setAction(TripService.ACTION_STOP));
                            TripState.INSTANCE.reset();
                            finish();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show())
                .show();
    }

    // =====================================================================
    // Permissions & GPS service
    // =====================================================================

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean gpsEnabled() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        return lm == null || lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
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
            if (hasLocationPermission()) {
                myLocation.enableMyLocation();
                startTripService();
            }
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
        showAppGrid(getString(R.string.choose_music), app -> {
            prefs.edit().putString(KEY_MUSIC_PKG, app.activityInfo.packageName).apply();
            refreshDockIcons();
            openMusic();
        });
    }

    // =====================================================================
    // App grid (full-screen launcher)
    // =====================================================================

    private void showAppGrid(String title, AppPicked onPicked) {
        final PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        final List<ResolveInfo> apps = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            if (!ri.activityInfo.packageName.equals(getPackageName())) apps.add(ri);
        }
        final List<String> labels = new ArrayList<>();
        Collections.sort(apps, (a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));
        for (ResolveInfo ri : apps) labels.add(ri.loadLabel(pm).toString());

        final Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        if (title != null) {
            TextView header = new TextView(this);
            header.setText(title);
            header.setTextColor(Color.WHITE);
            header.setTextSize(20);
            header.setPadding(dp(4), 0, 0, dp(12));
            root.addView(header);
        }

        GridView grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(96));
        grid.setVerticalSpacing(dp(14));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return apps.size();
            }

            @Override
            public Object getItem(int position) {
                return apps.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout cell;
                if (convertView instanceof LinearLayout) {
                    cell = (LinearLayout) convertView;
                } else {
                    cell = new LinearLayout(MainActivity.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    ImageView iv = new ImageView(MainActivity.this);
                    cell.addView(iv, new LinearLayout.LayoutParams(dp(60), dp(60)));
                    TextView tv = new TextView(MainActivity.this);
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(13);
                    tv.setGravity(Gravity.CENTER);
                    tv.setMaxLines(1);
                    tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    tv.setPadding(0, dp(6), 0, 0);
                    cell.addView(tv, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
                ((ImageView) cell.getChildAt(0)).setImageDrawable(apps.get(position).loadIcon(pm));
                ((TextView) cell.getChildAt(1)).setText(labels.get(position));
                return cell;
            }
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            onPicked.onPicked(apps.get(position));
        });
        root.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setContentView(root);
        dialog.show();
    }

    private Intent launchIntent(ResolveInfo app) {
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(app.activityInfo.packageName, app.activityInfo.name);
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

    private void callNumber(String number) {
        Uri uri = Uri.parse("tel:" + Uri.encode(number));
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            if (!safeStart(new Intent(Intent.ACTION_CALL, uri), false)) safeStart(new Intent(Intent.ACTION_DIAL, uri));
        } else if (!prefs.getBoolean("call_perm_asked", false)) {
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
        ImageView icon = findViewById(R.id.icCall);
        if (number.isEmpty()) {
            tvCallLabel.setText(R.string.fav_unset);
            icon.setImageResource(R.drawable.ic_star);
        } else {
            tvCallLabel.setText(name.isEmpty() ? number : name);
            icon.setImageResource(R.drawable.ic_call);
        }
    }

    // =====================================================================
    // Helpers
    // =====================================================================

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

    private GradientDrawable roundRect(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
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
