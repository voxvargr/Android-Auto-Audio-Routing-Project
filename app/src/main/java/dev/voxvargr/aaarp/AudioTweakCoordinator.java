package dev.voxvargr.aaarp;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Serializes owned root changes without holding a lock while a shell command runs. */
final class AudioTweakCoordinator {
    interface Backend {
        Result apply(Request request);
        Result clear(Effects effects);
    }

    interface Clock {
        long elapsedMillis();
    }

    interface Scheduler {
        void schedule(Runnable task, long delayMillis);
    }

    static final class Result {
        final boolean success;
        final String detail;

        Result(boolean success, String detail) {
            this.success = success;
            this.detail = detail == null ? "" : detail;
        }
    }

    static final class Session {
        private final Backend backend;
        private boolean closed;

        private Session(Backend backend) {
            this.backend = Objects.requireNonNull(backend);
        }
    }

    static final class Effects {
        final boolean ducking;
        final boolean notificationRoute;
        final boolean mediaRoute;

        Effects(boolean ducking, boolean notificationRoute, boolean mediaRoute) {
            this.ducking = ducking;
            this.notificationRoute = notificationRoute;
            this.mediaRoute = mediaRoute;
        }

        boolean any() {
            return ducking || notificationRoute || mediaRoute;
        }
    }

    static final class Request {
        final String key;
        final String notificationRouteMode;
        final String selectedDeviceKey;
        final String preferredBluetoothTarget;
        final Effects effects;

        Request(String key, String notificationRouteMode, String selectedDeviceKey,
                String preferredBluetoothTarget, boolean ducking,
                boolean notificationRoute, boolean mediaRoute) {
            this.key = Objects.requireNonNull(key);
            this.notificationRouteMode = notificationRouteMode;
            this.selectedDeviceKey = selectedDeviceKey;
            this.preferredBluetoothTarget = preferredBluetoothTarget;
            effects = new Effects(ducking, notificationRoute, mediaRoute);
        }

        Request withoutMedia() {
            return new Request(key + "|assistant", notificationRouteMode, selectedDeviceKey,
                    preferredBluetoothTarget, effects.ducking, effects.notificationRoute, false);
        }

        boolean sameAs(Request other) {
            return other != null && key.equals(other.key)
                    && Objects.equals(notificationRouteMode, other.notificationRouteMode)
                    && Objects.equals(selectedDeviceKey, other.selectedDeviceKey)
                    && Objects.equals(preferredBluetoothTarget, other.preferredBluetoothTarget)
                    && effects.ducking == other.effects.ducking
                    && effects.notificationRoute == other.effects.notificationRoute
                    && effects.mediaRoute == other.effects.mediaRoute;
        }
    }

    private static final class Target {
        final Session session;
        final Request request;

        Target(Session session, Request request) {
            this.session = session;
            this.request = request;
        }
    }

    private static final long INITIAL_RETRY_MS = 2000L;
    private static final long MAX_RETRY_MS = 60000L;
    private final Object lock = new Object();
    private final Executor executor;
    private final Clock clock;
    private final Scheduler scheduler;
    private Target desired;
    private Target owned;
    private Target applied;
    private boolean workerScheduled;
    private long retryAtMillis;
    private long retryDelayMillis = INITIAL_RETRY_MS;
    private String lastFailure = "";
    private boolean cleanupRetryScheduled;
    private long cleanupRetryToken;

