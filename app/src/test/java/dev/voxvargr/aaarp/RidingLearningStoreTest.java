package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.Test;

public final class RidingLearningStoreTest {
    @Test
    public void independentStoreInstancesPreserveEachOthersCorrections() {
        Map<String, Object> values = new HashMap<>();
        SharedPreferences preferences = preferences(values);
        RidingLearningStore first = new RidingLearningStore(preferences);
        RidingLearningStore second = new RidingLearningStore(preferences);
        first.observe("bike", "quiet", "first", 0.1f, 1);
        second.observe("bike", "quiet", "second", 0.1f, 2);
        first.observe("bike", "quiet", "third", 0.1f, 3);
        assertEquals(3, second.observations("bike", "quiet"));
        assertEquals(0.1f, second.offset("bike", "quiet"), 0f);
    }

    @Test
    public void importedReplacementIsReadBeforeTheNextMutation() {
        Map<String, Object> values = new HashMap<>();
        RidingLearningStore store = new RidingLearningStore(preferences(values));
        store.observe("bike", "old-song", "first", 0.1f, 1);

        RidingVolumeLearning replacement = new RidingVolumeLearning();
        replacement.observe("new-profile", "new-song", "first", -0.1f, 10);
        values.put(RidingLearningStore.PREFERENCE_KEY, replacement.encode());
        store.observe("new-profile", "new-song", "second", -0.1f, 11);

        assertEquals(0, store.observations("bike", "old-song"));
        assertEquals(2, store.observations("new-profile", "new-song"));
        assertEquals(1, store.size());
    }

    @Test
    public void concurrentStoreInstancesCannotOverwriteEachOthersSongs() throws Exception {
        Map<String, Object> values = new HashMap<>();
        SharedPreferences preferences = preferences(values);
        RidingLearningStore first = new RidingLearningStore(preferences);
        RidingLearningStore second = new RidingLearningStore(preferences);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> one = workers.submit(() -> {
                await(start);
                for (int i = 0; i < 25; i++) {
                    first.observe("bike", "first-" + i, "play", 0.1f, i);
                }
            });
            Future<?> two = workers.submit(() -> {
                await(start);
                for (int i = 0; i < 25; i++) {
                    second.observe("bike", "second-" + i, "play", -0.1f, i);
                }
            });
            start.countDown();
            one.get();
            two.get();
            assertEquals(50, first.size());
            assertEquals(50, second.size());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    public void removedOrInvalidImportedPreferenceCannotResurrectOldLearning() {
        Map<String, Object> values = new HashMap<>();
        RidingLearningStore store = new RidingLearningStore(preferences(values));
        store.observe("bike", "quiet", "first", 0.1f, 1);
        values.clear();
        assertEquals(0, store.size());
        values.put(RidingLearningStore.PREFERENCE_KEY, 42);
        assertEquals(0f, store.offset("bike", "quiet"), 0f);
        assertTrue(store.observe("bike", "new-song", "play", 0.1f, 2));
        assertTrue(values.get(RidingLearningStore.PREFERENCE_KEY) instanceof String);
        store.clear();
        assertEquals(0, store.size());
        assertTrue(values.isEmpty());
    }

    private static SharedPreferences preferences(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    if ("getString".equals(method.getName())) {
                        Object value = values.get((String) args[0]);
                        if (value != null && !(value instanceof String)) {
                            throw new ClassCastException("Wrong preference type");
                        }
                        return value == null ? args[1] : value;
                    }
                    if ("edit".equals(method.getName())) {
                        Map<String, Object> pending = new HashMap<>();
                        return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                                new Class<?>[]{SharedPreferences.Editor.class}, (editor, edit, arguments) -> {
                                    switch (edit.getName()) {
                                        case "putString":
                                            pending.put((String) arguments[0], arguments[1]);
                                            return editor;
                                        case "remove":
                                            pending.put((String) arguments[0], null);
                                            return editor;
                                        case "apply":
                                        case "commit":
                                            for (Map.Entry<String, Object> entry : pending.entrySet()) {
                                                if (entry.getValue() == null) {
                                                    values.remove(entry.getKey());
                                                } else {
                                                    values.put(entry.getKey(), entry.getValue());
                                                }
                                            }
                                            return "commit".equals(edit.getName()) ? true : null;
                                        default:
                                            throw new UnsupportedOperationException(edit.getName());
                                    }
                                });
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
