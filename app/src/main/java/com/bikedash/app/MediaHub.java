package com.bikedash.app;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.util.List;

/** Tracks whichever music app is currently playing and exposes its controls. */
final class MediaHub {

    private final Context context;
    private final Runnable onChange;
    private final ComponentName listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private MediaSessionManager sessions;
    private MediaController controller;
    private boolean started;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = this::pick;

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            onChange.run();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            onChange.run();
        }

        @Override
        public void onSessionDestroyed() {
            setController(null);
            refresh();
        }
    };

    MediaHub(Context context, Runnable onChange) {
        this.context = context.getApplicationContext();
        this.onChange = onChange;
        this.listener = new ComponentName(context, MediaListener.class);
    }

    boolean hasAccess() {
        String flat = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(context.getPackageName());
    }

    void start() {
        if (started || !hasAccess()) return;
        sessions = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (sessions == null) return;
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsListener, listener, main);
            started = true;
            refresh();
        } catch (SecurityException e) {
            started = false;
        }
    }

    void stop() {
        if (sessions != null && started) {
            try {
                sessions.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (RuntimeException ignored) {
            }
        }
        started = false;
        setController(null);
    }

    private void refresh() {
        if (sessions == null) return;
        try {
            pick(sessions.getActiveSessions(listener));
        } catch (SecurityException e) {
            pick(null);
        }
    }

    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                    best = c;
                    break;
                }
                if (best == null) best = c;
            }
        }
        if (best == null || controller == null
                || !best.getSessionToken().equals(controller.getSessionToken())) {
            setController(best);
        }
        onChange.run();
    }

    private void setController(MediaController c) {
        if (controller != null) controller.unregisterCallback(callback);
        controller = c;
        if (c != null) c.registerCallback(callback, main);
    }

    MediaController controller() {
        return controller;
    }

    boolean isPlaying() {
        if (controller == null) return false;
        PlaybackState st = controller.getPlaybackState();
        return st != null && (st.getState() == PlaybackState.STATE_PLAYING
                || st.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** Progress 0..1000, or -1 if unknown. */
    int progress() {
        if (controller == null) return -1;
        PlaybackState st = controller.getPlaybackState();
        MediaMetadata md = controller.getMetadata();
        if (st == null || md == null) return -1;
        long dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (dur <= 0) return -1;
        long pos = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING && st.getLastPositionUpdateTime() > 0) {
            pos += (long) ((android.os.SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime())
                    * st.getPlaybackSpeed());
        }
        return (int) Math.max(0, Math.min(1000, pos * 1000 / dur));
    }
}
