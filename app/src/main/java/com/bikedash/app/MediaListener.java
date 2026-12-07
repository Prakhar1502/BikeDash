package com.bikedash.app;

import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Notification access does three jobs for Bike Dash:
 *  1. lets MediaHub see which song is playing and control it,
 *  2. copies Google Maps' turn-by-turn notification onto the dashboard (NavState),
 *  3. keeps a small receiver alive that opens Bike Dash when charging starts
 *     (bike ignition on), if that setting is turned on.
 */
public class MediaListener extends NotificationListenerService {

    static final String MAPS_PKG = "com.google.android.apps.maps";

    private BroadcastReceiver power;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        if (power == null) {
            power = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    openDashIfWanted(c);
                }
            };
            registerReceiver(power, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        }
        try {
            StatusBarNotification[] all = getActiveNotifications();
            if (all != null) for (StatusBarNotification s : all) onNotificationPosted(s);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onListenerDisconnected() {
        if (power != null) {
            try {
                unregisterReceiver(power);
            } catch (RuntimeException ignored) {
            }
            power = null;
        }
        super.onListenerDisconnected();
    }

    static void openDashIfWanted(Context c) {
        if (!c.getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getBoolean(MainActivity.KEY_AUTOSTART, false)) return;
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(c)) return;
        try {
            c.startActivity(new Intent(c, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !MAPS_PKG.equals(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_ONGOING_EVENT) == 0) return; // navigation is ongoing
        Bundle e = n.extras;
        if (e == null) return;
        CharSequence title = first(e.getCharSequence(Notification.EXTRA_TITLE),
                e.getCharSequence(Notification.EXTRA_TITLE_BIG), n.tickerText);
        CharSequence text = first(e.getCharSequence(Notification.EXTRA_TEXT),
                e.getCharSequence(Notification.EXTRA_BIG_TEXT));
        CharSequence sub = first(e.getCharSequence(Notification.EXTRA_SUB_TEXT),
                e.getCharSequence(Notification.EXTRA_INFO_TEXT));
        if (title == null && text == null) return;
        NavState.INSTANCE.update(sbn.getKey(), title, text, sub, largeIcon(n, e), SystemClock.elapsedRealtime());
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn != null && MAPS_PKG.equals(sbn.getPackageName())) NavState.INSTANCE.clear(sbn.getKey());
    }

    private Bitmap largeIcon(Notification n, Bundle e) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                Icon icon = n.getLargeIcon();
                if (icon != null) return toBitmap(icon.loadDrawable(this));
            }
            Object o = e.get(Notification.EXTRA_LARGE_ICON);
            if (o instanceof Bitmap) return (Bitmap) o;
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static Bitmap toBitmap(Drawable d) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable) return ((BitmapDrawable) d).getBitmap();
        int w = Math.max(1, Math.min(256, d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 128));
        int h = Math.max(1, Math.min(256, d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 128));
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return b;
    }

    private static CharSequence first(CharSequence... v) {
        for (CharSequence c : v) if (c != null && c.toString().trim().length() > 0) return c;
        return null;
    }
}
