package dev.voxvargr.aaarp;

import android.annotation.TargetApi;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** One process-wide, serial worker, independent of the Android Auto routing watchdog. */
final class CarBluetoothVolumeController {
    interface Protection {
        boolean active();
    }

    // The singleton retains only the application context. A retired service guard is released
    // after its owned cleanup, while its Assistant grace is held independently by a timestamp.
    @SuppressLint("StaticFieldLeak")
    private static CarBluetoothVolumeController instance;
    private static final long INVENTORY_TIMEOUT_MS = 3000L;
    private static final String INVENTORY_COMMAND =
            "/system/bin/settings --user 0 get secure audio_device_inventory";
    private final Context context;
    private final AudioManager audioManager;
    private final UserManager userManager;
    private final SharedPreferences preferences;
    private final RootShell root = new RootShell();
    private final Object leaseLock = new Object();
    private final File leaseFile;
    private long commandGeneration;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "aaarp-car-volume");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final CarMediaVolumeSession session;
    // Retain the listener strongly; SharedPreferences otherwise holds a weak reference.
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;
    private volatile Object owner;
    private volatile boolean running;
    private volatile Protection protection = () -> false;
    private volatile long stopProtectionUntilElapsed;
    private String lastStatus;
    private volatile String diagnosticStatus = "not active";

    static synchronized String currentStatus() {
        return instance == null ? "not started" : instance.diagnosticStatus;
    }

    static synchronized CarBluetoothVolumeController get(Context context) {
        if (instance == null) {
            instance = new CarBluetoothVolumeController(context.getApplicationContext());
        }
        return instance;
    }

    private CarBluetoothVolumeController(Context context) {
        this.context = context;
        audioManager = context.getSystemService(AudioManager.class);
        userManager = context.getSystemService(UserManager.class);
        leaseFile = new File(context.getFilesDir(), "car-volume-command-lease");
        preferences = AppPrefs.get(context);
        // This is an ownership journal, deliberately outside exported/restored app settings.
        SharedPreferences journal = context.getSharedPreferences("aaarp_car_volume_session", 0);
        session = new CarMediaVolumeSession(new CarMediaVolumeSession.StateStore() {
            @Override public String load() {
                return journal.getString("state", "");
            }

            @Override public boolean save(String encodedState) {
                SharedPreferences.Editor editor = journal.edit();
                if (encodedState == null || encodedState.length() == 0) {
                    editor.remove("state");
                } else {
                    editor.putString("state", encodedState);
                }
                return editor.commit();
            }
        });
        preferenceListener = (prefs, key) -> {
            if (key == null || AppPrefs.MAX_MEDIA_VOLUME_FOR_CAR_BLUETOOTH.equals(key)
                    || AppPrefs.USE_ROOT.equals(key) || AppPrefs.MONITOR_ENABLED.equals(key)) {
                revokeCommand();
                requestRefresh();
            }
        };
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        worker.scheduleWithFixedDelay(this::tickSafely, 0L, 3L, TimeUnit.SECONDS);
    }

    synchronized void start(Object owner, Protection protection) {
        revokeCommand();
        this.owner = owner;
        this.protection = protection;
        running = true;
        requestRefresh();
    }

    synchronized void stop(Object owner) {
        if (this.owner == owner) {
            if (protectedAudio()) {
                // onDestroy clears the service's Assistant state next. Preserve its existing
                // grace for deferred cleanup; live platform state is checked independently.
                stopProtectionUntilElapsed = SystemClock.elapsedRealtime() + 12000L;
            }
            running = false;
            revokeCommand();
            requestRefresh();
        }
    }

    void requestRefresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            worker.execute(() -> {
                refreshQueued.set(false);
                tickSafely();
            });
        }
    }

    /** Called off the main thread before a settings import can replace the controls. */
    void awaitCleanupForSettingsRestore() throws IOException {
        running = false;
        revokeCommand();
        Future<?> cleanup = worker.submit(() -> {
            long until = SystemClock.elapsedRealtime() + 12000L;
            do {
                tickSafely();
                if (!session.hasPendingRestore()) {
                    return;
                }
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Car volume cleanup interrupted", error);
                }
            } while (SystemClock.elapsedRealtime() < until);
            if (session.hasPendingRestore()) {
                throw new IllegalStateException("Car media-volume cleanup is pending: "
                        + session.describe());
            }
        });
        try {
            cleanup.get(15L, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted during car media-volume cleanup.", error);
        } catch (ExecutionException | TimeoutException error) {
            throw new IOException("Could not verify car media-volume cleanup before restore.", error);
        }
    }

    private boolean enabled() {
        return running && !RoutingMonitorService.settingsRestoreActive()
                && preferences.getBoolean(AppPrefs.MONITOR_ENABLED, false)
                && preferences.getBoolean(AppPrefs.USE_ROOT, false)
                && preferences.getBoolean(AppPrefs.MAX_MEDIA_VOLUME_FOR_CAR_BLUETOOTH, false);
    }

    private boolean protectedAudio() {
        try {
            return SystemClock.elapsedRealtime() < stopProtectionUntilElapsed || protection.active()
                    || platformAudioProtected();
        } catch (RuntimeException error) {
            return true;
        }
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private boolean platformAudioProtected() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || audioManager == null
                || userManager == null || Process.myUid() >= 100000
                || !userManager.isSystemUser() || !userManager.isUserForeground()
                || audioManager.getMode() != AudioManager.MODE_NORMAL) {
            return true;
        }
        List<AudioPlaybackConfiguration> configurations =
                audioManager.getActivePlaybackConfigurations();
        if (configurations == null) {
            return true;
        }
        // An ordinary app receives active configurations, unlike a privileged root client
        // which can also receive inactive players. No hidden activity API is needed here.
        for (AudioPlaybackConfiguration configuration : configurations) {
            if (configuration == null || configuration.getAudioAttributes() == null) {
                return true;
            }
            int usage = configuration.getAudioAttributes().getUsage();
            if (usage == AudioAttributes.USAGE_ASSISTANT
                    || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION
                    || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
                    || usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE) {
                return true;
            }
        }
        return false;
    }

    private void tickSafely() {
        try {
            if (!enabled() && !session.hasPendingRestore()) {
                synchronized (this) {
                    if (!running) {
                        owner = null;
                        protection = () -> false;
                    }
                }
                diagnosticStatus = "disabled; no owned media-volume change";
                return;
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                return;
            }
            // Do not even probe categories while a call/Assistant session is protected.
            // In particular, never create a transient root AudioSystem client: its death
            // can release UID-0 call audio resources on the affected Android build.
            if (protectedAudio()) {
                session.update(CarMediaVolumeSession.Snapshot.unavailable(), enabled(), true,
                        this::compareAndSet);
                diagnosticStatus = "deferred during protected audio; " + session.describe();
                return;
            }
            AppSnapshot readback = readAppSnapshot();
            String event = session.update(readback.snapshot, enabled(), protectedAudio(),
                    this::compareAndSet);
            diagnosticStatus = "enabled=" + enabled() + " " + session.describe()
                    + " readableRoute=" + readback.snapshot.readable;
            if (event != null) {
                log(event);
            }
            lastStatus = null;
        } catch (RuntimeException error) {
            session.update(CarMediaVolumeSession.Snapshot.unavailable(), enabled(), true,
                    this::compareAndSet);
            String status = "Car volume worker failed safely: " + error.getClass().getSimpleName()
                    + ": " + error.getMessage();
            diagnosticStatus = status + "; " + session.describe();
            if (!status.equals(lastStatus)) {
                log(status);
            }
            lastStatus = status;
        }
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private boolean compareAndSet(CarMediaVolumeSession.Snapshot expected, int desired) {
        final long generation;
        synchronized (leaseLock) {
            generation = commandGeneration;
        }
        boolean dispatched = false;
        boolean verified = false;
        try {
            if (protectedAudio()) {
                return false;
            }
            // Refresh saved categories and verify the exact route/volume after that root
            // read. Every AudioManager call remains in the normal, long-lived app process.
            AppSnapshot before = readAppSnapshot();
            if (!CarVolumeMutationPolicy.permits(expected, before.snapshot, desired, enabled(),
                    protectedAudio(), audioManager.isVolumeFixed())) {
                return false;
            }
            synchronized (leaseLock) {
                AppSnapshot confirmed = currentAppSnapshot(before.categories);
                if (generation != commandGeneration
                        || !CarVolumeMutationPolicy.permits(expected, confirmed.snapshot, desired,
                                enabled(), protectedAudio(), audioManager.isVolumeFixed())) {
                    return false;
                }
                // Stop/disable revokes this generation under the same lock. There is one
                // public media-stream write, with no root helper or fallback retry.
                dispatched = true;
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, desired, 0);
            }
            AppSnapshot after = currentAppSnapshot(before.categories);
            verified = after.snapshot.routeKey.equals(expected.routeKey)
                    && after.snapshot.maxVolume == expected.maxVolume
                    && after.snapshot.volume == desired && !protectedAudio();
            return verified;
        } catch (RuntimeException error) {
            return false;
        } finally {
            log("Car media-volume request " + expected.volume + " -> " + desired
                    + " dispatched=" + dispatched + " verified=" + verified);
        }
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private AppSnapshot readAppSnapshot() {
        if (protectedAudio()) {
            throw new IllegalStateException("Protected audio is active");
        }
        String route = currentMediaRoute();
        BluetoothAudioDeviceCategories categories = BluetoothAudioDeviceCategories.parse(null);
        if (isBluetoothMediaRoute(route)) {
            if (protectedAudio()) {
                throw new IllegalStateException("Protected audio began before category read");
            }
            RootShell.ShellResult result = root.run(INVENTORY_COMMAND, INVENTORY_TIMEOUT_MS);
            categories = result.success ? BluetoothAudioDeviceCategories.parse(result.output)
                    : BluetoothAudioDeviceCategories.parse(null);
            if (!categories.isReadable()) {
                throw new IllegalStateException("Saved Bluetooth audio categories unavailable");
            }
        }
        AppSnapshot snapshot = currentAppSnapshot(categories);
        if (!route.equals(snapshot.snapshot.routeKey)) {
            throw new IllegalStateException("Media route changed during category read");
        }
        return snapshot;
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private AppSnapshot currentAppSnapshot(BluetoothAudioDeviceCategories categories) {
        if (protectedAudio()) {
            throw new IllegalStateException("Protected audio is active");
        }
        String route = currentMediaRoute();
        int maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (isBluetoothMediaRoute(route) && !categories.isReadable()) {
            throw new IllegalStateException("Bluetooth audio category is unknown");
        }
        if (protectedAudio() || !route.equals(currentMediaRoute())) {
            throw new IllegalStateException("Protected audio or media route changed during read");
        }
        String address = route.substring(route.indexOf(':') + 1);
        CarMediaVolumeSession.Snapshot snapshot = new CarMediaVolumeSession.Snapshot(route,
                isBluetoothMediaRoute(route) && categories.isCar(address), volume, maximum);
        if (!snapshot.readable) {
            throw new IllegalStateException("Unrecognized media-volume bounds");
        }
        return new AppSnapshot(snapshot, categories);
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private String currentMediaRoute() {
        AudioAttributes media = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        List<AudioDeviceInfo> devices = audioManager.getAudioDevicesForAttributes(media);
        if (devices == null || devices.size() != 1) {
            throw new IllegalStateException("Exactly one media output is required");
        }
        AudioDeviceInfo device = devices.get(0);
        int type = device == null ? 0 : device.getType();
        if (device == null || !device.isSink() || type <= 0
                || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
            throw new IllegalStateException("Unsupported media output");
        }
        String address = device.getAddress() == null ? "" : device.getAddress();
        String route = type + ":" + address;
        if (isBluetoothMediaRoute(route)) {
            address = BluetoothAudioDeviceCategories.normalizeAddress(address);
            if (address.isEmpty() || "00:00:00:00:00:00".equals(address)
                    || "02:00:00:00:00:00".equals(address)
                    || "FF:FF:FF:FF:FF:FF".equals(address)) {
                throw new IllegalStateException("Bluetooth media address unavailable");
            }
            route = type + ":" + address;
        }
        if (route.length() > 256 || route.indexOf('\n') >= 0 || route.indexOf('\r') >= 0
                || route.indexOf('|') >= 0) {
            throw new IllegalStateException("Unrecognized media route key");
        }
        return route;
    }

    private static boolean isBluetoothMediaRoute(String route) {
        return route.startsWith("8:") || route.startsWith("26:") || route.startsWith("27:");
    }

    private static final class AppSnapshot {
        final CarMediaVolumeSession.Snapshot snapshot;
        final BluetoothAudioDeviceCategories categories;

        AppSnapshot(CarMediaVolumeSession.Snapshot snapshot,
                    BluetoothAudioDeviceCategories categories) {
            this.snapshot = snapshot;
            this.categories = categories;
        }
    }

    static synchronized void cancelPendingCommand() {
        if (instance != null) {
            instance.revokeCommand();
        }
    }

    private void revokeCommand() {
        synchronized (leaseLock) {
            commandGeneration++;
            // Revoke a lease left by the old implementation as well. New writes use the
            // generation above and never launch its transient root AudioManager helper.
            if (leaseFile.exists() && !leaseFile.delete()) {
                // Truncation is a second revocation path. If storage itself fails, the root
                // helper still refuses mutation after the short elapsed-time deadline.
                try (FileOutputStream revoked = new FileOutputStream(leaseFile)) {
                    revoked.write(new byte[0]);
                } catch (IOException error) {
                    log("Car volume cancellation lease could not be revoked; expiry remains active.");
                }
            }
        }
    }

    static boolean hasChangedMarker(String output) {
        if (output == null) {
            return false;
        }
        for (String line : output.split("\\r?\\n")) {
            if ("AAARP_CAR_VOLUME_CHANGED".equals(line)) {
                return true;
            }
        }
        return false;
    }

    private void log(String text) {
        AutoLogWriter.append(context, text);
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    static Readback parseReadback(String output) {
        if (output == null || output.length() > 8192) {
            return Readback.unavailable();
        }
        Readback parsed = null;
        for (String line : output.split("\\r?\\n")) {
            if (!line.startsWith("AAARP_CAR_VOLUME_V1|")) {
                continue;
            }
            if (parsed != null) {
                return Readback.unavailable();
            }
            String[] fields = line.split("\\|", -1);
            if (fields.length != 7) {
                return Readback.unavailable();
            }
            try {
                String route = new String(Base64.getUrlDecoder().decode(fields[1]),
                        StandardCharsets.UTF_8);
                if (!route.matches("[0-9]{1,2}:[^|\\r\\n]{0,256}")
                        || !flag(fields[4]) || !flag(fields[5]) || !flag(fields[6])) {
                    return Readback.unavailable();
                }
                int type = Integer.parseInt(route.substring(0, route.indexOf(':')));
                boolean bluetooth = type == 8 || type == 26 || type == 27;
                if ((bluetooth && (!"1".equals(fields[6])
                        || BluetoothAudioDeviceCategories.normalizeAddress(
                                route.substring(route.indexOf(':') + 1)).length() == 0))
                        || ("1".equals(fields[5]) && !bluetooth) || type == 7 || type <= 0) {
                    return Readback.unavailable();
                }
                CarMediaVolumeSession.Snapshot snapshot = new CarMediaVolumeSession.Snapshot(
                        route, "1".equals(fields[5]), Integer.parseInt(fields[2]),
                        Integer.parseInt(fields[3]));
                if (!snapshot.readable) {
                    return Readback.unavailable();
                }
                parsed = new Readback(snapshot, "1".equals(fields[4]));
            } catch (IllegalArgumentException error) {
                return Readback.unavailable();
            }
        }
        return parsed == null ? Readback.unavailable() : parsed;
    }

    private static boolean flag(String text) {
        return "0".equals(text) || "1".equals(text);
    }

    static final class Readback {
        final CarMediaVolumeSession.Snapshot snapshot;
        final boolean protectedAudio;

        Readback(CarMediaVolumeSession.Snapshot snapshot, boolean protectedAudio) {
            this.snapshot = snapshot;
            this.protectedAudio = protectedAudio;
        }

        static Readback unavailable() {
            return new Readback(CarMediaVolumeSession.Snapshot.unavailable(), true);
        }
    }
}
