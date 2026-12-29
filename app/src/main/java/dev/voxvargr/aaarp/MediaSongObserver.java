package dev.voxvargr.aaarp;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Callback-driven observer of the real player's metadata. Never creates a media session,
 * requests audio focus, reads PCM, opens a microphone, or sends playback commands.
 */
final class MediaSongObserver {
    private static final String ADVERTISEMENT = "android.media.metadata.ADVERTISEMENT";
    private static final String MEDIA_TYPE_COMPAT =
            "androidx.media3.session.EXTRAS_KEY_MEDIA_TYPE_COMPAT";
    private static final int MAX_OBSERVED_SESSIONS = 32;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, Binding> bindings = new HashMap<>();
    private final RidingSongIdentity.EncounterTracker encounters =
            new RidingSongIdentity.EncounterTracker();
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged =
            this::replaceSessions;
    private final Runnable refreshRunnable = this::refreshSnapshot;
    private final Runnable reloadRunnable = this::reloadSessions;

    private volatile Context appContext;
    private volatile boolean requested;
    private volatile boolean listenerConnected;
    private volatile Snapshot latest = Snapshot.unknown("Song observation off", 0L);
    private MediaSessionManager manager;
    private boolean registered;

    private MediaSongObserver() {
    }

    private static final class Holder {
        static final MediaSongObserver INSTANCE = new MediaSongObserver();
    }

    static void start(Context context) {
        MediaSongObserver observer = Holder.INSTANCE;
        Context application = context.getApplicationContext();
        observer.onMain(() -> observer.startInternal(application));
    }

    static void stop() {
        MediaSongObserver observer = Holder.INSTANCE;
        // Immediately invalidate data even when removal must wait for the main looper.
        observer.requested = false;
        observer.latest = Snapshot.unknown("Song observation off", observer.latest.encounterId);
        observer.onMain(() -> {
            observer.invalidate("Song observation off");
            observer.detach();
        });
    }

    static Snapshot snapshot() {
        MediaSongObserver observer = Holder.INSTANCE;
        Context context = observer.appContext;
        if (!observer.requested) {
            return Snapshot.unknown("Song observation off", observer.latest.encounterId);
        }
        if (context == null || !isNotificationAccessEnabled(context)) {
            return Snapshot.unknown("Enable song metadata access", observer.latest.encounterId);
        }
        if (!observer.listenerConnected) {
            return Snapshot.unknown("Waiting for song metadata access", observer.latest.encounterId);
        }
        return observer.latest;
    }

