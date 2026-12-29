package dev.voxvargr.aaarp;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded local preferences learned from explicit rider corrections, not audio loudness.
 *
 * <p>Each observation is a full-speed residual: divide the rider's increase over the ride
 * baseline by the speed factor, then subtract the configured full-speed increase. The caller
 * must supply an exact output/profile/processing
 * context and a distinct playback encounter, and must exclude automatic or unattributed
 * writes. This class does not infer manual intent from a stream-volume change.
 */
final class RidingVolumeLearning {
    static final int MIN_ENCOUNTERS = 3;
    static final int MAX_RECORDS = 500;
    static final int MAX_SAMPLES = 7;
    static final float MAX_OFFSET = 0.20f;
    static final float AGREEMENT_TOLERANCE = 0.075f;
    private static final int MAX_KEY_LENGTH = 256;
    private static final int MAX_ENCOUNTER_LENGTH = 128;
    // Leave ample room for other preferences and JSON escaping in the 1 MiB settings backup.
    static final int MAX_ENCODED_LENGTH = 262_144;
    private static final String HEADER = "aaarp-riding-learning-1";
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /**
     * Speed always authorizes the increase. A known quiet song cannot increase volume when
     * stopped, and a known loud song can reduce an authorized speed increase all the way to zero.
     */
    static float speedGatedBoost(float speedFactor, float speedMaxBoost,
                                 float learnedResidual, float totalBoostCap) {
        if (!finite(speedFactor) || !finite(speedMaxBoost) || !finite(learnedResidual)
                || !finite(totalBoostCap)) {
            return 0f;
        }
        float factor = Math.max(0f, Math.min(1f, speedFactor));
        float cap = Math.max(0f, Math.min(1f, totalBoostCap));
        return factor * Math.max(0f, Math.min(cap,
                Math.max(0f, speedMaxBoost) + learnedResidual));
    }

    /** Returns NaN when a correction cannot be attributed reliably to a moving speed context. */
    static float residualForCorrection(float manualFraction, float baselineFraction,
                                       float speedFactor, float speedMaxBoost) {
        if (!finite(manualFraction) || !finite(baselineFraction) || !finite(speedFactor)
                || !finite(speedMaxBoost) || manualFraction < 0f || manualFraction > 1f
                || baselineFraction < 0f || baselineFraction > 1f
                || speedFactor < 0.5f || speedFactor > 1f
                || speedMaxBoost < 0f || speedMaxBoost > 1f) {
            return Float.NaN;
        }
        return (manualFraction - baselineFraction) / speedFactor - speedMaxBoost;
    }

