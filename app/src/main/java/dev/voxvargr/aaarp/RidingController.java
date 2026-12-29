package dev.voxvargr.aaarp;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;
import java.util.UUID;

/** Optional ride automation. Every audio API runs in the ordinary long-lived app process. */
final class RidingController {
    interface Protection { boolean getAsBoolean(); }
    private static volatile RidingController active;
    private static volatile String diagnostic = "Riding controls off";
    private final Context context;
    private final AudioManager audio;
    private final PassiveRidingSpeed speed;
    private final RidingLearningStore learning;
    private final SharedPreferences journal;
    private final Protection protection;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String processEncounter = UUID.randomUUID().toString();
    private String sessionContext = "";
    private String sessionRoute = "";
    private String currentSong = "";
    private long currentEncounter = -1L;
    private int base = -1;
    private int observed = -1;
    private int minimum;
    private int maximum;
    private float sessionResidual;
    private boolean hasSessionResidual;
    private float lastFactor;
    private float currentSpeed = Float.NaN;
    private RidingSettings settings;
    private boolean riding;
    private boolean eqWanted;
    private long lastIncrease;
    private boolean blockedAfterWrite;
    private PendingCorrection pending;

    RidingController(Context context, Protection protection) {
        this.context = context.getApplicationContext();
        this.protection = protection;
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        speed = new PassiveRidingSpeed(context);
        learning = new RidingLearningStore(context);
        // Operational ownership must never be imported onto another device with settings.
        journal = context.getSharedPreferences("aaarp_riding_runtime", Context.MODE_PRIVATE);
        active = this;
    }

    static String status() { return diagnostic; }
    static void reportEqStatus(String status) {
        int previous = diagnostic.indexOf("; processor=");
        if (previous >= 0) diagnostic = diagnostic.substring(0, previous);
        diagnostic += "; processor=" + status;
    }
    boolean wantsLocation(RidingSettings requested, boolean androidAutoActive) {
        return androidAutoActive && (requested.volume || requested.eq)
                && LocationWarmup.hasPreciseLocationPermission(context);
    }
    boolean isSpeedListening() { return speed.isListening(); }
    boolean eqWanted() { return eqWanted; }
    float speedMps() { return currentSpeed; }

    void protect() {
        pending = null;
        riding = false;
        eqWanted = false;
        currentSpeed = Float.NaN;
        diagnostic = "Riding controls paused for protected audio";
    }

