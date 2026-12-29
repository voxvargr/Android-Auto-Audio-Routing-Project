package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class RidingVolumeOwnershipTest {
    private static final String HELMET = "8:11:22:33:44:55:66";
    private static final String OTHER = "8:22:33:44:55:66:77";

    @Test
    public void manualReductionLowersBaselineAndCannotBeRaisedAtTheNextStop() {
        int base = RidingVolumeOwnership.baselineAfterManual(9, 6);
        assertEquals(6, base);
        assertEquals(6, RidingVolumeCurve.target(base, 0, 15, 0f, 0.1f, 0.2f, 0.8f));
        assertEquals(6, RidingVolumeCurve.target(base, 0, 15, Float.NaN, 0.1f, 0.2f, 0.8f));
    }

    @Test
    public void manualHighSpeedIncreaseDoesNotPromoteAnAutomaticBoostIntoTheBaseline() {
        assertEquals(7, RidingVolumeOwnership.baselineAfterManual(7, 11));
        assertEquals(0, RidingVolumeOwnership.baselineAfterManual(7, 0));
        assertEquals(7, RidingVolumeOwnership.baselineAfterManual(7, -1));
        assertEquals(7, RidingVolumeOwnership.baselineAfterManual(-1, 7));
    }

    @Test
    public void failedPendingIncreaseStillAllowsRemovalOfThePriorOwnedIncrease() {
        assertEquals(7, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 15, 10));
    }

    @Test
    public void dispatchedUnverifiedIncreaseAllowsDownwardCleanupOfPendingIndex() {
        assertEquals(7, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 15, 11));
    }

    @Test
    public void unexpectedManualVolumeCannotBeRestoredOver() {
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 15, 9));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 15, 6));
    }

    @Test
    public void restorationNeverRaisesVolumeEvenWhenItsCurrentIndexWasOwned() {
        assertEquals(-1, target(HELMET, HELMET, 11, 10, -1, 0, 15, 0, 15, 10));
        assertEquals(7, target(HELMET, HELMET, 7, 7, -1, 0, 15, 0, 15, 7));
    }

    @Test
    public void anotherOutputAndMissingOutputIdentityAreNeverRestorationTargets() {
        assertEquals(-1, target(HELMET, OTHER, 7, 10, 11, 0, 15, 0, 15, 10));
        assertEquals(-1, target("", "", 7, 10, 11, 0, 15, 0, 15, 10));
        assertEquals(-1, target(null, HELMET, 7, 10, 11, 0, 15, 0, 15, 10));
        assertEquals(-1, target(HELMET, null, 7, 10, 11, 0, 15, 0, 15, 10));
    }

    @Test
    public void bothMinimumAndMaximumMustMatchTheJournal() {
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 11, 0, 15, 1, 15, 10));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 20, 10));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 11, 0, 15, 0, 0, 0));
    }

    @Test
    public void malformedOrOutOfBoundsJournalRecordsNeverAuthorizeAWrite() {
        assertEquals(-1, target(HELMET, HELMET, -1, 10, 11, 0, 15, 0, 15, 10));
        assertEquals(-1, target(HELMET, HELMET, 7, -1, 11, 0, 15, 0, 15, 11));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, 16, 0, 15, 0, 15, 10));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, -2, 0, 15, 0, 15, 10));
        assertEquals(-1, target(HELMET, HELMET, 7, 10, -1, 0, 15, 0, 15, 16));
    }

    private static int target(String owner, String current, int base, int last, int pending,
                              int storedMinimum, int storedMaximum, int actualMinimum,
                              int actualMaximum, int volume) {
        return RidingVolumeOwnership.restorationTarget(owner, current, base, last, pending,
                storedMinimum, storedMaximum, actualMinimum, actualMaximum, volume);
    }
}
