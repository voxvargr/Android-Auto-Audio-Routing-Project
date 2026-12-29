package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public final class RidingSettingsTest {
    @Test
    public void unconfiguredCarAndDefaultNeverInheritActiveBikeGlobalOptions() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "", true, true, true, "20", "100");
        putOptions(values, "bike", true, true, true, "15", "90");
        SharedPreferences preferences = preferences(values);

        RidingSettings bike = RidingSettings.read(preferences, "bike");
        assertTrue(bike.volume);
        assertTrue(bike.learnSongs);
        assertTrue(bike.eq);
        assertEquals(0.15f, bike.speedBoost, 0f);
        assertEquals(0.90f, bike.ceiling, 0f);
        assertDefaults(RidingSettings.read(preferences, "car"));
        assertDefaults(RidingSettings.read(preferences, ProfileSettings.DEFAULT_PROFILE_ID));
    }

    @Test
    public void explicitlyEnabledDefaultIsIndependentOfNamedProfileAndUiGlobals() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "", false, false, false, "0", "20");
        putOptions(values, ProfileSettings.DEFAULT_PROFILE_ID, true, true, true, "12", "85");
        putOptions(values, "bike", false, false, false, "5", "70");
        SharedPreferences preferences = preferences(values);

        RidingSettings defaults = RidingSettings.read(preferences, ProfileSettings.DEFAULT_PROFILE_ID);
        assertTrue(defaults.volume);
        assertTrue(defaults.learnSongs);
        assertTrue(defaults.eq);
        assertEquals(0.12f, defaults.speedBoost, 0f);
        assertEquals(0.85f, defaults.ceiling, 0f);
        RidingSettings bike = RidingSettings.read(preferences, "bike");
        assertFalse(bike.volume);
        assertFalse(bike.learnSongs);
        assertFalse(bike.eq);
        assertEquals(0.05f, bike.speedBoost, 0f);
        assertEquals(0.70f, bike.ceiling, 0f);
    }

    @Test
    public void laterActiveUiChangesCannotChangeStoredProfileBehavior() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "bike", true, false, true, "10", "80");
        SharedPreferences preferences = preferences(values);
        putOptions(values, "", false, true, false, "20", "100");
        RidingSettings first = RidingSettings.read(preferences, "bike");
        putOptions(values, "", true, true, true, "0", "20");
        RidingSettings second = RidingSettings.read(preferences, "bike");

        assertEquals(first.volume, second.volume);
        assertEquals(first.learnSongs, second.learnSongs);
        assertEquals(first.eq, second.eq);
        assertEquals(first.speedBoost, second.speedBoost, 0f);
        assertEquals(first.ceiling, second.ceiling, 0f);
    }

    @Test
    public void oneEnabledScopedOptionDoesNotPullOtherOptionsFromGlobals() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "", true, true, true, "20", "100");
        values.put(key("bike", AppPrefs.RIDING_EQ), true);
        RidingSettings bike = RidingSettings.read(preferences(values), "bike");

        assertTrue(bike.eq);
        assertFalse(bike.volume);
        assertFalse(bike.learnSongs);
        assertEquals(0.10f, bike.speedBoost, 0f);
        assertEquals(0.80f, bike.ceiling, 0f);
    }

    @Test
    public void corruptScopedTypesFailClosedRatherThanFallingBackToEnabledGlobals() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "", true, true, true, "20", "100");
        values.put(key("bike", AppPrefs.RIDING_VOLUME), "true");
        values.put(key("bike", AppPrefs.RIDING_SONG_LEARNING), 1);
        values.put(key("bike", AppPrefs.RIDING_EQ), "false");
        values.put(key("bike", AppPrefs.RIDING_SPEED_BOOST), 20);
        values.put(key("bike", AppPrefs.RIDING_CEILING), true);

        assertDefaults(RidingSettings.read(preferences(values), "bike"));
    }

    @Test
    public void loadingUnconfiguredProfileClearsStaleUiFlagsAndLeavesBikeScopeIntact() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "", true, true, true, "20", "100");
        putOptions(values, "bike", true, true, true, "15", "90");
        SharedPreferences preferences = preferences(values);
        SharedPreferences.Editor editor = preferences.edit();
        RidingSettings.loadProfile(preferences, editor, "car");
        editor.apply();

        assertEquals(false, values.get(AppPrefs.RIDING_VOLUME));
        assertEquals(false, values.get(AppPrefs.RIDING_SONG_LEARNING));
        assertEquals(false, values.get(AppPrefs.RIDING_EQ));
        assertEquals("10", values.get(AppPrefs.RIDING_SPEED_BOOST));
        assertEquals("80", values.get(AppPrefs.RIDING_CEILING));
        assertTrue(RidingSettings.read(preferences, "bike").volume);
        assertTrue(RidingSettings.read(preferences, "bike").eq);
        assertEquals(0.15f, RidingSettings.read(preferences, "bike").speedBoost, 0f);
        assertDefaults(RidingSettings.read(preferences, "car"));
    }

    @Test
    public void boostAndCeilingAreClampedToTheirOwnConfiguredBounds() {
        Map<String, Object> values = new HashMap<>();
        putOptions(values, "bike", true, false, true, "999", "-10");
        RidingSettings first = RidingSettings.read(preferences(values), "bike");
        assertEquals(0.20f, first.speedBoost, 0f);
        assertEquals(0.20f, first.ceiling, 0f);
        values.put(key("bike", AppPrefs.RIDING_SPEED_BOOST), "-1");
        values.put(key("bike", AppPrefs.RIDING_CEILING), "999");
        RidingSettings second = RidingSettings.read(preferences(values), "bike");
        assertEquals(0f, second.speedBoost, 0f);
        assertEquals(1f, second.ceiling, 0f);
    }

    @Test
    public void malformedPercentageTextUsesSafeDefaultsWithoutEnablingFeatures() {
        Map<String, Object> values = new HashMap<>();
        values.put(key("bike", AppPrefs.RIDING_SPEED_BOOST), "NaN");
        values.put(key("bike", AppPrefs.RIDING_CEILING), "2147483648");
        assertDefaults(RidingSettings.read(preferences(values), "bike"));
        assertEquals(0.1f, RidingSettings.percent(null, 10, 0, 20), 0f);
        assertEquals(0.8f, RidingSettings.percent("", 80, 20, 100), 0f);
    }

    private static void assertDefaults(RidingSettings settings) {
        assertFalse(settings.volume);
        assertFalse(settings.learnSongs);
        assertFalse(settings.eq);
        assertEquals(0.10f, settings.speedBoost, 0f);
        assertEquals(0.80f, settings.ceiling, 0f);
    }

    private static void putOptions(Map<String, Object> values, String profile, boolean volume,
                                   boolean learn, boolean eq, String boost, String ceiling) {
        values.put(key(profile, AppPrefs.RIDING_VOLUME), volume);
        values.put(key(profile, AppPrefs.RIDING_SONG_LEARNING), learn);
        values.put(key(profile, AppPrefs.RIDING_EQ), eq);
        values.put(key(profile, AppPrefs.RIDING_SPEED_BOOST), boost);
        values.put(key(profile, AppPrefs.RIDING_CEILING), ceiling);
    }

    private static String key(String profile, String preference) {
        return profile.isEmpty() ? preference : ProfileSettings.profileKey(profile, preference);
    }

    private static SharedPreferences preferences(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "contains":
                            return values.containsKey((String) args[0]);
                        case "getBoolean": {
                            Object value = values.get((String) args[0]);
                            if (value != null && !(value instanceof Boolean)) {
                                throw new ClassCastException("Wrong boolean preference type");
                            }
                            return value == null ? args[1] : value;
                        }
                        case "getString": {
                            Object value = values.get((String) args[0]);
                            if (value != null && !(value instanceof String)) {
                                throw new ClassCastException("Wrong string preference type");
                            }
                            return value == null ? args[1] : value;
                        }
                        case "edit": {
                            Map<String, Object> pending = new HashMap<>();
                            return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                                    new Class<?>[]{SharedPreferences.Editor.class},
                                    (editor, edit, arguments) -> {
                                        if ("remove".equals(edit.getName())) {
                                            pending.put((String) arguments[0], null);
                                            return editor;
                                        }
                                        if ("putBoolean".equals(edit.getName())
                                                || "putString".equals(edit.getName())) {
                                            pending.put((String) arguments[0], arguments[1]);
                                            return editor;
                                        }
                                        if ("apply".equals(edit.getName())
                                                || "commit".equals(edit.getName())) {
                                            for (Map.Entry<String, Object> entry : pending.entrySet()) {
                                                if (entry.getValue() == null) values.remove(entry.getKey());
                                                else values.put(entry.getKey(), entry.getValue());
                                            }
                                            return "commit".equals(edit.getName()) ? true : null;
                                        }
                                        throw new UnsupportedOperationException(edit.getName());
                                    });
                        }
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}