    void update(ProfileSettings.MonitorSettings profile, boolean androidAutoActive,
                boolean musicPlaying, boolean foregroundLocationReady) {
        settings = RidingSettings.read(context, profile.profileId);
        eqWanted = false;
        if (protection.getAsBoolean()) { protect(); return; }
        boolean requested = androidAutoActive && (settings.volume || settings.eq);
        if (!requested || !foregroundLocationReady || !speed.start()) {
            deactivate();
            if (!requested) blockedAfterWrite = false;
            diagnostic = !requested ? "Riding controls off for this connection"
                    : "Riding controls need precise location and a location foreground service";
            return;
        }
        currentSpeed = speed.speedMps();
        if (settings.learnSongs && settings.volume) MediaSongObserver.start(context);
        else MediaSongObserver.stop();
        if (Build.VERSION.SDK_INT < 33 || audio == null) {
            deactivate();
            diagnostic = "Riding controls require Android 13+ and a verified Bluetooth media output";
            return;
        }
        try {
            if (profile.preferredBluetoothTarget == null
                    || profile.preferredBluetoothTarget.trim().isEmpty()) {
                throw new IllegalStateException("Select the intended Bluetooth target first");
            }
            Route route = route(profile.preferredBluetoothTarget);
            if (protection.getAsBoolean()) { protect(); return; }
            if (!restorePending(route)) {
                diagnostic = "Riding volume restoration pending for its original output";
                return;
            }
            route = route(profile.preferredBluetoothTarget); // Restoration may have changed volume.
            boolean fresh = !Float.isNaN(currentSpeed);
            eqWanted = settings.eq && fresh && musicPlaying
                    && !MediaLevelerProfile.MODE_GAIN_ONLY.equals(profile.mediaLevelerMode);
            boolean carMode = AppPrefs.get(context).getBoolean(
                    AppPrefs.MAX_MEDIA_VOLUME_FOR_CAR_BLUETOOTH, false);
            if (!settings.volume || carMode || blockedAfterWrite) {
                releaseVolume(route);
                resetSession();
                diagnostic = blockedAfterWrite ? "Riding volume paused after an unverified write"
                        : carMode && settings.volume
                        ? "Riding volume paused: Bluetooth Car maximum-volume option is enabled"
                        : "Riding EQ requested=" + eqWanted + "; volume idle";
                return;
            }
            if (!musicPlaying) {
                releaseVolume(route);
                pending = null;
                riding = false;
                // A pause must not promote a moving-speed song correction into a new
                // stationary base when playback resumes on the same ride/output.
                diagnostic = "Riding volume paused; stationary base retained; EQ requested=false";
                return;
            }
            String key = profile.profileId + "|" + route.key + "|" + profile.mediaLevelerMode
                    + "|normalize=" + profile.normalizeMediaDuringAndroidAuto
                    + "|bounds=" + route.minimum + ":" + route.maximum
                    + "|" + settings.eq + "|" + settings.speedBoost + "|" + settings.ceiling;
            if (!key.equals(sessionContext)) {
                if (!releaseVolume(route)) return;
                route = route(profile.preferredBluetoothTarget);
                resetSession();
                sessionContext = key;
                sessionRoute = route.key;
                minimum = route.minimum;
                maximum = route.maximum;
                base = route.volume;
                observed = route.volume;
            }
            riding = true;
            MediaSongObserver.Snapshot song = MediaSongObserver.snapshot();
            String songKey = settings.learnSongs && song.playing ? song.songKey : "";
            if (!songKey.equals(currentSong) || song.encounterId != currentEncounter) {
                currentSong = songKey;
                currentEncounter = song.encounterId;
                hasSessionResidual = false;
                pending = null;
            }
            // A change not attributed to our own verified write is respected, but cannot be
            // assumed to be a song preference. Only explicit dock corrections train songs.
            if (route.volume != observed) {
                manualChange(route.volume, null);
            }
            maybeLearn(route, song);
            float factor = RidingVolumeCurve.speedFactor(currentSpeed);
            float residual = hasSessionResidual ? sessionResidual
                    : currentSong.isEmpty() ? 0f : learning.offset(sessionContext, currentSong);
            int target = RidingVolumeCurve.target(base, minimum, maximum, currentSpeed,
                    settings.speedBoost, residual, settings.ceiling);
            // A just-made correction is never fought at the same speed. A stop or stale
            // speed always removes automatic allowance, including a quiet-song preference.
            boolean unchangedManualSpeed = hasSessionResidual && factor > 0f
                    && Math.abs(factor - lastFactor) < 0.10f;
            if (!unchangedManualSpeed && target != route.volume) {
                long now = SystemClock.elapsedRealtime();
                if (target < route.volume || now - lastIncrease >= 6000L) {
                    int next = target < route.volume ? target : Math.min(target, route.volume + 1);
                    if (write(route, next)) {
                        observed = next;
                        if (next > route.volume) lastIncrease = now;
                    }
                }
            }
            diagnostic = (fresh ? "Speed " + Math.round(currentSpeed * 2.236936f) + " mph"
                    : "Speed unavailable/stale: no automatic boost")
                    + "; base=" + base + " target=" + target + "/" + maximum
                    + "; song observations=" + (currentSong.isEmpty() ? 0
                    : learning.observations(sessionContext, currentSong))
                    + "; EQ requested=" + eqWanted
                    + (settings.learnSongs ? "; " + song.status : "");
        } catch (RuntimeException error) {
            pending = null;
            riding = false;
            eqWanted = false;
            diagnostic = "Riding controls waiting for a verified output: "
                    + error.getClass().getSimpleName();
        }
    }

    static void explicitVolumeStep(int before, int after, MediaSongObserver.Snapshot songAtTap) {
        RidingController owner = active;
        if (owner == null || before == after || before < 0 || after < 0) return;
        owner.handler.post(() -> {
            if (owner != active || !owner.riding || owner.protection.getAsBoolean()
                    || RoutingMonitorService.settingsRestoreActive()
                    || owner.audio == null) return;
            try {
                MediaSongObserver.Snapshot current = MediaSongObserver.snapshot();
                if (current.encounterId != songAtTap.encounterId
                        || !current.songKey.equals(songAtTap.songKey)) return;
                Route actual = owner.route(null);
                if (!actual.key.equals(owner.sessionRoute)) return;
                if (owner.audio.getStreamVolume(AudioManager.STREAM_MUSIC) != after) return;
                owner.manualChange(after, songAtTap);
            } catch (RuntimeException ignored) { owner.pending = null; }
        });
    }

