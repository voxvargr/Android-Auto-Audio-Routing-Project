package dev.voxvargr.aaarp;

/** Final route/volume comparison for the app-process car-volume write. */
final class CarVolumeMutationPolicy {
    private CarVolumeMutationPolicy() {
    }

    static boolean permits(CarMediaVolumeSession.Snapshot expected,
                           CarMediaVolumeSession.Snapshot current,
                           int desired, boolean enabled, boolean protectedAudio,
                           boolean volumeFixed) {
        if (expected == null || current == null || !expected.readable || !current.readable
                || protectedAudio || volumeFixed
                || !expected.routeKey.equals(current.routeKey)
                || expected.volume != current.volume || expected.maxVolume != current.maxVolume
                || desired < 0 || desired > current.maxVolume || desired == current.volume) {
            return false;
        }
        return desired < current.volume
                || (enabled && expected.car && current.car && desired == current.maxVolume);
    }
}
