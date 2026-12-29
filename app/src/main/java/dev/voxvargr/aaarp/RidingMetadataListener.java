package dev.voxvargr.aaarp;

import android.service.notification.NotificationListenerService;

/** Grants user-enabled, read-only media-session observation. No notification relay or player. */
public final class RidingMetadataListener extends NotificationListenerService {
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        MediaSongObserver.listenerConnected(getApplicationContext());
    }

    @Override
    public void onListenerDisconnected() {
        MediaSongObserver.listenerDisconnected();
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        MediaSongObserver.listenerDisconnected();
        super.onDestroy();
    }
}