    private void manualChange(int chosen, MediaSongObserver.Snapshot explicitSong) {
        journal.edit().clear().commit(); // Retire the previous automatic write's lease.
        observed = chosen;
        // A manual reduction below the old base must never be undone at a red light.
        base = RidingVolumeOwnership.baselineAfterManual(base, chosen);
        float speedNow = speed.speedMps();
        float factor = RidingVolumeCurve.speedFactor(speedNow);
        if (factor < 0.5f || maximum <= minimum) {
            // Stationary/slow corrections establish the rider's base; never train a song.
            base = chosen;
            hasSessionResidual = false;
            pending = null;
            return;
        }
        sessionResidual = RidingVolumeCurve.learnedResidual(chosen, base, minimum, maximum,
                speedNow, settings.speedBoost);
        if (chosen > base) {
            // This is a moving-speed correction, not a new stationary base. Retain enough
            // ownership to remove its extra volume at a stop, pause, disconnect or restart.
            journal.edit().putString("route", sessionRoute).putInt("base", base)
                    .putInt("last", chosen).putInt("minimum", minimum)
                    .putInt("maximum", maximum).commit();
        }
        hasSessionResidual = true;
        lastFactor = factor;
        if (explicitSong != null && settings.learnSongs && explicitSong.playing
                && !explicitSong.songKey.isEmpty() && explicitSong.songKey.equals(currentSong)) {
            pending = new PendingCorrection(sessionContext, explicitSong.songKey,
                    processEncounter + ":" + explicitSong.encounterId, chosen,
                    sessionResidual, factor, SystemClock.elapsedRealtime());
        } else pending = null;
    }

    private void maybeLearn(Route route, MediaSongObserver.Snapshot song) {
        if (pending == null || SystemClock.elapsedRealtime() - pending.at < 5000L) return;
        PendingCorrection correction = pending;
        pending = null;
        if (route.volume == correction.chosen && song.playing
                && song.songKey.equals(correction.song)
                && (processEncounter + ":" + song.encounterId).equals(correction.encounter)
                && sessionContext.equals(correction.context)
                && Math.abs(RidingVolumeCurve.speedFactor(speed.speedMps()) - correction.factor) < 0.10f
                && !protection.getAsBoolean() && !RoutingMonitorService.settingsRestoreActive()) {
            learning.observe(correction.context, correction.song, correction.encounter,
                    correction.residual, System.currentTimeMillis());
        }
    }

    void deactivate() {
        eqWanted = false;
        riding = false;
        pending = null;
        speed.stop();
        currentSpeed = Float.NaN;
        MediaSongObserver.stop();
        if (!protection.getAsBoolean() && Build.VERSION.SDK_INT >= 33 && audio != null) {
            try { releaseVolume(route(null)); } catch (RuntimeException ignored) { }
        }
        resetSession();
    }

    void close() {
        deactivate();
        if (active == this) active = null;
    }

    private void resetSession() {
        sessionContext = "";
        sessionRoute = "";
        currentSong = "";
        currentEncounter = -1L;
        base = -1;
        observed = -1;
        hasSessionResidual = false;
        pending = null;
        riding = false;
    }

    private boolean restorePending(Route route) {
        if (!journal.contains("route")) return true;
        if (!sessionRoute.isEmpty() && sessionRoute.equals(journal.getString("route", ""))) {
            return true; // This instance is still applying its live speed curve.
        }
        return releaseVolume(route);
    }

