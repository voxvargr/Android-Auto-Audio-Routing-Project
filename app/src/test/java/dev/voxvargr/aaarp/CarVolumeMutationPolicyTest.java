package dev.voxvargr.aaarp;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CarVolumeMutationPolicyTest {
    private static final String CAR = "8:88:49:2D:50:BF:4C";

    @Test public void verifiedCarAllowsOnlyOneIncreaseToMaximum() {
        CarMediaVolumeSession.Snapshot car = snapshot(CAR, true, 5, 25);
        assertTrue(permits(car, car, 25, true, false, false));
        assertFalse(permits(car, car, 24, true, false, false));
        assertFalse(permits(car, car, 26, true, false, false));
        assertFalse(permits(car, car, 5, true, false, false));
    }

    @Test public void callAssistantAndFixedVolumeAlwaysRejectWrites() {
        CarMediaVolumeSession.Snapshot car = snapshot(CAR, true, 5, 25);
        assertFalse(permits(car, car, 25, true, true, false));
        assertFalse(permits(car, car, 25, true, false, true));
        assertFalse(permits(car, car, 3, false, true, false));
        assertFalse(permits(car, car, 3, false, false, true));
    }

    @Test public void routeManualVolumeAndBoundsChangesCancelThePendingWrite() {
        CarMediaVolumeSession.Snapshot car = snapshot(CAR, true, 5, 25);
        assertFalse(permits(car, snapshot("8:B8:84:11:18:D6:DF", false, 5, 25),
                25, true, false, false));
        assertFalse(permits(car, snapshot(CAR, true, 6, 25), 25, true, false, false));
        assertFalse(permits(car, snapshot(CAR, true, 5, 30), 25, true, false, false));
    }

    @Test public void lostCarCategoryOrDisabledOptionCannotAuthorizeAnIncrease() {
        CarMediaVolumeSession.Snapshot car = snapshot(CAR, true, 5, 25);
        assertFalse(permits(car, snapshot(CAR, false, 5, 25), 25, true, false, false));
        assertFalse(permits(snapshot(CAR, false, 5, 25), car, 25, true, false, false));
        assertFalse(permits(car, car, 25, false, false, false));
    }

    @Test public void ownedCleanupCanLowerSameRouteAfterDisableOrCategoryChange() {
        CarMediaVolumeSession.Snapshot owned = snapshot(CAR, true, 25, 25);
        assertTrue(permits(owned, snapshot(CAR, false, 25, 25), 5, false, false, false));
        CarMediaVolumeSession.Snapshot speaker = snapshot("2:", false, 25, 25);
        assertTrue(permits(speaker, speaker, 8, false, false, false));
        assertFalse(permits(speaker, speaker, 26, false, false, false));
        assertFalse(permits(speaker, speaker, -1, false, false, false));
    }

    @Test public void unknownSnapshotsCannotAuthorizeAnything() {
        CarMediaVolumeSession.Snapshot car = snapshot(CAR, true, 5, 25);
        assertFalse(permits(null, car, 25, true, false, false));
        assertFalse(permits(car, null, 25, true, false, false));
        assertFalse(permits(car, CarMediaVolumeSession.Snapshot.unavailable(),
                25, true, false, false));
        assertFalse(permits(CarMediaVolumeSession.Snapshot.unavailable(), car,
                25, true, false, false));
    }

    private static CarMediaVolumeSession.Snapshot snapshot(
            String route, boolean car, int volume, int maximum) {
        return new CarMediaVolumeSession.Snapshot(route, car, volume, maximum);
    }

    private static boolean permits(CarMediaVolumeSession.Snapshot expected,
                                   CarMediaVolumeSession.Snapshot current,
                                   int desired, boolean enabled, boolean protectedAudio,
                                   boolean volumeFixed) {
        return CarVolumeMutationPolicy.permits(expected, current, desired, enabled,
                protectedAudio, volumeFixed);
    }
}