    /** Repeated corrections within one playback replace its sample instead of adding votes. */
    boolean observe(String contextKey, String songKey, String encounterId,
                    float residualFraction, long nowMillis) {
        if (!validKey(contextKey, MAX_KEY_LENGTH) || !validKey(songKey, MAX_KEY_LENGTH)
                || !validKey(encounterId, MAX_ENCOUNTER_LENGTH) || nowMillis < 0
                || Float.isNaN(residualFraction) || Float.isInfinite(residualFraction)) {
            return false;
        }
        String key = compoundKey(contextKey, songKey);
        Entry entry = entries.get(key);
        if (entry == null) {
            if (entries.size() >= MAX_RECORDS) {
                evictOldest();
            }
            entry = new Entry(contextKey, songKey, nowMillis);
            entries.put(key, entry);
        }
        float value = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, residualFraction));
        for (Sample sample : entry.samples) {
            if (sample.encounter.equals(encounterId)) {
                if (Float.compare(sample.value, value) == 0) {
                    return false;
                }
                sample.value = value;
                entry.updatedAt = nowMillis;
                trimEncodedBudget();
                return true;
            }
        }
        entry.samples.add(new Sample(encounterId, value));
        if (entry.samples.size() > MAX_SAMPLES) {
            entry.samples.remove(0);
        }
        entry.updatedAt = nowMillis;
        trimEncodedBudget();
        return true;
    }

    /** Zero means no sufficiently consistent preference is known, or the preference is zero. */
    float offset(String contextKey, String songKey) {
        Entry entry = entries.get(compoundKey(contextKey, songKey));
        if (entry == null || entry.samples.size() < MIN_ENCOUNTERS) {
            return 0f;
        }
        List<Float> recent = new ArrayList<>();
        int start = entry.samples.size() - MIN_ENCOUNTERS;
        int expectedSign = sign(entry.samples.get(start).value);
        for (int i = start; i < entry.samples.size(); i++) {
            float value = entry.samples.get(i).value;
            if (sign(value) != expectedSign) {
                return 0f;
            }
            recent.add(value);
        }
        Collections.sort(recent);
        if (recent.get(recent.size() - 1) - recent.get(0) > AGREEMENT_TOLERANCE) {
            return 0f;
        }
        return recent.get(recent.size() / 2);
    }

    /** Recent independent encounters, capped at MAX_SAMPLES; this is not lifetime play count. */
    int observations(String contextKey, String songKey) {
        Entry entry = entries.get(compoundKey(contextKey, songKey));
        return entry == null ? 0 : entry.samples.size();
    }

    int size() {
        return entries.size();
    }

    void forgetAll() {
        entries.clear();
    }

    /** Versioned text stays a single string preference, so normal settings backups include it. */
    String encode() {
        StringBuilder out = new StringBuilder(HEADER);
        List<String> keys = new ArrayList<>(entries.keySet());
        Collections.sort(keys);
        for (String key : keys) {
            Entry entry = entries.get(key);
            out.append('\n').append(escape(entry.context)).append('\t')
                    .append(escape(entry.song)).append('\t').append(entry.updatedAt);
            for (Sample sample : entry.samples) {
                out.append('\t').append(escape(sample.encounter)).append('\t')
                        .append(Float.toString(sample.value));
            }
        }
        return out.toString();
    }

    /** Invalid versions or rows fail closed, never manufacturing a learned adjustment. */
    static RidingVolumeLearning decode(String encoded) {
        RidingVolumeLearning model = new RidingVolumeLearning();
        if (encoded == null || encoded.length() > MAX_ENCODED_LENGTH) {
            return model;
        }
        String[] lines = encoded.split("\n", -1);
        if (lines.length == 0 || !HEADER.equals(lines[0])) {
            return model;
        }
        for (int i = 1; i < lines.length && i <= MAX_RECORDS; i++) {
            String[] fields = lines[i].split("\t", -1);
            if (fields.length < 5 || fields.length > 3 + MAX_SAMPLES * 2
                    || fields.length % 2 != 1) {
                continue;
            }
            try {
                String context = unescape(fields[0]);
                String song = unescape(fields[1]);
                long updatedAt = Long.parseLong(fields[2]);
                if (!validKey(context, MAX_KEY_LENGTH) || !validKey(song, MAX_KEY_LENGTH)
                        || updatedAt < 0 || model.entries.containsKey(compoundKey(context, song))) {
                    continue;
                }
                List<Sample> decodedSamples = new ArrayList<>();
                for (int j = 3; j < fields.length; j += 2) {
                    String encounter = unescape(fields[j]);
                    float value = Float.parseFloat(fields[j + 1]);
                    if (!validKey(encounter, MAX_ENCOUNTER_LENGTH) || Float.isNaN(value)
                            || Float.isInfinite(value) || Math.abs(value) > MAX_OFFSET
                            || hasEncounter(decodedSamples, encounter)) {
                        decodedSamples.clear();
                        break;
                    }
                    decodedSamples.add(new Sample(encounter, value));
                }
                if (!decodedSamples.isEmpty()) {
                    Entry entry = new Entry(context, song, updatedAt);
                    entry.samples.addAll(decodedSamples);
                    model.entries.put(compoundKey(context, song), entry);
                }
            } catch (IllegalArgumentException ignored) {
                // An invalid imported row does not create any song-volume adjustment.
            }
        }
        model.trimEncodedBudget();
        return model;
    }

    private void trimEncodedBudget() {
        while (entries.size() > 1 && encode().length() > MAX_ENCODED_LENGTH) {
            evictOldest();
        }
    }

    private static boolean hasEncounter(List<Sample> samples, String encounter) {
        for (Sample sample : samples) {
            if (sample.encounter.equals(encounter)) {
                return true;
            }
        }
        return false;
    }

    private void evictOldest() {
        String oldest = null;
        long oldestTime = Long.MAX_VALUE;
        for (Map.Entry<String, Entry> candidate : entries.entrySet()) {
            if (oldest == null || candidate.getValue().updatedAt < oldestTime) {
                oldest = candidate.getKey();
                oldestTime = candidate.getValue().updatedAt;
            }
        }
        if (oldest != null) {
            entries.remove(oldest);
        }
    }

    private static boolean validKey(String key, int maxLength) {
        return key != null && !key.trim().isEmpty() && key.length() <= maxLength;
    }

    private static String compoundKey(String context, String song) {
        // A length prefix avoids delimiter collisions without depending on caller hashing.
        return context == null || song == null ? "" : context.length() + ":" + context + song;
    }

    private static int sign(float value) {
        return value > 0.0001f ? 1 : value < -0.0001f ? -1 : 0;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static String escape(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String unescape(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static final class Entry {
        final String context;
        final String song;
        final List<Sample> samples = new ArrayList<>();
        long updatedAt;

        Entry(String context, String song, long updatedAt) {
            this.context = context;
            this.song = song;
            this.updatedAt = updatedAt;
        }
    }

    private static final class Sample {
        final String encounter;
        float value;

        Sample(String encounter, float value) {
            this.encounter = encounter;
            this.value = value;
        }
    }
}
