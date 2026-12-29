package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RidingVolumeLearningTest {
    @Test
    public void repeatedTapsWithinOnePlaybackNeverBecomeThreeEncounters() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        for (int i = 0; i < 10; i++) {
            model.observe("bike", "quiet", "one-play", 0.02f * i, i);
        }
        assertEquals(1, model.observations("bike", "quiet"));
        assertEquals(0f, model.offset("bike", "quiet"), 0f);
    }

    @Test
    public void threeIndependentConsistentCorrectionsEnableMedianResidualOnly() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        model.observe("bike", "quiet", "play-1", 0.10f, 1);
        model.observe("bike", "quiet", "play-2", 0.12f, 2);
        assertEquals(0f, model.offset("bike", "quiet"), 0f);
        model.observe("bike", "quiet", "play-3", 0.11f, 3);
        assertEquals(0.11f, model.offset("bike", "quiet"), 0.00001f);
    }

    @Test
    public void speedAdjustmentIsNotAddedAgainToTheLearnedResidual() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        float baseline = 0.40f;
        float desiredSongOffset = 0.10f;
        float fullSpeedBoost = 0.10f;
        float[] speedFactors = {0.50f, 0.75f, 1f};
        for (int i = 0; i < speedFactors.length; i++) {
            float chosenVolume = baseline + speedFactors[i] * (fullSpeedBoost + desiredSongOffset);
            model.observe("bike", "quiet", "play-" + i,
                    RidingVolumeLearning.residualForCorrection(chosenVolume, baseline,
                            speedFactors[i], fullSpeedBoost), i);
        }
        assertEquals(desiredSongOffset, model.offset("bike", "quiet"), 0.00001f);
        assertEquals(0.60f, baseline + RidingVolumeLearning.speedGatedBoost(1f,
                fullSpeedBoost, model.offset("bike", "quiet"), 0.3f), 0.00001f);
    }

    @Test
    public void stoppedQuietSongNeverRaisesVolumeAndSpeedScalesAllIncreases() {
        assertEquals(0f, RidingVolumeLearning.speedGatedBoost(0f, 0.1f, 0.2f, 0.3f), 0f);
        assertEquals(0.03f, RidingVolumeLearning.speedGatedBoost(0.1f, 0.1f, 0.2f, 0.3f), 0.00001f);
        assertEquals(0.30f, RidingVolumeLearning.speedGatedBoost(1f, 0.1f, 0.2f, 0.3f), 0.00001f);
    }

    @Test
    public void loudSongCanReduceSpeedIncreaseToZeroButNeverProduceNegativeAutomation() {
        assertEquals(0f, RidingVolumeLearning.speedGatedBoost(1f, 0.1f, -0.2f, 0.3f), 0f);
        assertEquals(0.05f, RidingVolumeLearning.speedGatedBoost(1f, 0.1f, -0.05f, 0.3f), 0.00001f);
        assertEquals(0.2f, RidingVolumeLearning.speedGatedBoost(1f, 0.2f, 0.2f, 0.2f), 0.00001f);
    }

    @Test
    public void stoppedAndLowSpeedCorrectionsCannotTrainSongOffsets() {
        assertTrue(Float.isNaN(RidingVolumeLearning.residualForCorrection(0.7f, 0.4f, 0f, 0.1f)));
        assertTrue(Float.isNaN(RidingVolumeLearning.residualForCorrection(0.7f, 0.4f, 0.49f, 0.1f)));
        assertTrue(Float.isNaN(RidingVolumeLearning.residualForCorrection(0.7f, 0.4f, Float.NaN, 0.1f)));
        assertTrue(Float.isNaN(RidingVolumeLearning.residualForCorrection(1.1f, 0.4f, 1f, 0.1f)));
        assertEquals(0.1f, RidingVolumeLearning.residualForCorrection(0.5f, 0.4f, 0.5f, 0.1f), 0.00001f);
    }

    @Test
    public void invalidSpeedInputDoesNotAuthorizeAnyIncrease() {
        assertEquals(0f, RidingVolumeLearning.speedGatedBoost(Float.NaN, 0.1f, 0.2f, 0.3f), 0f);
        assertEquals(0f, RidingVolumeLearning.speedGatedBoost(-1f, 0.1f, 0.2f, 0.3f), 0f);
        assertEquals(0f, RidingVolumeLearning.speedGatedBoost(1f, Float.POSITIVE_INFINITY, 0.2f, 0.3f), 0f);
    }

    @Test
    public void opposingOrWidelyVaryingCorrectionsDoNotProduceAnOffset() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        observeThree(model, "mixed", 0.06f, -0.06f, 0.06f);
        observeThree(model, "varied", 0.01f, 0.20f, 0.15f);
        assertEquals(0f, model.offset("bike", "mixed"), 0f);
        assertEquals(0f, model.offset("bike", "varied"), 0f);
    }

    @Test
    public void laterDisagreementSuspendsAnOlderConfirmedPreference() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        observeThree(model, "quiet", 0.1f, 0.1f, 0.1f);
        assertEquals(0.1f, model.offset("bike", "quiet"), 0f);
        model.observe("bike", "quiet", "later", -0.1f, 10);
        assertEquals(0f, model.offset("bike", "quiet"), 0f);
    }

    @Test
    public void negativePreferencesAndLargeCorrectionsAreBounded() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        observeThree(model, "quiet", 1f, 1f, 1f);
        observeThree(model, "loud", -1f, -1f, -1f);
        assertEquals(0.20f, model.offset("bike", "quiet"), 0f);
        assertEquals(-0.20f, model.offset("bike", "loud"), 0f);
    }

    @Test
    public void contextsAndSongsDoNotLeakPreferences() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        observeThree(model, "quiet", 0.1f, 0.1f, 0.1f);
        assertEquals(0f, model.offset("other-headset", "quiet"), 0f);
        assertEquals(0f, model.offset("bike-other-leveler", "quiet"), 0f);
        assertEquals(0f, model.offset("bike", "another-song"), 0f);
    }

    @Test
    public void recordLimitEvictsLeastRecentlyCorrectedSong() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        for (int i = 0; i < RidingVolumeLearning.MAX_RECORDS; i++) {
            model.observe("bike", "song-" + i, "play", 0.1f, i);
        }
        model.observe("bike", "song-0", "second-play", 0.1f, 1000);
        model.observe("bike", "new-song", "play", 0.1f, 1001);
        assertEquals(RidingVolumeLearning.MAX_RECORDS, model.size());
        assertEquals(2, model.observations("bike", "song-0"));
        assertEquals(0, model.observations("bike", "song-1"));
    }

    @Test
    public void recentEncounterHistoryIsBoundedAndDuplicateDoesNotAddVotes() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        for (int i = 0; i < 100; i++) {
            model.observe("bike", "quiet", "play-" + i, 0.1f, i);
        }
        assertEquals(RidingVolumeLearning.MAX_SAMPLES, model.observations("bike", "quiet"));
        assertFalse(model.observe("bike", "quiet", "play-99", 0.1f, 100));
        assertEquals(RidingVolumeLearning.MAX_SAMPLES, model.observations("bike", "quiet"));
    }

    @Test
    public void codecPreservesSpecialKeysAndIndependentEncounterDeduplication() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        String context = "bike\tprofile\n%+é";
        String song = "player:title\tartist\n%+";
        for (int i = 0; i < 3; i++) {
            model.observe(context, song, "play\t\n%+" + i, 0.1f, i);
        }
        RidingVolumeLearning restored = RidingVolumeLearning.decode(model.encode());
        assertEquals(model.encode(), restored.encode());
        assertEquals(0.1f, restored.offset(context, song), 0f);
        assertFalse(restored.observe(context, song, "play\t\n%+2", 0.1f, 100));
        assertEquals(3, restored.observations(context, song));
    }

    @Test
    public void malformedAndExcessiveImportedDataNeverCreateAConfirmedOffset() {
        assertEquals(0, RidingVolumeLearning.decode("unsupported\nanything").size());
        assertEquals(0, RidingVolumeLearning.decode(
                "aaarp-riding-learning-1\nbike\tsong\t0\tx\tNaN").size());
        assertEquals(0, RidingVolumeLearning.decode(
                "aaarp-riding-learning-1\nbike\tsong\t0\tx\t0.3").size());
        assertEquals(0, RidingVolumeLearning.decode(
                "aaarp-riding-learning-1\nbike\tsong\t0\tx\t0.1\tx\t0.1\tx\t0.1").size());
        assertEquals(0, RidingVolumeLearning.decode(
                "aaarp-riding-learning-1\n%bad%\tsong\t0\tx\t0.1").size());
    }

    @Test
    public void worstCaseKeyEscapingCannotExhaustTheSettingsBackupBudget() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        String unicode = repeat("界", 220);
        for (int i = 0; i < 150; i++) {
            model.observe(unicode, unicode + i, "play", 0.1f, i);
        }
        assertTrue(model.encode().length() <= RidingVolumeLearning.MAX_ENCODED_LENGTH);
        assertTrue(model.size() < 150);
        assertEquals(model.size(), RidingVolumeLearning.decode(model.encode()).size());
    }

    @Test
    public void invalidLiveObservationsAreIgnoredAndClearForgetsEverything() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        assertFalse(model.observe(null, "song", "play", 0.1f, 1));
        assertFalse(model.observe("bike", "", "play", 0.1f, 1));
        assertFalse(model.observe("bike", "song", "", 0.1f, 1));
        assertFalse(model.observe("bike", "song", "play", Float.NaN, 1));
        assertFalse(model.observe("bike", "song", "play", Float.POSITIVE_INFINITY, 1));
        assertFalse(model.observe("bike", "song", "play", 0.1f, -1));
        assertEquals(0, model.size());
        observeThree(model, "quiet", 0.1f, 0.1f, 0.1f);
        model.forgetAll();
        assertEquals(0, model.size());
        assertEquals(0f, model.offset("bike", "quiet"), 0f);
    }

    @Test
    public void allZeroCorrectionsCanReplaceAnObsoletePreference() {
        RidingVolumeLearning model = new RidingVolumeLearning();
        observeThree(model, "quiet", 0.1f, 0.1f, 0.1f);
        for (int i = 3; i < 6; i++) {
            assertTrue(model.observe("bike", "quiet", "play-" + i, 0f, i));
        }
        assertEquals(0f, model.offset("bike", "quiet"), 0f);
    }

    private static void observeThree(RidingVolumeLearning model, String song,
                                     float first, float second, float third) {
        model.observe("bike", song, "play-0", first, 0);
        model.observe("bike", song, "play-1", second, 1);
        model.observe("bike", song, "play-2", third, 2);
    }

    private static String repeat(String value, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) {
            result.append(value);
        }
        return result.toString();
    }
}
