package dev.voxvargr.aaarp;

import android.content.Context;
import android.content.SharedPreferences;

/** Explicit per-AA-profile options; no feature is enabled by an upgrade. */
final class RidingSettings {
    final boolean volume;
    final boolean learnSongs;
    final boolean eq;
    final float speedBoost;
    final float ceiling;

    private RidingSettings(boolean volume, boolean learnSongs, boolean eq,
                           float speedBoost, float ceiling) {
        this.volume = volume;
        this.learnSongs = learnSongs;
        this.eq = eq;
        this.speedBoost = speedBoost;
        this.ceiling = ceiling;
    }

    static RidingSettings read(Context context, String profileId) {
        return read(AppPrefs.get(context), profileId);
    }

    static RidingSettings read(SharedPreferences prefs, String profileId) {
        return new RidingSettings(
                bool(prefs, profileId, AppPrefs.RIDING_VOLUME),
                bool(prefs, profileId, AppPrefs.RIDING_SONG_LEARNING),
                bool(prefs, profileId, AppPrefs.RIDING_EQ),
                percent(string(prefs, profileId, AppPrefs.RIDING_SPEED_BOOST, "10"), 10, 0, 20),
                percent(string(prefs, profileId, AppPrefs.RIDING_CEILING, "80"), 80, 20, 100));
    }

    static boolean isPreference(String key) {
        return AppPrefs.RIDING_VOLUME.equals(key) || AppPrefs.RIDING_SONG_LEARNING.equals(key)
                || AppPrefs.RIDING_EQ.equals(key) || AppPrefs.RIDING_SPEED_BOOST.equals(key)
                || AppPrefs.RIDING_CEILING.equals(key);
    }

    static void loadProfile(SharedPreferences prefs, SharedPreferences.Editor editor, String profileId) {
        RidingSettings settings = read(prefs, profileId);
        editor.putBoolean(AppPrefs.RIDING_VOLUME, settings.volume)
                .putBoolean(AppPrefs.RIDING_SONG_LEARNING, settings.learnSongs)
                .putBoolean(AppPrefs.RIDING_EQ, settings.eq)
                .putString(AppPrefs.RIDING_SPEED_BOOST, Integer.toString(Math.round(settings.speedBoost * 100)))
                .putString(AppPrefs.RIDING_CEILING, Integer.toString(Math.round(settings.ceiling * 100)));
    }

    private static boolean bool(SharedPreferences prefs, String profileId, String key) {
        try { return prefs.getBoolean(ProfileSettings.profileKey(profileId, key), false); }
        catch (RuntimeException malformed) { return false; }
    }

    private static String string(SharedPreferences prefs, String profileId, String key, String fallback) {
        try { return prefs.getString(ProfileSettings.profileKey(profileId, key), fallback); }
        catch (RuntimeException malformed) { return fallback; }
    }

    static float percent(String value, int fallback, int minimum, int maximum) {
        try {
            return Math.max(minimum, Math.min(maximum, Integer.parseInt(value))) / 100f;
        } catch (RuntimeException error) {
            return fallback / 100f;
        }
    }
}