    static boolean isNotificationAccessEnabled(Context context) {
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(),
                    "enabled_notification_listeners");
            if (enabled == null) {
                return false;
            }
            ComponentName expected = new ComponentName(context, RidingMetadataListener.class);
            for (String flattened : enabled.split(":")) {
                if (expected.equals(ComponentName.unflattenFromString(flattened))) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
            // Revocation, a restricted settings provider or an unavailable listener is unknown.
        }
        return false;
    }

    static void listenerConnected(Context context) {
        MediaSongObserver observer = Holder.INSTANCE;
        observer.onMain(() -> {
            observer.listenerConnected = true;
            observer.appContext = context.getApplicationContext();
            if (observer.requested) {
                observer.startInternal(observer.appContext);
            }
        });
    }

    static void listenerDisconnected() {
        MediaSongObserver observer = Holder.INSTANCE;
        observer.listenerConnected = false;
        observer.latest = Snapshot.unknown("Song metadata access disconnected",
                observer.latest.encounterId);
        observer.onMain(() -> {
            observer.invalidate("Song metadata access disconnected");
            observer.detach();
        });
    }

    private void onMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            mainHandler.post(action);
        }
    }

    private void startInternal(Context context) {
        appContext = context;
        requested = true;
        if (!listenerConnected || !isNotificationAccessEnabled(context)) {
            invalidate("Enable song metadata access");
            detach();
            return;
        }
        if (registered) {
            return;
        }
        try {
            manager = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) {
                invalidate("Media sessions unavailable");
                return;
            }
            manager.addOnActiveSessionsChangedListener(sessionsChanged,
                    new ComponentName(context, RidingMetadataListener.class), mainHandler);
            registered = true;
            reloadSessions();
        } catch (RuntimeException ignored) {
            invalidate("Song metadata access unavailable");
            detach();
        }
    }

    private boolean accessReady() {
        return requested && listenerConnected && appContext != null
                && isNotificationAccessEnabled(appContext);
    }

    private void reloadSessions() {
        if (!accessReady() || manager == null) {
            invalidate("Song metadata access unavailable");
            detach();
            return;
        }
        try {
            replaceSessions(manager.getActiveSessions(
                    new ComponentName(appContext, RidingMetadataListener.class)));
        } catch (RuntimeException ignored) {
            invalidate("Song metadata access unavailable");
            detach();
        }
    }

    private void replaceSessions(List<MediaController> controllers) {
        if (!accessReady()) {
            invalidate("Song metadata access unavailable");
            detach();
            return;
        }
        if (controllers == null) {
            controllers = new ArrayList<>();
        }
        if (controllers.size() > MAX_OBSERVED_SESSIONS) {
            clearBindings();
            invalidate("Too many media sessions; song learning paused");
            return;
        }
        try {
            Set<MediaSession.Token> retained = new HashSet<>();
            for (MediaController controller : controllers) {
                if (controller == null) {
                    continue;
                }
                MediaSession.Token token = controller.getSessionToken();
                retained.add(token);
                if (!bindings.containsKey(token)) {
                    Binding binding = new Binding(controller);
                    controller.registerCallback(binding.callback, mainHandler);
                    bindings.put(token, binding);
                }
            }
            for (MediaSession.Token token : new ArrayList<>(bindings.keySet())) {
                if (!retained.contains(token)) {
                    unregister(bindings.remove(token));
                }
            }
            refreshSnapshot();
        } catch (RuntimeException ignored) {
            clearBindings();
            invalidate("Media session changed; song learning paused");
        }
    }

    private void refreshSnapshot() {
        if (!accessReady()) {
            invalidate("Song metadata access unavailable");
            detach();
            return;
        }
        MediaController active = null;
        int activeCount = 0;
        try {
            for (Binding binding : bindings.values()) {
                PlaybackState playback = binding.controller.getPlaybackState();
                if (playback == null || playback.getState() != PlaybackState.STATE_PLAYING) {
                    continue;
                }
                MediaController.PlaybackInfo info = binding.controller.getPlaybackInfo();
                if (info != null
                        && info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) {
                    continue;
                }
                activeCount++;
                active = binding.controller;
            }
            if (activeCount != 1 || active == null) {
                invalidate(activeCount > 1 ? "Multiple players active; song learning paused"
                        : "No identified music playing");
                return;
            }
            MediaController.PlaybackInfo info = active.getPlaybackInfo();
            if (info == null
                    || info.getPlaybackType() != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL) {
                invalidate("Local player output unavailable");
                return;
            }
            MediaMetadata metadata = active.getMetadata();
            if (metadata == null) {
                invalidate("Song metadata unavailable");
                return;
            }
            Bundle descriptionExtras = metadata.getDescription().getExtras();
            boolean advertisement = customMetadataLong(metadata, ADVERTISEMENT) != 0L
                    || (descriptionExtras != null
                    && descriptionExtras.getLong(ADVERTISEMENT, 0L) != 0L);
            Long mediaType = null;
            if (metadata.containsKey(MEDIA_TYPE_COMPAT)) {
                mediaType = customMetadataLong(metadata, MEDIA_TYPE_COMPAT);
            } else if (descriptionExtras != null && descriptionExtras.containsKey(MEDIA_TYPE_COMPAT)) {
                mediaType = descriptionExtras.getLong(MEDIA_TYPE_COMPAT);
            }
            RidingSongIdentity.Result identity = RidingSongIdentity.identify(
                    active.getPackageName(), metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                    metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                    metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                    metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
                    metadata.getLong(MediaMetadata.METADATA_KEY_DURATION), advertisement, mediaType);
            if (!identity.known()) {
                invalidate(identity.status);
                return;
            }
            long encounterId = encounters.observe(identity.songKey, true,
                    SystemClock.elapsedRealtime());
            latest = new Snapshot(identity.songKey, identity.appPackage, identity.displayLabel,
                    encounterId, true, identity.status);
        } catch (RuntimeException ignored) {
            invalidate("Song metadata unavailable; learning paused");
        }
    }

    private void invalidate(String status) {
        long encounterId = encounters.observe("", false, SystemClock.elapsedRealtime());
        latest = Snapshot.unknown(status, encounterId);
    }

    /**
     * AndroidX MediaConstants documents these long-valued compatibility extensions in
     * platform/legacy metadata. The platform getLong @StringDef only lists its own keys.
     * Keep the exception on this adapter, not on general metadata reads or the observer.
     */
    @SuppressLint("WrongConstant")
    private static long customMetadataLong(MediaMetadata metadata, String key) {
        if (!ADVERTISEMENT.equals(key) && !MEDIA_TYPE_COMPAT.equals(key)) {
            throw new IllegalArgumentException("Unsupported metadata extension");
        }
        return metadata.getLong(key);
    }

    private void detach() {
        mainHandler.removeCallbacks(refreshRunnable);
        mainHandler.removeCallbacks(reloadRunnable);
        if (registered && manager != null) {
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsChanged);
            } catch (RuntimeException ignored) {
                // A dead/revoked manager does not leave this observer authorized.
            }
        }
        registered = false;
        manager = null;
        clearBindings();
    }

    private void clearBindings() {
        for (Binding binding : bindings.values()) {
            unregister(binding);
        }
        bindings.clear();
    }

    private void unregister(Binding binding) {
        if (binding != null) {
            try {
                binding.controller.unregisterCallback(binding.callback);
            } catch (RuntimeException ignored) {
                // A destroyed controller has no usable metadata.
            }
        }
    }

    private final class Binding {
        final MediaController controller;
        final MediaController.Callback callback = new MediaController.Callback() {
            private void changed() {
                mainHandler.removeCallbacks(refreshRunnable);
                mainHandler.post(refreshRunnable);
            }

            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                changed();
            }

            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                changed();
            }

            @Override
            public void onAudioInfoChanged(MediaController.PlaybackInfo info) {
                changed();
            }

            @Override
            public void onExtrasChanged(Bundle extras) {
                changed();
            }

            @Override
            public void onSessionDestroyed() {
                mainHandler.removeCallbacks(reloadRunnable);
                mainHandler.post(reloadRunnable);
            }
        };

        Binding(MediaController controller) {
            this.controller = controller;
        }
    }

    static final class Snapshot {
        final String songKey;
        final String appPackage;
        final String displayLabel;
        final long encounterId;
        final boolean playing;
        final String status;

        Snapshot(String songKey, String appPackage, String displayLabel, long encounterId,
                 boolean playing, String status) {
            this.songKey = songKey;
            this.appPackage = appPackage;
            this.displayLabel = displayLabel;
            this.encounterId = encounterId;
            this.playing = playing;
            this.status = status;
        }

        static Snapshot unknown(String status, long encounterId) {
            return new Snapshot("", "", "", encounterId, false, status);
        }
    }
}
