package dev.voxvargr.aaarp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Locale;

/** Conservative local keys for reported media identities, not acoustic fingerprints or LUFS. */
final class RidingSongIdentity {
    private static final int MAX_FIELD_LENGTH = 4096;

    private RidingSongIdentity() {
    }

    static Result identify(String appPackage, String mediaId, String title, String artist,
                           String album, long durationMs, boolean advertisement,
                           Long declaredMediaType) {
        if (advertisement) {
            return Result.unknown("Advertisement; song learning paused");
        }
        // Media3's compatible long metadata: 1 is an individual music item. Explicitly
        // reported spoken, radio, video, group, mixed and future types are not guessed.
        if (declaredMediaType != null && declaredMediaType != 1L) {
            return Result.unknown("Media is not identified as a music track");
        }
        if (durationMs <= 0L) {
            return Result.unknown("Live or unknown-duration media; song learning paused");
        }
        String app = clean(appPackage);
        String id = clean(mediaId);
        String songTitle = clean(title);
        String songArtist = clean(artist);
        String songAlbum = clean(album);
        if (!usable(app) || !usable(songTitle) || !usable(songArtist)) {
            return Result.unknown("Song title or artist unavailable");
        }
        String lowerId = id.toLowerCase(Locale.ROOT);
        if (lowerId.startsWith("spotify:episode:") || lowerId.startsWith("spotify:show:")
                || lowerId.startsWith("spotify:ad:")) {
            return Result.unknown("Spoken media or advertisement; song learning paused");
        }
        StringBuilder identity = new StringBuilder("aaarp-song-v1;");
        appendPart(identity, app);
        if (usable(id)) {
            appendPart(identity, "media-id");
            appendPart(identity, id);
        } else {
            // Title alone merges remasters/live versions. Without a service media ID,
            // require the album and duration as well before retaining any preference.
            if (!usable(songAlbum)) {
                return Result.unknown("Stable song ID or complete album metadata unavailable");
            }
            appendPart(identity, "metadata");
            appendPart(identity, songTitle.toLowerCase(Locale.ROOT));
            appendPart(identity, songArtist.toLowerCase(Locale.ROOT));
            appendPart(identity, songAlbum.toLowerCase(Locale.ROOT));
            appendPart(identity, Long.toString(durationMs));
        }
        String hash = sha256(identity.toString());
        if (hash.isEmpty()) {
            return Result.unknown("Song identity unavailable");
        }
        String label = songTitle + " — " + songArtist;
        if (label.length() > 240) {
            label = label.substring(0, 237) + "...";
        }
        return new Result(hash, app, label, declaredMediaType == null
                ? "Song identified from player metadata (content type not supplied)"
                : "Music track identified from player metadata");
    }

    private static String clean(String value) {
        if (value == null || value.length() > MAX_FIELD_LENGTH) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC).trim().replaceAll("\\s+", " ");
    }

    private static boolean usable(String value) {
        return !value.isEmpty() && !"unknown".equalsIgnoreCase(value)
                && !"null".equalsIgnoreCase(value) && !"<unknown>".equalsIgnoreCase(value);
    }

    private static void appendPart(StringBuilder out, String part) {
        out.append(part.length()).append(':').append(part).append(';');
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            char[] encoded = new char[digest.length * 2];
            char[] alphabet = "0123456789abcdef".toCharArray();
            for (int i = 0; i < digest.length; i++) {
                encoded[i * 2] = alphabet[(digest[i] & 0xff) >>> 4];
                encoded[i * 2 + 1] = alphabet[digest[i] & 15];
            }
            return new String(encoded);
        } catch (NoSuchAlgorithmException ignored) {
            return "";
        }
    }

    static final class Result {
        final String songKey;
        final String appPackage;
        final String displayLabel;
        final String status;

        Result(String songKey, String appPackage, String displayLabel, String status) {
            this.songKey = songKey;
            this.appPackage = appPackage;
            this.displayLabel = displayLabel;
            this.status = status;
        }

        boolean known() {
            return !songKey.isEmpty();
        }

        static Result unknown(String status) {
            return new Result("", "", "", status);
        }
    }

    /** Duplicate callbacks/brief pauses must not turn one listening event into many votes. */
    static final class EncounterTracker {
        static final long NEW_ENCOUNTER_PAUSE_MS = 30_000L;
        private String lastSongKey = "";
        private boolean wasPlaying;
        private long pauseStartedMs = -1L;
        private long encounterId;

        long observe(String songKey, boolean playing, long nowElapsedMs) {
            if (!playing || songKey == null || songKey.isEmpty()) {
                if (wasPlaying) {
                    pauseStartedMs = nowElapsedMs;
                }
                wasPlaying = false;
                return encounterId;
            }
            if (!songKey.equals(lastSongKey)
                    || (!wasPlaying && pauseStartedMs >= 0L
                    && nowElapsedMs - pauseStartedMs >= NEW_ENCOUNTER_PAUSE_MS)) {
                encounterId++;
                lastSongKey = songKey;
            }
            wasPlaying = true;
            pauseStartedMs = -1L;
            return encounterId;
        }
    }
}
