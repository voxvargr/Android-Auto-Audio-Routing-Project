package dev.voxvargr.aaarp;

import android.content.Context;
import android.content.SharedPreferences;

/** Persists only bounded song preference data; never stores captured audio. */
final class RidingLearningStore {
    static final String PREFERENCE_KEY = "riding_learning_data";
    private static final Object STORE_LOCK = new Object();
    private final SharedPreferences preferences;
    private RidingVolumeLearning model = new RidingVolumeLearning();
    private String loadedEncoding;

    RidingLearningStore(Context context) {
        this(AppPrefs.get(context));
    }

    RidingLearningStore(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    boolean observe(String contextKey, String songKey, String encounterId,
                    float residualFraction, long nowMillis) {
        synchronized (STORE_LOCK) {
            refresh();
            if (!model.observe(contextKey, songKey, encounterId, residualFraction, nowMillis)) {
                return false;
            }
            loadedEncoding = model.encode();
            preferences.edit().putString(PREFERENCE_KEY, loadedEncoding).apply();
            return true;
        }
    }

    float offset(String contextKey, String songKey) {
        synchronized (STORE_LOCK) {
            refresh();
            return model.offset(contextKey, songKey);
        }
    }

    int observations(String contextKey, String songKey) {
        synchronized (STORE_LOCK) {
            refresh();
            return model.observations(contextKey, songKey);
        }
    }

    int size() {
        synchronized (STORE_LOCK) {
            refresh();
            return model.size();
        }
    }

    void clear() {
        synchronized (STORE_LOCK) {
            model.forgetAll();
            loadedEncoding = "";
            preferences.edit().remove(PREFERENCE_KEY).apply();
        }
    }

    private void refresh() {
        String stored;
        try {
            stored = preferences.getString(PREFERENCE_KEY, "");
        } catch (ClassCastException invalidImportedType) {
            stored = "";
        }
        if (stored == null) {
            stored = "";
        }
        if (!stored.equals(loadedEncoding)) {
            model = RidingVolumeLearning.decode(stored);
            loadedEncoding = stored;
        }
    }
}
