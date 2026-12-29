package dev.voxvargr.aaarp;

/**
 * A small, independently designed riding EQ shape. These are starting values, not a
 * measurement of a particular helmet and not a reproduction of SpeedEQ's presets.
 * The relative shape is paired with input attenuation covering its largest boost.
 */
final class RidingEqCurve {
    static final int BAND_COUNT = 5;
    // DynamicsProcessing uses upper cutoff frequencies, not graphic-EQ center frequencies.
    // These approximate bands around 60, 230, 910, 3600 and 14000 Hz.
    private static final float[] CUTOFF_HZ = {120f, 460f, 1800f, 7100f, 20000f};
    private static final float[] FULL_SPEED_GAIN_DB = {-2f, -1f, 0.5f, 2f, 0.5f};
    static final float START_SPEED_MPS = 4.4704f; // 10 mph
    static final float FULL_SPEED_MPS = 33.528f; // 75 mph

    private RidingEqCurve() {
    }

    static float[] gainsForSpeed(float speedMps) {
        float speed = usableSpeed(speedMps);
        float fraction = Math.max(0f, Math.min(1f,
                (speed - START_SPEED_MPS) / (FULL_SPEED_MPS - START_SPEED_MPS)));
        // Smooth endpoints avoid a gain step at either end of the speed range.
        float amount = fraction * fraction * (3f - 2f * fraction);
        float[] gains = new float[BAND_COUNT];
        for (int band = 0; band < BAND_COUNT; band++) {
            gains[band] = FULL_SPEED_GAIN_DB[band] * amount;
        }
        return gains;
    }

    static float inputHeadroomDb(float speedMps) {
        float greatestBoost = 0f;
        for (float gain : gainsForSpeed(speedMps)) {
            greatestBoost = Math.max(greatestBoost, gain);
        }
        return -greatestBoost;
    }

    static float cutoffHz(int band) {
        if (band < 0 || band >= BAND_COUNT) {
            throw new IllegalArgumentException("invalid riding EQ band");
        }
        return CUTOFF_HZ[band];
    }

    static float usableSpeed(float speedMps) {
        if (Float.isNaN(speedMps) || Float.isInfinite(speedMps) || speedMps < 0f) {
            return 0f;
        }
        return Math.min(speedMps, FULL_SPEED_MPS);
    }

    static boolean conflictsWithLegacyGain(String levelerMode, boolean ridingEqEnabled) {
        return ridingEqEnabled
                && MediaLevelerProfile.MODE_GAIN_ONLY.equals(MediaLevelerProfile.normalizeMode(levelerMode));
    }
}
