package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RidingSongIdentityTest {
    @Test
    public void persistentPlayerIdSurvivesMetadataFormattingChangesWithoutCrossingApps() {
        RidingSongIdentity.Result first = identity("player.one", "track:123", "Title", "Artist",
                "Album", 180_000L, false, null);
        RidingSongIdentity.Result update = identity("player.one", "track:123", "TITLE", "Artist",
                "Updated album", 180_500L, false, null);
        assertTrue(first.known());
        assertEquals(first.songKey, update.songKey);
        assertNotEquals(first.songKey, identity("player.two", "track:123", "Title", "Artist",
                "Album", 180_000L, false, null).songKey);
        assertEquals(64, first.songKey.length());
        assertFalse(first.songKey.contains("Title"));
    }

    @Test
    public void serviceMediaIdsRemainCaseSensitive() {
        assertNotEquals(known("TrackA").songKey, known("tracka").songKey);
    }

    @Test
    public void metadataFallbackRequiresAlbumAndSeparatesVersionsAndDuration() {
        RidingSongIdentity.Result first = identity("player", "", "Title", "Artist", "Album",
                180_000L, false, null);
        assertTrue(first.known());
        assertFalse(identity("player", "", "Title", "Artist", "", 180_000L,
                false, null).known());
        assertNotEquals(first.songKey, identity("player", "", "Title", "Artist", "Live",
                180_000L, false, null).songKey);
        assertNotEquals(first.songKey, identity("player", "", "Title", "Artist", "Album",
                181_000L, false, null).songKey);
    }

    @Test
    public void fallbackNormalizesWhitespaceAndUnicodeWithoutAmbiguousFieldConcatenation() {
        assertEquals(identity("player", "", " Full  Title ", "Artist", "Album", 100L,
                        false, null).songKey,
                identity("player", "", "full title", "Ａｒｔｉｓｔ", "ALBUM", 100L,
                        false, null).songKey);
        assertNotEquals(identity("player", "", "a;b", "c", "Album", 100L,
                        false, null).songKey,
                identity("player", "", "a", "b;c", "Album", 100L,
                        false, null).songKey);
    }

    @Test
    public void missingArtistTitleAndInvalidDurationsAreNeverLearnedAsSongs() {
        for (String missing : new String[]{null, "", " ", "unknown", "<unknown>", "null"}) {
            assertFalse(identity("player", "track", missing, "Artist", "Album", 100L,
                    false, null).known());
            assertFalse(identity("player", "track", "Title", missing, "Album", 100L,
                    false, null).known());
        }
        for (long duration : new long[]{-1L, 0L}) {
            assertFalse(identity("player", "track", "Title", "Artist", "Album", duration,
                    false, null).known());
        }
    }

    @Test
    public void advertisementsAndExplicitNonMusicTypesNeverReuseSongPreferences() {
        assertFalse(identity("player", "track", "Title", "Artist", "Album", 100L,
                true, 1L).known());
        for (long type : new long[]{0L, 2L, 3L, 4L, 5L, 6L, 8L, 99L}) {
            assertFalse(identity("player", "track", "Title", "Artist", "Album", 100L,
                    false, type).known());
        }
        assertTrue(identity("player", "track", "Title", "Artist", "Album", 100L,
                false, 1L).known());
    }

    @Test
    public void knownEpisodeAndAdIdsAreNotTreatedAsMusicWithoutTypeMetadata() {
        for (String id : new String[]{"spotify:episode:123", "spotify:show:123", "spotify:ad:123"}) {
            assertFalse(identity("com.spotify.music", id, "Title", "Artist", "Album", 100L,
                    false, null).known());
        }
        assertTrue(known("spotify:track:123").known());
    }

    @Test
    public void oversizedRemoteMetadataFailsClosedRatherThanCreatingHugeStoredKeys() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 4097; i++) {
            huge.append('x');
        }
        assertFalse(identity("player", "track", huge.toString(), "Artist", "Album", 100L,
                false, null).known());
    }

    @Test
    public void duplicateMetadataCallbacksAndBriefPausesCountAsOneEncounter() {
        RidingSongIdentity.EncounterTracker tracker = new RidingSongIdentity.EncounterTracker();
        long encounter = tracker.observe("song-a", true, 0L);
        assertEquals(1L, encounter);
        assertEquals(encounter, tracker.observe("song-a", true, 500L));
        tracker.observe("", false, 1_000L);
        tracker.observe("", false, 5_000L);
        assertEquals(encounter, tracker.observe("song-a", true, 30_999L));
    }

    @Test
    public void actualTrackTransitionsAndLongResumesCreateNewEncounters() {
        RidingSongIdentity.EncounterTracker tracker = new RidingSongIdentity.EncounterTracker();
        assertEquals(1L, tracker.observe("song-a", true, 0L));
        assertEquals(2L, tracker.observe("song-b", true, 1_000L));
        assertEquals(3L, tracker.observe("song-a", true, 2_000L));
        tracker.observe("", false, 3_000L);
        assertEquals(4L, tracker.observe("song-a", true, 33_000L));
        assertEquals(4L, tracker.observe("song-a", true, 34_000L));
    }

    private static RidingSongIdentity.Result known(String id) {
        return identity("player", id, "Title", "Artist", "Album", 100L, false, null);
    }

    private static RidingSongIdentity.Result identity(String app, String id, String title,
            String artist, String album, long duration, boolean advertisement, Long mediaType) {
        return RidingSongIdentity.identify(app, id, title, artist, album, duration,
                advertisement, mediaType);
    }
}
