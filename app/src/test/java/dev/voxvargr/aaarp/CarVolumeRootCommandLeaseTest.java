package dev.voxvargr.aaarp;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class CarVolumeRootCommandLeaseTest {
    private static final String TOKEN = "car-session_token-001";
    private static final long NOW = 10000L;

    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void matchingPrivateFileAuthorizesOnlyAnUnexpiredBoundedLease() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN);

        assertTrue(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1L, NOW));
        assertTrue(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 6000L, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 6001L, NOW));
    }

    @Test
    public void deletedLeaseRevokesAnOtherwiseMatchingCommand() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN);
        assertTrue(new File(path).delete());

        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
    }

    @Test
    public void emptyOrTruncatedLeaseCannotAuthorizeAPartialToken() throws IOException {
        String path = newLeasePath();
        write(path, "");
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));

        write(path, TOKEN.substring(0, TOKEN.length() - 1));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
    }

    @Test
    public void replacementTokenRevokesACommandAlreadyInFlight() throws IOException {
        String path = newLeasePath();
        write(path, "newer-command-token");

        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
        assertTrue(CarVolumeRootCommand.leaseValid(path, "newer-command-token", NOW + 1000L, NOW));
    }

    @Test
    public void expiredAndUnreasonableDeadlinesCannotAuthorizeChanges() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN);

        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW - 1L, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, 0L, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, -1L, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, Long.MIN_VALUE, Long.MAX_VALUE));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, Long.MAX_VALUE, NOW));
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, 1L, -1L));
        assertTrue(CarVolumeRootCommand.leaseValid(path, TOKEN, Long.MAX_VALUE, Long.MAX_VALUE - 1L));
    }

    @Test
    public void unsafeOrUnrecognizedPathsFailClosed() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN);
        for (String unsafe : new String[]{
                null, "", "relative/files/car-volume-command-lease",
                path + ".other", path + "\n/files/car-volume-command-lease",
                path + "\r/files/car-volume-command-lease",
                path + '\u0000' + "/files/car-volume-command-lease"
        }) {
            assertFalse(String.valueOf(unsafe),
                    CarVolumeRootCommand.leaseValid(unsafe, TOKEN, NOW + 1000L, NOW));
        }

        StringBuilder oversized = new StringBuilder(path);
        while (oversized.length() <= 512) {
            oversized.append("/nested-directory");
        }
        oversized.append("/files/car-volume-command-lease");
        assertFalse(CarVolumeRootCommand.leaseValid(oversized.toString(), TOKEN, NOW + 1000L, NOW));
    }

    @Test
    public void invalidOrOversizedTokensCannotAuthorizeTheFile() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN);
        for (String invalid : new String[]{null, "", "with spaces", "with/slash", "with\nnewline", "wrong-token"}) {
            assertFalse(String.valueOf(invalid),
                    CarVolumeRootCommand.leaseValid(path, invalid, NOW + 1000L, NOW));
        }

        StringBuilder oversized = new StringBuilder();
        while (oversized.length() <= 128) {
            oversized.append('a');
        }
        write(path, oversized.toString());
        assertFalse(CarVolumeRootCommand.leaseValid(path, oversized.toString(), NOW + 1000L, NOW));
    }

    @Test
    public void oversizedLeaseFileIsRejected() throws IOException {
        String path = newLeasePath();
        StringBuilder oversized = new StringBuilder(TOKEN);
        while (oversized.length() <= 128) {
            oversized.append('x');
        }
        write(path, oversized.toString());

        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
    }

    @Test
    public void directoryCannotStandInForALeaseFile() throws IOException {
        String path = newLeasePath();
        assertTrue(new File(path).mkdir());

        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
    }

    @Test
    public void tokenContentsMustMatchExactlyWithoutTrailingWhitespace() throws IOException {
        String path = newLeasePath();
        write(path, TOKEN + "\n");
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));

        write(path, TOKEN + " ");
        assertFalse(CarVolumeRootCommand.leaseValid(path, TOKEN, NOW + 1000L, NOW));
    }

    private String newLeasePath() throws IOException {
        File files = temporary.newFolder("files");
        return new File(files, "car-volume-command-lease").getAbsolutePath().replace('\\', '/');
    }

    private static void write(String path, String contents) throws IOException {
        try (FileOutputStream output = new FileOutputStream(path)) {
            output.write(contents.getBytes(StandardCharsets.UTF_8));
        }
    }
}
