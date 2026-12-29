package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class AudioTweakCoordinatorTest {
    @Test
    public void changingSettingsClearsPreviousDuckingBeforeApplyingNewMediaPin() throws Exception {
        Fixture fixture = new Fixture();
        AudioTweakCoordinator.Request before = request("before", true, true);
        AudioTweakCoordinator.Request after = request("after", false, true);
        fixture.coordinator.request(fixture.session, before);
        assertFalse(fixture.coordinator.isApplied(fixture.session, before));
        fixture.executor.runAll();
        assertTrue(fixture.backend.ducking);

        fixture.coordinator.request(fixture.session, after);
        fixture.executor.runAll();
        assertFalse(fixture.backend.ducking);
        assertTrue(fixture.backend.media);
        assertEquals("clear:true:true", fixture.backend.operations.get(1));
        assertTrue(fixture.coordinator.isApplied(fixture.session, after));

        fixture.coordinator.close(fixture.session);
        fixture.executor.runAll();
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertTrue(fixture.coordinator.awaitClean(10L).success);
    }

    @Test
    public void newerRequestsCoalesceWithoutDiscardingExistingCleanup() {
        Fixture fixture = new Fixture();
        fixture.coordinator.request(fixture.session, request("old", true, true));
        fixture.executor.runAll();
        fixture.coordinator.request(fixture.session, request("superseded", true, false));
        AudioTweakCoordinator.Request latest = request("latest", false, true);
        fixture.coordinator.request(fixture.session, latest);
        fixture.executor.runAll();
        assertEquals(3, fixture.backend.operations.size());
        assertEquals("clear:true:true", fixture.backend.operations.get(1));
        assertEquals("apply:latest", fixture.backend.operations.get(2));
        assertFalse(fixture.backend.ducking);
    }

    @Test
    public void stopBeforeQueuedApplyPreventsAnySideEffect() throws Exception {
        Fixture fixture = new Fixture();
        AudioTweakCoordinator.Request request = request("queued", true, true);
        fixture.coordinator.request(fixture.session, request);
        fixture.coordinator.close(fixture.session);
        fixture.executor.runAll();
        assertTrue(fixture.backend.operations.isEmpty());
        fixture.coordinator.request(fixture.session, request);
        assertTrue(fixture.executor.tasks.isEmpty());
        assertTrue(fixture.coordinator.awaitClean(10L).success);
    }

    @Test
    public void stopDuringApplyClearsTheLateResultBeforeWorkerFinishes() throws Exception {
        Fixture fixture = new Fixture();
        fixture.backend.duringApply = () -> fixture.coordinator.close(fixture.session);
        fixture.coordinator.request(fixture.session, request("in-flight", true, true));
        fixture.executor.runAll();
        assertEquals(2, fixture.backend.operations.size());
        assertEquals("clear:true:true", fixture.backend.operations.get(1));
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertTrue(fixture.coordinator.awaitClean(10L).success);
    }

    @Test
    public void failedApplyIsNotActiveAndSameRequestRetriesAfterBackoff() {
        Fixture fixture = new Fixture();
        AudioTweakCoordinator.Request request = request("unavailable", true, true);
        fixture.backend.failApply = true;
        fixture.coordinator.request(fixture.session, request);
        fixture.executor.runAll();
        assertFalse(fixture.coordinator.isApplied(fixture.session, request));
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertFalse(fixture.coordinator.hasOwnedEffects(fixture.session));

        fixture.coordinator.request(fixture.session, request);
        assertTrue(fixture.executor.tasks.isEmpty());
        fixture.clock.now += 1999L;
        fixture.coordinator.request(fixture.session, request);
        assertTrue(fixture.executor.tasks.isEmpty());
        fixture.clock.now++;
        fixture.backend.failApply = false;
        fixture.coordinator.request(fixture.session, request);
        fixture.executor.runAll();
        assertTrue(fixture.coordinator.isApplied(fixture.session, request));
    }

    @Test
    public void failedCleanupRetainsOwnershipAndPreventsNewApplyUntilVerified() throws Exception {
        Fixture fixture = new Fixture();
        fixture.coordinator.request(fixture.session, request("old", true, true));
        fixture.executor.runAll();
        fixture.backend.failClear = true;
        AudioTweakCoordinator.Request next = request("new", false, true);
        fixture.coordinator.request(fixture.session, next);
        fixture.executor.runAll();
        assertTrue(fixture.coordinator.hasOwnedEffects(fixture.session));
        assertFalse(fixture.coordinator.isApplied(fixture.session, next));
        assertEquals(2, fixture.backend.operations.size());
        assertFalse(fixture.coordinator.awaitClean(10L).success);

        fixture.clock.now += 2000L;
        fixture.backend.failClear = false;
        fixture.coordinator.request(fixture.session, next);
        fixture.executor.runAll();
        assertEquals("clear:true:true", fixture.backend.operations.get(2));
        assertEquals("apply:new", fixture.backend.operations.get(3));
        assertFalse(fixture.backend.ducking);
        assertTrue(fixture.coordinator.isApplied(fixture.session, next));
    }

    @Test
    public void failedApplyAndFailedRollbackRemainOwnedAfterStop() throws Exception {
        Fixture fixture = new Fixture();
        fixture.backend.failApply = true;
        fixture.backend.failClear = true;
        fixture.coordinator.request(fixture.session, request("partial", true, true));
        fixture.executor.runAll();
        fixture.coordinator.close(fixture.session);
        fixture.executor.runAll();
        assertTrue(fixture.coordinator.hasOwnedEffects(fixture.session));
        assertFalse(fixture.coordinator.awaitClean(10L).success);
        fixture.clock.now += 2000L;
        fixture.backend.failClear = false;
        fixture.coordinator.clear(fixture.session);
        fixture.executor.runAll();
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertTrue(fixture.coordinator.awaitClean(10L).success);
    }

    @Test
    public void stoppedSessionRetriesFailedCleanupWithoutAnotherClientRequest() throws Exception {
        Fixture fixture = new Fixture();
        fixture.coordinator.request(fixture.session, request("stop-retry", true, true));
        fixture.executor.runAll();
        fixture.backend.failClear = true;
        fixture.coordinator.close(fixture.session);
        fixture.executor.runAll();
        assertTrue(fixture.coordinator.hasOwnedEffects(fixture.session));
        assertFalse(fixture.coordinator.awaitClean(1L).success);

        fixture.backend.failClear = false;
        fixture.clock.now += 1999L;
        fixture.scheduler.runDue();
        assertTrue(fixture.executor.tasks.isEmpty());
        fixture.clock.now++;
        fixture.scheduler.runDue();
        fixture.executor.runAll();
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertTrue(fixture.coordinator.awaitClean(10L).success);
    }

    @Test
    public void retiredServiceCleanupPrecedesNewServiceAndCannotClearItsStateLater() {
        Fixture fixture = new Fixture();
        fixture.coordinator.request(fixture.session, request("old-service", true, true));
        fixture.executor.runAll();
        FakeBackend replacement = new FakeBackend();
        AudioTweakCoordinator.Session newSession = fixture.coordinator.openSession(replacement);
        AudioTweakCoordinator.Request next = request("new-service", false, true);
        fixture.coordinator.close(fixture.session);
        fixture.coordinator.request(newSession, next);
        fixture.executor.runAll();
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertTrue(replacement.media);
        assertTrue(fixture.coordinator.isApplied(newSession, next));

        fixture.coordinator.clear(fixture.session);
        fixture.coordinator.close(fixture.session);
        fixture.executor.runAll();
        assertEquals(1, replacement.operations.size());
        assertTrue(replacement.media);
    }

    @Test
    public void assistantSuspensionKeepsOtherOwnedTweaksAndResumesThroughVerifiedApply() {
        Fixture fixture = new Fixture();
        AudioTweakCoordinator.Request full = request("full", true, true);
        fixture.coordinator.request(fixture.session, full);
        fixture.executor.runAll();
        fixture.coordinator.request(fixture.session, full.withoutMedia());
        fixture.executor.runAll();
        assertTrue(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
        assertFalse(fixture.coordinator.isApplied(fixture.session, full));
        fixture.coordinator.request(fixture.session, full);
        fixture.executor.runAll();
        assertTrue(fixture.backend.ducking);
        assertTrue(fixture.backend.media);
        assertTrue(fixture.coordinator.isApplied(fixture.session, full));
    }

    @Test
    public void backendExceptionCannotMarkApplySuccessfulOrLoseRollback() {
        Fixture fixture = new Fixture();
        fixture.backend.duringApply = () -> { throw new IllegalStateException("root unavailable"); };
        AudioTweakCoordinator.Request request = request("exception", true, true);
        fixture.coordinator.request(fixture.session, request);
        fixture.executor.runAll();
        assertFalse(fixture.coordinator.isApplied(fixture.session, request));
        assertFalse(fixture.backend.ducking);
        assertFalse(fixture.backend.media);
    }

    @Test
    public void stopDoesNotWaitForTheLockOfAnInFlightBackendCommand() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeBackend backend = new FakeBackend();
        backend.duringApply = () -> {
            entered.countDown();
            try {
                if (!release.await(5L, TimeUnit.SECONDS)) {
                    throw new AssertionError("Backend release timed out");
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(error);
            }
        };
        AudioTweakCoordinator coordinator = new AudioTweakCoordinator(executor, () -> 0L,
                (task, delay) -> { throw new AssertionError("Unexpected cleanup failure"); });
        AudioTweakCoordinator.Session session = coordinator.openSession(backend);
        try {
            coordinator.request(session, request("blocked", true, true));
            assertTrue(entered.await(2L, TimeUnit.SECONDS));
            // This call must return while the backend is still waiting on release.
            coordinator.close(session);
            assertEquals(1L, release.getCount());
            release.countDown();
            assertTrue(coordinator.awaitClean(2000L).success);
            assertFalse(backend.ducking);
            assertFalse(backend.media);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static AudioTweakCoordinator.Request request(String key, boolean ducking, boolean media) {
        return new AudioTweakCoordinator.Request(key, "off", "selected", "target",
                ducking, false, media);
    }

    private static final class Fixture {
        final ManualExecutor executor = new ManualExecutor();
        final FakeClock clock = new FakeClock();
        final ManualScheduler scheduler = new ManualScheduler(clock);
        final FakeBackend backend = new FakeBackend();
        final AudioTweakCoordinator coordinator = new AudioTweakCoordinator(executor, clock, scheduler);
        final AudioTweakCoordinator.Session session = coordinator.openSession(backend);
    }

    private static final class ManualExecutor implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void runAll() {
            int remaining = 20;
            while (!tasks.isEmpty()) {
                assertTrue("Worker failed to settle", remaining-- > 0);
                tasks.remove().run();
            }
        }
    }

    private static final class FakeClock implements AudioTweakCoordinator.Clock {
        long now;

        @Override
        public long elapsedMillis() {
            return now;
        }
    }

    private static final class ManualScheduler implements AudioTweakCoordinator.Scheduler {
        final FakeClock clock;
        final List<Runnable> tasks = new ArrayList<>();
        final List<Long> deadlines = new ArrayList<>();

        ManualScheduler(FakeClock clock) {
            this.clock = clock;
        }

        @Override
        public void schedule(Runnable task, long delayMillis) {
            tasks.add(task);
            deadlines.add(clock.now + delayMillis);
        }

        void runDue() {
            for (int index = tasks.size() - 1; index >= 0; index--) {
                if (clock.now >= deadlines.get(index)) {
                    Runnable task = tasks.remove(index);
                    deadlines.remove(index);
                    task.run();
                }
            }
        }
    }

    private static final class FakeBackend implements AudioTweakCoordinator.Backend {
        final List<String> operations = new ArrayList<>();
        boolean ducking;
        boolean media;
        boolean failApply;
        boolean failClear;
        Runnable duringApply;

        @Override
        public AudioTweakCoordinator.Result apply(AudioTweakCoordinator.Request request) {
            operations.add("apply:" + request.key);
            if (request.effects.ducking) {
                ducking = true;
            }
            if (request.effects.mediaRoute) {
                media = true;
            }
            Runnable callback = duringApply;
            duringApply = null;
            if (callback != null) {
                callback.run();
            }
            return new AudioTweakCoordinator.Result(!failApply, "apply outcome");
        }

        @Override
        public AudioTweakCoordinator.Result clear(AudioTweakCoordinator.Effects effects) {
            operations.add("clear:" + effects.ducking + ":" + effects.mediaRoute);
            if (!failClear) {
                if (effects.ducking) {
                    ducking = false;
                }
                if (effects.mediaRoute) {
                    media = false;
                }
            }
            return new AudioTweakCoordinator.Result(!failClear, "cleanup outcome");
        }
    }
}
