package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RidingEqCurveTest {
    @Test
    public void stoppedAndLowSpeedRemainNeutral() {
        for (float speed : new float[]{0f, 1f, RidingEqCurve.START_SPEED_MPS}) {
            for (float gain : RidingEqCurve.gainsForSpeed(speed)) {
                assertEquals(0f, gain, 0f);
            }
            assertEquals(0f, RidingEqCurve.inputHeadroomDb(speed), 0f);
        }
    }

    @Test
    public void highSpeedShapeIsConservativeAndHasMatchingHeadroom() {
        float[] gains = RidingEqCurve.gainsForSpeed(RidingEqCurve.FULL_SPEED_MPS);
        assertEquals(RidingEqCurve.BAND_COUNT, gains.length);
        assertEquals(-2f, gains[0], 0.00001f);
        assertEquals(2f, gains[3], 0.00001f);
        assertEquals(-2f, RidingEqCurve.inputHeadroomDb(RidingEqCurve.FULL_SPEED_MPS), 0.00001f);
        // The shape cannot accumulate more boost at an extreme or malformed speed.
        assertEquals(gains[3], RidingEqCurve.gainsForSpeed(Float.MAX_VALUE)[3], 0f);
    }

    @Test
    public void headroomCoversEveryBandAcrossOperatingRange() {
        for (int hundredths = 0; hundredths <= 5000; hundredths++) {
            float speed = hundredths / 100f;
            float headroom = RidingEqCurve.inputHeadroomDb(speed);
            for (float gain : RidingEqCurve.gainsForSpeed(speed)) {
                assertTrue("uncompensated band at " + speed, gain + headroom <= 0.00001f);
                assertTrue(Math.abs(gain) <= 2.00001f);
            }
        }
    }

    @Test
    public void curveChangesContinuouslyAndMonotonically() {
        float previous = 0f;
        for (int hundredths = 0; hundredths <= 4000; hundredths++) {
            float current = RidingEqCurve.gainsForSpeed(hundredths / 100f)[3];
            assertTrue(current >= previous);
            assertTrue("unexpected speed gain step", current - previous < 0.002f);
            previous = current;
        }
    }

    @Test
    public void invalidSpeedCannotProduceNaNOrAHighSpeedBoost() {
        for (float speed : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f}) {
            for (float gain : RidingEqCurve.gainsForSpeed(speed)) {
                assertEquals(0f, gain, 0f);
            }
        }
    }

    @Test
    public void cutoffBandsAreOrderedAndWithinUsualAudioRange() {
        float previous = 0f;
        for (int band = 0; band < RidingEqCurve.BAND_COUNT; band++) {
            float cutoff = RidingEqCurve.cutoffHz(band);
            assertTrue(cutoff > previous);
            assertTrue(cutoff <= 20000f);
            previous = cutoff;
        }
    }

    @Test
    public void returnedArraysDoNotExposeSharedCurveState() {
        float[] gains = RidingEqCurve.gainsForSpeed(RidingEqCurve.FULL_SPEED_MPS);
        gains[3] = 100f;
        assertEquals(2f, RidingEqCurve.gainsForSpeed(RidingEqCurve.FULL_SPEED_MPS)[3], 0f);
    }

    @Test
    public void independentLegacyBoostCannotBeStackedWithRidingEq() {
        assertTrue(RidingEqCurve.conflictsWithLegacyGain(MediaLevelerProfile.MODE_GAIN_ONLY, true));
        assertFalse(RidingEqCurve.conflictsWithLegacyGain(MediaLevelerProfile.MODE_GAIN_ONLY, false));
        assertFalse(RidingEqCurve.conflictsWithLegacyGain(MediaLevelerProfile.MODE_OFF, true));
        assertFalse(RidingEqCurve.conflictsWithLegacyGain(MediaLevelerProfile.MODE_STRONG, true));
    }
}