    private boolean releaseVolume(Route route) {
        if (!journal.contains("route")) return true;
        if (!route.key.equals(journal.getString("route", ""))) return false;
        int expected = journal.getInt("last", -1);
        int pendingVolume = journal.getInt("pending", -1);
        int original = journal.getInt("base", -1);
        int permitted = RidingVolumeOwnership.restorationTarget(journal.getString("route", ""),
                route.key, original, expected, pendingVolume, journal.getInt("minimum", -1),
                journal.getInt("maximum", -1), route.minimum, route.maximum, route.volume);
        if (permitted < 0) {
            journal.edit().clear().commit(); // Changed volume/bounds means our lease expired.
            return true;
        }
        if (original == route.volume) {
            journal.edit().clear().commit();
            observed = original;
            return true;
        }
        if (protection.getAsBoolean()) return false;
        if (original > route.volume) {
            journal.edit().clear().commit();
            return true; // Restoring this feature can only remove an owned increase.
        }
        if (mutate(route, original, true)) {
            journal.edit().clear().commit();
            observed = original;
            return true;
        }
        return false;
    }

    private boolean write(Route expected, int desired) {
        if (desired == expected.volume) return true;
        if (!journal.edit().putString("route", expected.key).putInt("base", base)
                .putInt("last", expected.volume).putInt("pending", desired)
                .putInt("minimum", expected.minimum)
                .putInt("maximum", expected.maximum).commit()) return false;
        boolean verified = false;
        try {
            verified = mutate(expected, desired, false);
            if (verified) journal.edit().putInt("last", desired).remove("pending").commit();
            return verified;
        } finally {
            if (!verified) {
                blockedAfterWrite = true;
                riding = false; // Keep uncertain ownership; never fallback or retry an increase.
                resetSession();
            }
        }
    }

    @TargetApi(33)
    private boolean mutate(Route expected, int desired, boolean restoring) {
        if (protection.getAsBoolean() || (!restoring && RoutingMonitorService.settingsRestoreActive())
                || desired < expected.minimum || desired > expected.maximum
                || audio.isVolumeFixed() || audio.isStreamMute(AudioManager.STREAM_MUSIC)) return false;
        Route before = route(null);
        if (!expected.same(before) || protection.getAsBoolean()) return false;
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, desired, 0);
        Route after = route(null);
        return expected.key.equals(after.key) && after.volume == desired
                && after.minimum == expected.minimum && after.maximum == expected.maximum
                && !protection.getAsBoolean();
    }

    @TargetApi(33)
    private Route route(String preferred) {
        if (audio == null || protection.getAsBoolean()) throw new IllegalStateException("Protected");
        List<AudioDeviceInfo> devices = audio.getAudioDevicesForAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        if (devices == null || devices.size() != 1) throw new IllegalStateException("Ambiguous output");
        AudioDeviceInfo device = devices.get(0);
        if (device == null || !device.isSink()
                || (device.getType() != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                && device.getType() != AudioDeviceInfo.TYPE_BLE_HEADSET
                && device.getType() != AudioDeviceInfo.TYPE_BLE_SPEAKER)) {
            throw new IllegalStateException("High-quality Bluetooth output required");
        }
        String address = BluetoothAudioDeviceCategories.normalizeAddress(device.getAddress());
        if (address.isEmpty() || address.equals("00:00:00:00:00:00")
                || address.equals("02:00:00:00:00:00") || address.equals("FF:FF:FF:FF:FF:FF")) {
            throw new IllegalStateException("Output identity unavailable");
        }
        if (preferred != null && (preferred.trim().isEmpty()
                || !RouteDevice.from(device).matchesTarget(preferred))) {
            throw new IllegalStateException("Preferred output is not the actual media output");
        }
        int min = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (max <= min || volume < min || volume > max) throw new IllegalStateException("Bounds");
        return new Route(device.getType() + ":" + address, volume, min, max);
    }

    private static final class Route {
        final String key;
        final int volume;
        final int minimum;
        final int maximum;
        Route(String key, int volume, int minimum, int maximum) {
            this.key = key; this.volume = volume; this.minimum = minimum; this.maximum = maximum;
        }
        boolean same(Route other) {
            return key.equals(other.key) && volume == other.volume
                    && minimum == other.minimum && maximum == other.maximum;
        }
    }

    private static final class PendingCorrection {
        final String context;
        final String song;
        final String encounter;
        final int chosen;
        final float residual;
        final float factor;
        final long at;
        PendingCorrection(String context, String song, String encounter, int chosen,
                          float residual, float factor, long at) {
            this.context = context; this.song = song; this.encounter = encounter;
            this.chosen = chosen; this.residual = residual; this.factor = factor; this.at = at;
        }
    }
}
