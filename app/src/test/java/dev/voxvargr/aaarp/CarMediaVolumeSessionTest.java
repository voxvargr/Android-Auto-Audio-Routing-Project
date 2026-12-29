package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public final class CarMediaVolumeSessionTest {
    private static final String SPEAKER = "2:";
    private static final String CAR = "8:88:49:2D:50:BF:4C";
    private static final String SECOND_CAR = "8:1C:50:1E:8C:4D:8A";
    private static final String HEADPHONES = "8:B8:84:11:18:D6:DF";

    @Test
    public void stableCarRoute_increasesExactlyOnceAndDoesNotForceLaterChanges() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);

        poll(session, audio, true, false);
        assertEquals(0, audio.requests.size());
        poll(session, audio, true, false);
        assertEquals(15, audio.volume);
        assertEquals(1, audio.requests.size());
        for (int i = 0; i < 8; i++) {
            poll(session, audio, true, false);
        }
        audio.volume = 8;
        poll(session, audio, true, false);
        poll(session, audio, true, false);

        assertEquals(8, audio.volume);
        assertEquals(1, audio.requests.size());
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void disconnect_restoresKnownOriginalOutputOnlyIfItInheritedOwnedMaximum() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);
        assertTrue(session.hasPendingRestore());

        audio.route(SPEAKER, false, 15);
        pollTwice(session, audio, true, false);

        assertEquals(5, audio.volume);
        assertEquals(2, audio.requests.size());
        assertFalse(session.hasPendingRestore());
        assertEquals("idle", session.describe());
    }

    @Test
    public void disconnect_nativePerDeviceRestoreIsPreserved() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);

        audio.route(SPEAKER, false, 7);
        pollTwice(session, audio, true, false);

        assertEquals(7, audio.volume);
        assertEquals(1, audio.requests.size());
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void switchingToDifferentHeadphones_doesNotWriteSpeakerBaseline() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);

        audio.route(HEADPHONES, false, 15);
        pollTwice(session, audio, true, false);

        assertEquals(15, audio.volume);
        assertEquals(1, audio.requests.size());
    }

    @Test
    public void stopWhileStillOnCar_restoresCarPreIncreaseVolume() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);

        pollTwice(session, audio, false, false);

        assertEquals(6, audio.volume);
        assertEquals(2, audio.requests.size());
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void manualAdjustment_thenReturnToMax_doesNotBecomeOwnedAgain() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.volume = 9;
        poll(session, audio, true, false);
        audio.volume = 15;
        pollTwice(session, audio, false, false);

        assertEquals(15, audio.volume);
        assertEquals(1, audio.requests.size());
    }

    @Test
    public void sameDeviceChangedFromCarToHeadphones_releasesOwnedMaximum() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.car = false;

        pollTwice(session, audio, true, false);

        assertEquals(6, audio.volume);
        assertFalse(session.hasPendingRestore());
        assertEquals(2, audio.requests.size());
    }

    @Test
    public void unknownRoute_neverBecomesDisconnectOrAuthorizesMutation() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);

        session.update(CarMediaVolumeSession.Snapshot.unavailable(), false, false, audio);
        session.update(null, false, false, audio);

        assertEquals(15, audio.volume);
        assertEquals(1, audio.requests.size());
        assertTrue(session.hasPendingRestore());
        pollTwice(session, audio, false, false);
        assertEquals(6, audio.volume);
    }

    @Test
    public void callOrAssistant_deferInitialIncreaseAndPendingDisconnectCleanup() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, true);
        assertEquals(6, audio.volume);
        pollTwice(session, audio, true, false);
        audio.route(SPEAKER, false, 15);
        pollTwice(session, audio, false, true);
        assertEquals(15, audio.volume);
        assertTrue(session.hasPendingRestore());

        pollTwice(session, audio, false, false);

        assertEquals(5, audio.volume);
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void routeOrVolumeHandshakeChanges_restartStabilityRequirement() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        poll(session, audio, true, false);
        audio.volume = 7;
        poll(session, audio, true, false);
        assertEquals(0, audio.requests.size());

        poll(session, audio, true, false);

        assertEquals(15, audio.volume);
    }

    @Test
    public void failedOrUncertainIncrease_isNeverRetriedForSameConnection() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        audio.reject = true;
        pollTwice(session, audio, true, false);
        assertTrue(session.hasPendingRestore());
        for (int i = 0; i < 10; i++) {
            poll(session, audio, true, false);
        }

        assertEquals(6, audio.volume);
        assertEquals(1, audio.requests.size());
    }

    @Test
    public void uncertainIncreaseThatDidApply_canStillBeRestored() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        audio.returnFalseAfterApplying = true;
        pollTwice(session, audio, true, false);
        assertEquals(15, audio.volume);
        assertTrue(session.hasPendingRestore());
        audio.returnFalseAfterApplying = false;
        pollTwice(session, audio, false, false);

        assertEquals(6, audio.volume);
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void compareAndSetRejectsChangedRoute_thenDoesNotRetryIncrease() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        poll(session, audio, true, false);
        CarMediaVolumeSession.Snapshot stale = audio.snapshot();
        audio.route(SPEAKER, false, 5);

        session.update(stale, true, false, audio);

        assertEquals(5, audio.volume);
        assertEquals(1, audio.requests.size());
        pollTwice(session, audio, true, false);
        assertEquals(5, audio.volume);
    }

    @Test
    public void failedCleanup_retainsOwnershipUntilVerifiedRestore() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.reject = true;
        pollTwice(session, audio, false, false);
        assertEquals(15, audio.volume);
        assertTrue(session.hasPendingRestore());

        audio.reject = false;
        poll(session, audio, false, false);

        assertEquals(6, audio.volume);
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void consecutiveCars_preserveOriginalNormalBaseline() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.route(SECOND_CAR, true, 3);
        pollTwice(session, audio, true, false);
        assertEquals(15, audio.volume);

        audio.route(SPEAKER, false, 15);
        pollTwice(session, audio, true, false);

        assertEquals(5, audio.volume);
        assertEquals(3, audio.requests.size());
    }

    @Test
    public void consecutiveCarsAlreadyAtMax_doNotReplaceBaselineWithForcedMaximum() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.route(SECOND_CAR, true, 15);
        pollTwice(session, audio, true, false);
        audio.route(SPEAKER, false, 15);

        pollTwice(session, audio, true, false);

        assertEquals(5, audio.volume);
        assertEquals(2, audio.requests.size());
    }

    @Test
    public void alreadyAtMax_isNotOwnedAndIsNotLoweredOnStop() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 15);
        pollTwice(session, audio, true, false);
        pollTwice(session, audio, false, false);

        assertEquals(15, audio.volume);
        assertEquals(0, audio.requests.size());
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void noObservedOrdinaryBaseline_doesNotGuessAnotherOutputsVolume() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.route(SPEAKER, false, 15);

        pollTwice(session, audio, true, false);

        assertEquals(15, audio.volume);
        assertEquals(1, audio.requests.size());
    }

    @Test
    public void changedMaximum_doesNotGuessAConversionOrRestore() {
        CarMediaVolumeSession session = new CarMediaVolumeSession();
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        audio.max = 25;
        audio.volume = 25;
        pollTwice(session, audio, false, false);

        assertEquals(25, audio.volume);
        assertEquals(1, audio.requests.size());
    }

    @Test
    public void restart_restoresCheckpointAndNeverIncreasesAgainDuringSameCarSession() {
        FakeStore store = new FakeStore();
        CarMediaVolumeSession session = new CarMediaVolumeSession(store);
        FakeBackend audio = new FakeBackend(SPEAKER, false, 5);
        pollTwice(session, audio, true, false);
        audio.route(CAR, true, 6);
        pollTwice(session, audio, true, false);
        assertNotNull(store.value);
        assertTrue(store.value.startsWith("1|"));

        session = new CarMediaVolumeSession(store);
        pollTwice(session, audio, true, false);
        assertEquals(1, audio.requests.size());
        audio.route(SPEAKER, false, 15);
        pollTwice(session, audio, true, false);

        assertEquals(5, audio.volume);
        assertEquals("", store.value);
    }

    @Test
    public void restart_afterInitialMaxOrManualChange_preservesUserVolume() {
        FakeStore store = new FakeStore();
        CarMediaVolumeSession session = new CarMediaVolumeSession(store);
        FakeBackend audio = new FakeBackend(CAR, true, 15);
        pollTwice(session, audio, true, false);
        audio.volume = 7;

        session = new CarMediaVolumeSession(store);
        pollTwice(session, audio, true, false);

        assertEquals(7, audio.volume);
        assertEquals(0, audio.requests.size());
    }

    @Test
    public void checkpointFailure_preventsAnyIncrease() {
        FakeStore store = new FakeStore();
        store.rejectSaves = true;
        CarMediaVolumeSession session = new CarMediaVolumeSession(store);
        FakeBackend audio = new FakeBackend(CAR, true, 6);
        pollTwice(session, audio, true, false);
        pollTwice(session, audio, true, false);

        assertEquals(6, audio.volume);
        assertEquals(0, audio.requests.size());
        assertFalse(session.hasPendingRestore());
    }

    @Test
    public void checkpointIsCommittedBeforeIncreaseCanBeDispatched() {
        FakeStore store = new FakeStore();
        CarMediaVolumeSession session = new CarMediaVolumeSession(store);
        FakeBackend audio = new FakeBackend(CAR, true, 6) {
            @Override
            public boolean compareAndSet(CarMediaVolumeSession.Snapshot expected, int desired) {
                assertTrue(store.value.startsWith("1|" + CAR + "|6|15|1|1|"));
                return super.compareAndSet(expected, desired);
            }
        };

        pollTwice(session, audio, true, false);

        assertEquals(15, audio.volume);
    }

    @Test
    public void malformedSavedState_failsClosed() {
        String[] invalid = { "broken", "2|8:car|6|15|1|1||-1|-1",
                "1|8:car|16|15|1|1||-1|-1", "1|8:car|6|15|yes|1||-1|-1",
                "1|8:car|6|15|1|1||5|15", "1|8:car|6|15|1|1|8:car|5|15" };
        for (String encoded : invalid) {
            FakeStore store = new FakeStore();
            store.value = encoded;
            CarMediaVolumeSession session = new CarMediaVolumeSession(store);
            FakeBackend audio = new FakeBackend(CAR, true, 6);

            pollTwice(session, audio, true, false);

            assertEquals(encoded, 6, audio.volume);
            assertEquals(encoded, 0, audio.requests.size());
            assertEquals("saved-state-unreadable", session.describe());
            assertTrue("Unreadable ownership cannot certify cleanup", session.hasPendingRestore());
        }
    }

    @Test
    public void invalidSnapshots_areUnreadable() {
        assertFalse(new CarMediaVolumeSession.Snapshot("", true, 1, 15).readable);
        assertFalse(new CarMediaVolumeSession.Snapshot("8:x|other", true, 1, 15).readable);
        assertFalse(new CarMediaVolumeSession.Snapshot(CAR, true, -1, 15).readable);
        assertFalse(new CarMediaVolumeSession.Snapshot(CAR, true, 16, 15).readable);
        assertFalse(new CarMediaVolumeSession.Snapshot(CAR, true, 0, 0).readable);
    }

    private static void poll(CarMediaVolumeSession session, FakeBackend audio,
                             boolean enabled, boolean protectedAudio) {
        session.update(audio.snapshot(), enabled, protectedAudio, audio);
    }

    private static void pollTwice(CarMediaVolumeSession session, FakeBackend audio,
                                  boolean enabled, boolean protectedAudio) {
        poll(session, audio, enabled, protectedAudio);
        poll(session, audio, enabled, protectedAudio);
    }

    private static class FakeBackend implements CarMediaVolumeSession.Backend {
        String routeKey;
        boolean car;
        int volume;
        int max = 15;
        boolean reject;
        boolean returnFalseAfterApplying;
        final List<Integer> requests = new ArrayList<>();

        FakeBackend(String routeKey, boolean car, int volume) {
            route(routeKey, car, volume);
        }

        void route(String nextRoute, boolean isCar, int nextVolume) {
            routeKey = nextRoute;
            car = isCar;
            volume = nextVolume;
        }

        CarMediaVolumeSession.Snapshot snapshot() {
            return new CarMediaVolumeSession.Snapshot(routeKey, car, volume, max);
        }

        @Override
        public boolean compareAndSet(CarMediaVolumeSession.Snapshot expected, int desired) {
            requests.add(desired);
            if (reject || !expected.routeKey.equals(routeKey) || expected.volume != volume
                    || expected.maxVolume != max) {
                return false;
            }
            volume = desired;
            return !returnFalseAfterApplying;
        }
    }

    private static final class FakeStore implements CarMediaVolumeSession.StateStore {
        String value = "";
        boolean rejectSaves;

        @Override
        public String load() {
            return value;
        }

        @Override
        public boolean save(String encodedState) {
            if (rejectSaves) {
                return false;
            }
            value = encodedState;
            return true;
        }
    }
}
