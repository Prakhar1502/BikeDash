package com.bikedash.app;

import android.service.notification.NotificationListenerService;

/**
 * Empty notification listener. Android only lets an app read which song is
 * playing (title, artist, album art, progress) if the user grants it
 * "notification access" - this service is what that permission is attached to.
 */
public class MediaListener extends NotificationListenerService {
}
