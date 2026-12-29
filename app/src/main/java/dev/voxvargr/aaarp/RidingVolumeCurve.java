package dev.voxvargr.aaarp;

/** Movement is mandatory: a learned preference can only modify a speed allowance. */
final class RidingVolumeCurve {
    static final float START_MPS = 4.4704f; // 10 mph: red lights and low-speed traffic stay neutral.
    static final float FULL_MPS = 26.8224f; // 60 mph.
    static final float MAX_TOTAL_BOOST = 0.25f;

    private RidingVolumeCurve() { }

    static float speedFactor(float speedMps) {
        if (Float.isNaN(speedMps) || Float.isInfinite(speedMps) || speedMps <= START_MPS) {
            return 0f;
        }
        return Math.min(1f, (speedMps - START_MPS) / (FULL_MPS - START_MPS));
    }

    static int target(int base, int minimum, int maximum, float speedMps,
                      float speedBoost, float learnedResidual, float ceilingFraction) {
        int range = maximum - minimum;
        if (range <= 0 || base <= minimum || base > maximum || finite(speedBoost) <= 0f) {
            return base;
        }
        float allowance = Math.max(0f, Math.min(MAX_TOTAL_BOOST,
                finite(speedBoost) + finite(learnedResidual)));
        int extra = Math.round(range * speedFactor(speedMps) * allowance);
        int ceiling = minimum + Math.round(range * Math.max(0f, Math.min(1f,
                finite(ceilingFraction))));
        // A ceiling limits automation, never lowers the rider's chosen stationary base.
        return Math.max(base, Math.min(maximum, Math.min(ceiling, base + extra)));
    }

    static float learnedResidual(int chosen, int base, int minimum, int maximum,
                                 float speedMps, float speedBoost) {
        float factor = speedFactor(speedMps);
        if (maximum <= minimum || factor < 0.5f
                || chosen < minimum || chosen > maximum || base < minimum || base > maximum
                || Float.isNaN(speedBoost) || Float.isInfinite(speedBoost)) {
            return Float.NaN; // Do not amplify a noisy low-speed observation into a song bias.
        }
        return Math.max(-0.20f, Math.min(0.20f,
                (chosen - base) / (float) (maximum - minimum) / factor - speedBoost));
    }

    private static float finite(float value) {
        return Float.isNaN(value) || Float.isInfinite(value) ? 0f : value;
    }
}