    AudioTweakCoordinator() {
        this(Executors.newSingleThreadExecutor(task -> {
            Thread worker = new Thread(task, "aaarp-audio-tweaks");
            worker.setDaemon(true);
            return worker;
        }), () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), cleanupScheduler());
    }

    AudioTweakCoordinator(Executor executor, Clock clock, Scheduler scheduler) {
        this.executor = Objects.requireNonNull(executor);
        this.clock = Objects.requireNonNull(clock);
        this.scheduler = Objects.requireNonNull(scheduler);
    }

    private static Scheduler cleanupScheduler() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread worker = new Thread(task, "aaarp-audio-cleanup-retry");
            worker.setDaemon(true);
            return worker;
        });
        return (task, delayMillis) -> scheduler.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
    }

    Session openSession(Backend backend) {
        return new Session(backend);
    }

    void request(Session session, Request request) {
        Objects.requireNonNull(request);
        boolean schedule;
        synchronized (lock) {
            if (session == null || session.closed) {
                return;
            }
            Target next = request.effects.any() ? new Target(session, request) : null;
            if (!sameTarget(desired, next)) {
                desired = next;
                resetRetryLocked();
            }
            schedule = scheduleIfNeededLocked();
        }
        startWorkerIfNeeded(schedule);
    }

    void clear(Session session) {
        updateStoppedSession(session, false);
    }

    void close(Session session) {
        updateStoppedSession(session, true);
    }

    private void updateStoppedSession(Session session, boolean close) {
        boolean schedule;
        synchronized (lock) {
            if (session == null) {
                return;
            }
            if (close) {
                session.closed = true;
            }
            if (desired != null && desired.session == session) {
                desired = null;
                resetRetryLocked();
            }
            schedule = scheduleIfNeededLocked();
        }
        startWorkerIfNeeded(schedule);
    }

    boolean isClosed(Session session) {
        synchronized (lock) {
            return session == null || session.closed;
        }
    }

    boolean isApplied(Session session, Request request) {
        synchronized (lock) {
            return session != null && !session.closed && applied != null
                    && applied.session == session && applied.request.sameAs(request)
                    && sameTarget(applied, desired);
        }
    }

    boolean hasOwnedEffects(Session session) {
        synchronized (lock) {
            return owned != null && owned.session == session;
        }
    }

    Result awaitClean(long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        synchronized (lock) {
            while (workerScheduled || cleanupRetryScheduled) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0L) {
                    return new Result(false, "Timed out waiting for AAARP's root audio cleanup.");
                }
                TimeUnit.NANOSECONDS.timedWait(lock, remaining);
            }
            if (owned != null || desired != null) {
                return new Result(false, lastFailure.isEmpty()
                        ? "AAARP still owns or requests root audio changes." : lastFailure);
            }
            return new Result(true, "AAARP's owned root audio changes are cleared.");
        }
    }

    private boolean scheduleIfNeededLocked() {
        if (workerScheduled || (retryAtMillis != 0L && clock.elapsedMillis() < retryAtMillis)
                || isSettledLocked()) {
            return false;
        }
        workerScheduled = true;
        return true;
    }

    private void startWorkerIfNeeded(boolean schedule) {
        if (!schedule) {
            return;
        }
        try {
            executor.execute(this::drain);
        } catch (RuntimeException error) {
            synchronized (lock) {
                failLocked("Could not start root audio cleanup: " + error.getMessage());
            }
        }
    }

    private void drain() {
        while (true) {
            Target cleanup;
            Target attempt;
            synchronized (lock) {
                if (isSettledLocked()) {
                    finishLocked();
                    return;
                }
                cleanup = owned;
                attempt = cleanup == null ? desired : null;
                if (attempt != null) {
                    // A failed/uncertain apply may have made some changes. Retain ownership
                    // until its backend confirms rollback, including when Stop arrives.
                    owned = attempt;
                }
            }

            if (cleanup != null) {
                Result result = invokeClear(cleanup);
                synchronized (lock) {
                    applied = null;
                    if (!result.success) {
                        failLocked(result.detail);
                        return;
                    }
                    owned = null;
                    resetRetryLocked();
                }
                continue;
            }

            Result result = invokeApply(attempt);
            if (result.success) {
                synchronized (lock) {
                    applied = attempt;
                    resetRetryLocked();
                }
                // If Stop or a newer request arrived during the command, the next iteration
                // clears this completed attempt before considering the latest request.
                continue;
            }

            Result rollback = invokeClear(attempt);
            synchronized (lock) {
                applied = null;
                if (rollback.success) {
                    owned = null;
                }
                if (!rollback.success || sameTarget(desired, attempt)) {
                    failLocked(result.detail + (rollback.success ? ""
                            : " Cleanup also failed: " + rollback.detail));
                    return;
                }
                resetRetryLocked();
            }
        }
    }

    private Result invokeApply(Target target) {
        try {
            return nonNullResult(target.session.backend.apply(target.request));
        } catch (RuntimeException error) {
            return new Result(false, "Root audio apply failed: " + error.getMessage());
        }
    }

    private Result invokeClear(Target target) {
        try {
            return nonNullResult(target.session.backend.clear(target.request.effects));
        } catch (RuntimeException error) {
            return new Result(false, "Root audio cleanup failed: " + error.getMessage());
        }
    }

    private static Result nonNullResult(Result result) {
        return result == null ? new Result(false, "Root audio backend returned no outcome.") : result;
    }

    private static boolean sameTarget(Target left, Target right) {
        return left == right || (left != null && right != null && left.session == right.session
                && left.request.sameAs(right.request));
    }

    private boolean isSettledLocked() {
        return desired == null ? owned == null : sameTarget(applied, desired);
    }

    private void resetRetryLocked() {
        retryAtMillis = 0L;
        retryDelayMillis = INITIAL_RETRY_MS;
        lastFailure = "";
        cleanupRetryScheduled = false;
        cleanupRetryToken++;
    }

    private void failLocked(String detail) {
        lastFailure = detail;
        retryAtMillis = clock.elapsedMillis() + retryDelayMillis;
        retryDelayMillis = Math.min(MAX_RETRY_MS, retryDelayMillis * 2L);
        finishLocked();
        if (owned != null && (desired == null || owned.session.closed)) {
            scheduleCleanupRetryLocked();
        }
    }

    private void scheduleCleanupRetryLocked() {
        long token = ++cleanupRetryToken;
        cleanupRetryScheduled = true;
        try {
            scheduler.schedule(() -> retryCleanup(token),
                    Math.max(1L, retryAtMillis - clock.elapsedMillis()));
        } catch (RuntimeException error) {
            cleanupRetryScheduled = false;
            lastFailure += " Cleanup retry could not be scheduled: " + error.getMessage();
            lock.notifyAll();
        }
    }

    private void retryCleanup(long token) {
        boolean schedule;
        synchronized (lock) {
            if (!cleanupRetryScheduled || token != cleanupRetryToken) {
                return;
            }
            cleanupRetryScheduled = false;
            schedule = scheduleIfNeededLocked();
            lock.notifyAll();
        }
        startWorkerIfNeeded(schedule);
    }

    private void finishLocked() {
        workerScheduled = false;
        lock.notifyAll();
    }
}
