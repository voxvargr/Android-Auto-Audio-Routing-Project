package dev.voxvargr.aaarp;

/**
 * Serial, route-scoped ownership for the optional Bluetooth-car volume action.
 *
 * <p>This class never discovers routes or changes audio directly. The backend must compare the
 * current route and volume with the supplied snapshot, recheck call/Assistant protection, and
 * verify the result. A failed increase is deliberately not retried during that car connection.
 * Unknown routes and protected audio defer cleanup rather than inventing a disconnect.</p>
 */
final class CarMediaVolumeSession {
    interface Backend {
        boolean compareAndSet(Snapshot expected, int desiredVolume);
    }

    /** The Android adapter uses a separate, private preference file, excluded from settings backup. */
    interface StateStore {
        String load();

        boolean save(String encodedState);
    }

    static final class Snapshot {
        final boolean readable;
        final String routeKey;
        final boolean car;
        final int volume;
        final int maxVolume;

        Snapshot(String routeKey, boolean car, int volume, int maxVolume) {
            this.readable = validRouteKey(routeKey)
                    && maxVolume > 0 && volume >= 0 && volume <= maxVolume;
            this.routeKey = this.readable ? routeKey : "";
            this.car = this.readable && car;
            this.volume = this.readable ? volume : -1;
            this.maxVolume = this.readable ? maxVolume : -1;
        }

        static Snapshot unavailable() {
            return new Snapshot("", false, -1, -1);
        }
    }

    private final StateStore store;
    private CarState active;
    private Snapshot normalBaseline;
    private Snapshot stableCandidate;
    private int stableSamples;
    private boolean storedStateUnreadable;

    CarMediaVolumeSession() {
        this(null);
    }

    CarMediaVolumeSession(StateStore store) {
        this.store = store;
        if (store == null) {
            return;
        }
        try {
            String encoded = store.load();
            if (encoded != null && !encoded.isEmpty()) {
                active = decode(encoded);
                storedStateUnreadable = active == null;
            }
        } catch (RuntimeException error) {
            storedStateUnreadable = true;
        }
    }

    /**
     * Called only by one serialized worker. Pass {@code enabled=false} for Stop/disable cleanup;
     * continue calling while {@link #hasPendingRestore()} is true. Restores only decrease a value
     * still matching AAARP's owned maximum; an unrelated or manually changed volume is preserved.
     */
    String update(Snapshot snapshot, boolean enabled, boolean protectedAudio, Backend backend) {
        if (storedStateUnreadable) {
            return "Bluetooth car volume skipped: saved ownership state is unreadable";
        }
        if (snapshot == null || !snapshot.readable || protectedAudio) {
            stableCandidate = null;
            stableSamples = 0;
            return null;
        }
        observeStableSnapshot(snapshot);

        if (active != null && active.routeKey.equals(snapshot.routeKey)) {
            if ((active.ownsCarVolume || active.restoreNormal)
                    && (snapshot.volume != active.maxVolume
                    || snapshot.maxVolume != active.maxVolume)) {
                CarState released = active.withoutOwnership();
                if (!persist(released)) {
                    // Keep the runtime ownership released even when storage is unavailable.
                    // No later update in this process may fight a user's explicit adjustment.
                    active = released;
                    return "Bluetooth car volume left manual adjustment alone; checkpoint failed";
                }
                active = released;
                return "Bluetooth car volume left manual adjustment alone";
            }
            // Changing this same device from Car to another category also retires our change.
            if ((!enabled || !snapshot.car) && stableSamples >= 2) {
                return finishOnCar(snapshot, backend);
            }
            return null;
        }

        if (stableSamples < 2) {
            return null;
        }
        if (active != null) {
            if (enabled && snapshot.car) {
                // Consecutive car routes share the original ordinary-output baseline.
                return begin(snapshot, active.normalBaseline, active.restoreNormal, backend);
            }
            return finishLeavingCar(snapshot, backend);
        }
        if (!snapshot.car) {
            normalBaseline = snapshot;
            return null;
        }
        if (enabled) {
            return begin(snapshot, normalBaseline, false, backend);
        }
        return null;
    }

    boolean hasPendingRestore() {
        // An unreadable journal cannot certify that a prior volume change was cleaned up.
        // Keep the settings-restore barrier closed rather than reporting unknown state as clean.
        return storedStateUnreadable
                || (active != null && (active.ownsCarVolume || active.restoreNormal));
    }

    String describe() {
        if (storedStateUnreadable) {
            return "saved-state-unreadable";
        }
        if (active == null) {
            return "idle";
        }
        return "car=" + active.routeKey + " ownsCarVolume=" + active.ownsCarVolume
                + " restoreNormal=" + active.restoreNormal;
    }

    private String begin(Snapshot snapshot, Snapshot baseline, boolean carryNormalRestore,
                         Backend backend) {
        boolean raise = snapshot.volume < snapshot.maxVolume;
        CarState next = new CarState(snapshot.routeKey, snapshot.volume, snapshot.maxVolume,
                raise, raise || carryNormalRestore, baseline);
        // Save even when already at maximum: the attempted marker prevents a process restart
        // from undoing a manual volume reduction made during this same connection.
        if (!persist(next)) {
            return "Bluetooth car volume skipped: could not save ownership before increase";
        }
        active = next;
        if (!raise) {
            return "Bluetooth car volume already at maximum; connection recorded";
        }
        boolean verified = compareAndSet(backend, snapshot, snapshot.maxVolume);
        return "Bluetooth car media maximum " + (verified ? "verified" : "not verified")
                + "; no repeated increase during this connection";
    }

