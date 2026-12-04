package com.bikedash.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Locale;

/**
 * Foreground service that keeps reading GPS while you are in Google Maps,
 * your music app or on a call, so speed and trip distance keep counting.
 */
public class TripService extends Service implements LocationListener {

    static final String ACTION_START = "com.bikedash.app.START";
    static final String ACTION_STOP = "com.bikedash.app.STOP";

    private static final String CHANNEL_ID = "ride";
    private static final int NOTIF_ID = 42;

    static volatile boolean running;

    private LocationManager locationManager;
    private boolean listening;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable notificationUpdater = new Runnable() {
        @Override
        public void run() {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && running) nm.notify(NOTIF_ID, buildNotification());
            handler.postDelayed(this, 5000);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            shutdown();
            return START_NOT_STICKY;
        }
        try {
            createChannel();
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (RuntimeException e) {
            // Not allowed to start (e.g. permission revoked) - stop quietly.
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        startTracking();
        handler.removeCallbacks(notificationUpdater);
        handler.postDelayed(notificationUpdater, 5000);
        return START_NOT_STICKY;
    }

    private void startTracking() {
        if (listening) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (locationManager == null) return;
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper());
            listening = true;
        } catch (SecurityException | IllegalArgumentException e) {
            listening = false;
        }
    }

    private void stopTracking() {
        if (locationManager != null && listening) {
            try {
                locationManager.removeUpdates(this);
            } catch (SecurityException ignored) {
            }
        }
        listening = false;
    }

    private void shutdown() {
        stopTracking();
        handler.removeCallbacks(notificationUpdater);
        running = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopTracking();
        handler.removeCallbacks(notificationUpdater);
        running = false;
        super.onDestroy();
    }

    // ---- LocationListener (all four implemented for older Android versions) ----

    @Override
    public void onLocationChanged(Location location) {
        TripState.INSTANCE.onLocation(location, SystemClock.elapsedRealtime());
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) { }

    @Override
    public void onProviderEnabled(String provider) { }

    @Override
    public void onProviderDisabled(String provider) { }

    // ---- Notification ----

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stop = new Intent(this, TripService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        TripState.Snapshot s = TripState.INSTANCE.snapshot(SystemClock.elapsedRealtime());
        String text = String.format(Locale.US, "%.2f km  •  %s%s",
                s.distanceM / 1000.0, MainActivity.formatDuration(s.tripMs),
                s.paused ? "  •  paused" : "");

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(text)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(R.drawable.ic_notification, getString(R.string.stop), stopPi)
                .build();
    }
}
