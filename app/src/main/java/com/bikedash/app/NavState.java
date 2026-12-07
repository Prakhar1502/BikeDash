package com.bikedash.app;

import android.graphics.Bitmap;

/**
 * Latest Google Maps turn-by-turn instruction, copied from Maps' own
 * navigation notification by MediaListener. Read by MainActivity.
 */
final class NavState {

    static final NavState INSTANCE = new NavState();

    private String key;
    private String title = "";
    private String text = "";
    private String sub = "";
    private Bitmap icon;
    private int iconVersion;
    private long updatedAt;

    private NavState() { }

    synchronized void update(String key, CharSequence title, CharSequence text, CharSequence sub,
                             Bitmap icon, long now) {
        this.key = key;
        this.title = str(title);
        this.text = str(text);
        this.sub = str(sub);
        if (icon != this.icon) {
            this.icon = icon;
            iconVersion++;
        }
        updatedAt = now;
    }

    synchronized void clear(String key) {
        if (this.key == null || (key != null && !key.equals(this.key))) return;
        this.key = null;
        title = text = sub = "";
        if (icon != null) {
            icon = null;
            iconVersion++;
        }
    }

    synchronized boolean active() {
        return key != null;
    }

    synchronized String title() { return title; }

    synchronized String text() { return text; }

    synchronized String sub() { return sub; }

    synchronized Bitmap icon() { return icon; }

    synchronized int iconVersion() { return iconVersion; }

    synchronized long updatedAt() { return updatedAt; }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }
}
