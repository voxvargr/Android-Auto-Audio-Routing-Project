package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RidingVolumeCurveTest {
    @Test
    public void quietSongPreferenceNeverRaisesVolumeWhileStopped() {
        assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                0f, 0.10f, 0.20f, 1f));
        assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                RidingVolumeCurve.START_MPS, 0.10f, 0.20f, 1f));
    }

    @Test
    public void zeroOrInvalidSpeedAllowanceCannotBeReenabledBySongPreferences() {
        for (float disabled : new float[]{0f, -0.10f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                    RidingVolumeCurve.FULL_MPS, disabled, 0.20f, 1f));
        }
    }

    @Test
    public void highSpeedQuietSongGetsMoreAllowanceAndLoudSongGetsLess() {
        int quiet = RidingVolumeCurve.target(30, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.10f, 0.10f, 1f);
        int ordinary = RidingVolumeCurve.target(30, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.10f, 0f, 1f);
        int loud = RidingVolumeCurve.target(30, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.10f, -0.08f, 1f);
        assertEquals(50, quiet);
        assertEquals(40, ordinary);
        assertEquals(32, loud);
        assertTrue(quiet > ordinary && ordinary > loud);
    }

    @Test
    public void loudSongBiasCanCancelBoostButCannotLowerStationaryBase() {
        assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.05f, -0.20f, 1f));
        assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                RidingVolumeCurve.FULL_MPS, -0.10f, -0.20f, 1f));
    }

    @Test
    public void configuredCeilingCapsAutomationAndPreservesManualChoiceAboveIt() {
        assertEquals(65, RidingVolumeCurve.target(60, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.25f, 0.20f, 0.65f));
        assertEquals(80, RidingVolumeCurve.target(80, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.25f, 0.20f, 0.65f));
        assertEquals(60, RidingVolumeCurve.target(60, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.25f, 0.20f, -1f));
    }

    @Test
    public void invalidOrNegativeSpeedCannotEnableLearnedBoost() {
        for (float speed : new float[]{Float.NaN, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, -1f}) {
            assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                    speed, 0.10f, 0.20f, 1f));
        }
    }

    @Test
    public void totalBoostIsBoundedRegardlessOfExtremeSpeedOrPreference() {
        assertEquals(65, RidingVolumeCurve.target(40, 0, 100,
                Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 1f));
        assertEquals(100, RidingVolumeCurve.target(99, 0, 100,
                Float.MAX_VALUE, 0.25f, 0.20f, Float.MAX_VALUE));
    }

    @Test
    public void malformedOptionalNumbersCannotEscapeBounds() {
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                    RidingVolumeCurve.FULL_MPS, invalid, 0f, 1f));
            assertEquals(50, RidingVolumeCurve.target(40, 0, 100,
                    RidingVolumeCurve.FULL_MPS, 0.10f, invalid, 1f));
            assertEquals(40, RidingVolumeCurve.target(40, 0, 100,
                    RidingVolumeCurve.FULL_MPS, 0.10f, 0f, invalid));
        }
    }

    @Test
    public void nonzeroVolumeMinimumUsesActualAdjustableRange() {
        assertEquals(14, RidingVolumeCurve.target(10, 5, 25,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0f, 1f));
        assertEquals(18, RidingVolumeCurve.target(16, 5, 25,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 0.65f));
    }

    @Test
    public void invalidOrFixedVolumeRangeDoesNotGenerateAWriteTarget() {
        assertEquals(8, RidingVolumeCurve.target(8, 8, 8,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 1f));
        assertEquals(3, RidingVolumeCurve.target(3, 5, 25,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 1f));
        assertEquals(26, RidingVolumeCurve.target(26, 5, 25,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 1f));
    }

    @Test
    public void mutedBaselineCannotBeAutomaticallyUnmuted() {
        assertEquals(0, RidingVolumeCurve.target(0, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 1f));
        assertEquals(5, RidingVolumeCurve.target(5, 5, 25,
                RidingVolumeCurve.FULL_MPS, 0.20f, 0.20f, 1f));
    }

    @Test
    public void learningRequiresSubstantialMovement() {
        float belowLearningSpeed = RidingVolumeCurve.START_MPS
                + (RidingVolumeCurve.FULL_MPS - RidingVolumeCurve.START_MPS) * 0.49f;
        assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                60, 40, 0, 100, 0f, 0.10f)));
        assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                60, 40, 0, 100, belowLearningSpeed, 0.10f)));
    }

    @Test
    public void learnedResidualRemovesExistingSpeedAllowanceInsteadOfCountingItTwice() {
        assertEquals(0f, RidingVolumeCurve.learnedResidual(
                50, 40, 0, 100, RidingVolumeCurve.FULL_MPS, 0.10f), 0.00001f);
        float preference = RidingVolumeCurve.learnedResidual(
                60, 40, 0, 100, RidingVolumeCurve.FULL_MPS, 0.10f);
        assertEquals(0.10f, preference, 0.00001f);
        assertEquals(60, RidingVolumeCurve.target(40, 0, 100,
                RidingVolumeCurve.FULL_MPS, 0.10f, preference, 1f));
    }

    @Test
    public void learnedResidualRespectsSpeedFactorAndVolumeMinimum() {
        float halfway = RidingVolumeCurve.START_MPS
                + (RidingVolumeCurve.FULL_MPS - RidingVolumeCurve.START_MPS) * 0.5f;
        float preference = RidingVolumeCurve.learnedResidual(
                13, 10, 5, 25, halfway, 0.10f);
        assertEquals(0.20f, preference, 0.00001f);
        assertEquals(13, RidingVolumeCurve.target(10, 5, 25,
                halfway, 0.10f, preference, 1f));
    }

    @Test
    public void invalidLearningObservationsAreRejected() {
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                    60, 40, 0, 100, RidingVolumeCurve.FULL_MPS, invalid)));
        }
        assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                101, 40, 0, 100, RidingVolumeCurve.FULL_MPS, 0.10f)));
        assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                60, -1, 0, 100, RidingVolumeCurve.FULL_MPS, 0.10f)));
        assertTrue(Float.isNaN(RidingVolumeCurve.learnedResidual(
                60, 40, 100, 100, RidingVolumeCurve.FULL_MPS, 0.10f)));
    }
}
