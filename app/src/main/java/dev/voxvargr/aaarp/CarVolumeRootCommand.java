package dev.voxvargr.aaarp;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Retired root entry point. A transient UID 0 native audio-policy client can cause
 * Android to release its UID 0 telephony receive source when the client exits.
 * Audio queries and volume changes now run in the ordinary AAARP app process.
 * Retain the old entry point only to reject stale invocations before audio access.
 */
public final class CarVolumeRootCommand {
    private static final long MAX_LEASE_REMAINING_MS = 6000L;

    private CarVolumeRootCommand() { }

    public static void main(String[] arguments) {
        System.out.println("AAARP_CAR_VOLUME_REJECTED: root audio client retired");
        System.exit(2);
    }

    private static void validateLeaseArguments(String path, String token) {
        if (path == null || path.length() == 0 || path.length() > 512
                || path.indexOf('\r') >= 0 || path.indexOf('\n') >= 0
                || path.indexOf('\u0000') >= 0
                || !new File(path).isAbsolute()
                || !path.endsWith("/files/car-volume-command-lease")) {
            throw new IllegalArgumentException("Invalid lease path");
        }
        if (token == null || token.length() == 0 || token.length() > 128
                || !token.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid lease token");
        }
    }

    /** A revoked, missing, oversized, unreadable or expired lease cannot authorize a write. */
    static boolean leaseValid(String path, String token, long deadline, long now) {
        try {
            validateLeaseArguments(path, token);
            if (now < 0L || deadline <= now || deadline - now > MAX_LEASE_REMAINING_MS) {
                return false;
            }
            File lease = new File(path);
            if (!lease.isFile() || lease.length() <= 0L || lease.length() > 128L) {
                return false;
            }
            byte[] contents = new byte[129];
            int length = 0;
            try (FileInputStream input = new FileInputStream(lease)) {
                int count;
                while ((count = input.read(contents, length, contents.length - length)) > 0) {
                    length += count;
                    if (length > 128) {
                        return false;
                    }
                }
            }
            return token.equals(new String(contents, 0, length, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }

}
