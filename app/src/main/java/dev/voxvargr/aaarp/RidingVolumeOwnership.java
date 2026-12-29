package dev.voxvargr.aaarp;

/** Pure decisions for a downward-only restoration of a verified riding-volume lease. */
final class RidingVolumeOwnership {
    private RidingVolumeOwnership() { }

    /** A rider's reduction can lower the baseline; it must never be undone at the next stop. */
    static int baselineAfterManual(int base, int chosen) {
        if (chosen < 0) return base;
        return base < 0 ? chosen : Math.min(base, chosen);
    }

    /**
     * Returns the owned baseline only for the exact route, unchanged bounds and an expected
     * volume. Both the last verified index and a journaled in-flight index are recognized:
     * a process can die either before or after dispatching that pending write. A different
     * index belongs to another actor. A restoration can only reduce volume or do nothing.
     * Call/Assistant/settings lifecycle authorization remains the caller's responsibility.
     */
    static int restorationTarget(String ownedRoute, String currentRoute, int base,
                                 int last, int pending, int storedMinimum, int storedMaximum,
                                 int actualMinimum, int actualMaximum, int currentVolume) {
        if (ownedRoute == null || ownedRoute.isEmpty() || !ownedRoute.equals(currentRoute)
                || actualMinimum < 0 || actualMaximum <= actualMinimum
                || storedMinimum != actualMinimum || storedMaximum != actualMaximum
                || !inBounds(base, actualMinimum, actualMaximum)
                || !inBounds(last, actualMinimum, actualMaximum)
                || (pending != -1 && !inBounds(pending, actualMinimum, actualMaximum))
                || !inBounds(currentVolume, actualMinimum, actualMaximum)
                || base > currentVolume
                || (currentVolume != last && currentVolume != pending)) {
            return -1;
        }
        return base;
    }

    private static boolean inBounds(int index, int minimum, int maximum) {
        return index >= minimum && index <= maximum;
    }
}
