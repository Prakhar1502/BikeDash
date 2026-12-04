package com.bikedash.app;

import android.location.Location;

/**
 * Shared ride data. Written by TripService (GPS fixes), read by MainActivity.
 * All access is synchronized so the two never see half-updated values.
 */
final class TripState {

    static final TripState INSTANCE = new TripState();

    /** Below this speed (m/s, about 2.5 km/h) we treat the bike as stopped. */
    private static final float MIN_MOVING_MPS = 0.7f;
    /** Ignore fixes worse than this for distance and max speed (metres). */
    private static final float MAX_ACCURACY_M = 30f;
    /** Anything faster than this between two fixes is a GPS jump (m/s, about 250 km/h). */
    private static final float MAX_PLAUSIBLE_MPS = 70f;

    // Live values
    private float speedMps;
    private float accuracyM = -1f;
    private long lastFixAt;          // elapsedRealtime of last fix, 0 = none yet

    // Trip values
    private double distanceM;
    private float maxSpeedMps;
    private long movingMs;
    private long elapsedMs;          // trip time banked before the current run
    private long resumedAt;          // when the current run started
    private boolean started;         // timer starts at first movement
    private boolean paused;

    // Internal
    private Location anchor;         // last point counted towards distance
    private long prevFixAt;
    private Location prevFix;

    private TripState() { }

    static final class Snapshot {
        float speedMps;
        float accuracyM;
        long lastFixAt;
        double distanceM;
        float maxSpeedMps;
        long movingMs;
        long tripMs;
        boolean paused;
        boolean started;
    }

    synchronized Snapshot snapshot(long now) {
        Snapshot s = new Snapshot();
        s.speedMps = speedMps;
        s.accuracyM = accuracyM;
        s.lastFixAt = lastFixAt;
        s.distanceM = distanceM;
        s.maxSpeedMps = maxSpeedMps;
        s.movingMs = movingMs;
        s.tripMs = elapsedMs + ((started && !paused) ? (now - resumedAt) : 0);
        s.paused = paused;
        s.started = started;
        return s;
    }

    synchronized void setPaused(boolean pause, long now) {
        if (pause == paused) return;
        if (pause) {
            if (started) elapsedMs += now - resumedAt;
        } else {
            resumedAt = now;
            anchor = null; // don't count the gap while paused
        }
        paused = pause;
    }

    synchronized boolean isPaused() {
        return paused;
    }

    synchronized void reset() {
        distanceM = 0;
        maxSpeedMps = 0;
        movingMs = 0;
        elapsedMs = 0;
        resumedAt = 0;
        started = false;
        paused = false;
        anchor = null;
    }

    synchronized void onLocation(Location loc, long now) {
        accuracyM = loc.hasAccuracy() ? loc.getAccuracy() : 999f;

        float spd;
        if (loc.hasSpeed()) {
            spd = loc.getSpeed();
        } else if (prevFix != null) {
            float dt = (loc.getTime() - prevFix.getTime()) / 1000f;
            spd = dt > 0 ? prevFix.distanceTo(loc) / dt : 0f;
        } else {
            spd = 0f;
        }
        if (spd < MIN_MOVING_MPS) spd = 0f;
        speedMps = spd;

        long sinceLast = prevFixAt > 0 ? Math.min(now - prevFixAt, 5000L) : 0L;
        prevFixAt = now;
        prevFix = loc;
        lastFixAt = now;

        boolean moving = spd >= MIN_MOVING_MPS;
        if (moving && !started && !paused) {
            started = true;
            resumedAt = now;
        }
        if (paused) {
            anchor = null;
            return;
        }

        boolean goodFix = accuracyM <= MAX_ACCURACY_M;
        if (moving) {
            movingMs += sinceLast;
            if (goodFix && spd < MAX_PLAUSIBLE_MPS && spd > maxSpeedMps) maxSpeedMps = spd;
        }
        if (!goodFix) return;

        if (anchor == null) {
            anchor = loc;
            return;
        }
        float d = anchor.distanceTo(loc);
        float dt = (loc.getTime() - anchor.getTime()) / 1000f;
        if (dt <= 0) return;
        if (d / dt > MAX_PLAUSIBLE_MPS) {   // GPS jump, re-anchor without counting
            anchor = loc;
            return;
        }
        // Count real movement; ignore small jitter while standing at a signal.
        if (d >= 5f || (moving && d >= 1f)) {
            if (started) distanceM += d;
            anchor = loc;
        }
    }
}