    private String finishOnCar(Snapshot snapshot, Backend backend) {
        if (active.ownsCarVolume && snapshot.volume == active.maxVolume
                && active.originalCarVolume < snapshot.volume) {
            if (!compareAndSet(backend, snapshot, active.originalCarVolume)) {
                return "Bluetooth car volume cleanup pending: restore not verified";
            }
        }
        return clearActive("Bluetooth car volume released on Stop/disable");
    }

    private String finishLeavingCar(Snapshot snapshot, Backend backend) {
        Snapshot baseline = active.normalBaseline;
        boolean restore = !snapshot.car && active.restoreNormal && baseline != null
                && baseline.routeKey.equals(snapshot.routeKey)
                && snapshot.maxVolume == baseline.maxVolume
                && snapshot.volume == active.maxVolume
                && baseline.volume < snapshot.volume;
        if (restore && !compareAndSet(backend, snapshot, baseline.volume)) {
            return "Bluetooth car volume cleanup pending: ordinary-output restore not verified";
        }
        Snapshot nextBaseline = restore
                ? new Snapshot(snapshot.routeKey, false, baseline.volume, snapshot.maxVolume)
                : snapshot;
        String event = clearActive(restore
                ? "Bluetooth car volume restored previous ordinary-output level"
                : "Bluetooth car volume released; existing output volume preserved");
        if (active == null && !nextBaseline.car) {
            normalBaseline = nextBaseline;
        }
        return event;
    }

    private String clearActive(String event) {
        if (!persist(null)) {
            return "Bluetooth car volume cleanup checkpoint pending";
        }
        active = null;
        return event;
    }

    private void observeStableSnapshot(Snapshot snapshot) {
        if (stableCandidate != null && stableCandidate.routeKey.equals(snapshot.routeKey)
                && stableCandidate.car == snapshot.car
                && stableCandidate.volume == snapshot.volume
                && stableCandidate.maxVolume == snapshot.maxVolume) {
            stableSamples = Math.min(2, stableSamples + 1);
        } else {
            stableCandidate = snapshot;
            stableSamples = 1;
        }
    }

    private static boolean compareAndSet(Backend backend, Snapshot snapshot, int desired) {
        if (backend == null) {
            return false;
        }
        try {
            return backend.compareAndSet(snapshot, desired);
        } catch (RuntimeException error) {
            return false;
        }
    }

    private boolean persist(CarState state) {
        if (store == null) {
            return true;
        }
        try {
            return store.save(state == null ? "" : encode(state));
        } catch (RuntimeException error) {
            return false;
        }
    }

    private static String encode(CarState state) {
        Snapshot baseline = state.normalBaseline;
        return "1|" + state.routeKey + "|" + state.originalCarVolume + "|" + state.maxVolume
                + "|" + (state.ownsCarVolume ? "1" : "0")
                + "|" + (state.restoreNormal ? "1" : "0")
                + "|" + (baseline == null ? "" : baseline.routeKey)
                + "|" + (baseline == null ? -1 : baseline.volume)
                + "|" + (baseline == null ? -1 : baseline.maxVolume);
    }

    private static CarState decode(String encoded) {
        String[] fields = encoded.split("\\|", -1);
        if (fields.length != 9 || !"1".equals(fields[0]) || !validRouteKey(fields[1])
                || !("0".equals(fields[4]) || "1".equals(fields[4]))
                || !("0".equals(fields[5]) || "1".equals(fields[5]))) {
            return null;
        }
        try {
            int original = Integer.parseInt(fields[2]);
            int max = Integer.parseInt(fields[3]);
            Snapshot car = new Snapshot(fields[1], true, original, max);
            if (!car.readable || ("1".equals(fields[4]) && original >= max)) {
                return null;
            }
            int baselineVolume = Integer.parseInt(fields[7]);
            int baselineMax = Integer.parseInt(fields[8]);
            Snapshot baseline = null;
            if (!fields[6].isEmpty()) {
                baseline = new Snapshot(fields[6], false, baselineVolume, baselineMax);
                if (!baseline.readable || fields[1].equals(fields[6])) {
                    return null;
                }
            } else if (baselineVolume != -1 || baselineMax != -1) {
                return null;
            }
            return new CarState(fields[1], original, max,
                    "1".equals(fields[4]), "1".equals(fields[5]), baseline);
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static boolean validRouteKey(String value) {
        return value != null && !value.isEmpty() && value.length() <= 256
                && value.equals(value.trim()) && value.indexOf('|') < 0
                && value.indexOf('\r') < 0 && value.indexOf('\n') < 0;
    }

    private static final class CarState {
        final String routeKey;
        final int originalCarVolume;
        final int maxVolume;
        final boolean ownsCarVolume;
        final boolean restoreNormal;
        final Snapshot normalBaseline;

        CarState(String routeKey, int originalCarVolume, int maxVolume,
                 boolean ownsCarVolume, boolean restoreNormal, Snapshot normalBaseline) {
            this.routeKey = routeKey;
            this.originalCarVolume = originalCarVolume;
            this.maxVolume = maxVolume;
            this.ownsCarVolume = ownsCarVolume;
            this.restoreNormal = restoreNormal;
            this.normalBaseline = normalBaseline;
        }

        CarState withoutOwnership() {
            return new CarState(routeKey, originalCarVolume, maxVolume, false, false,
                    normalBaseline);
        }
    }
}
