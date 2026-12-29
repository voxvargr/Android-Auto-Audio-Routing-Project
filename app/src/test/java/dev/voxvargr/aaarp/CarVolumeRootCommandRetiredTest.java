package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class CarVolumeRootCommandRetiredTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 20000L)
    public void staleReadInvocationRejectsBeforeRequiringAndroidAudioClasses() throws Exception {
        CommandResult result = runRetiredCommand("read");

        assertRetired(result);
    }

    @Test(timeout = 20000L)
    public void staleSetInvocationRejectsWithoutChangingItsLeaseFile() throws Exception {
        File files = temporary.newFolder("files");
        File lease = new File(files, "car-volume-command-lease");
        String token = "stale-car-volume-command-001";
        Files.write(lease.toPath(), token.getBytes(StandardCharsets.US_ASCII));
        String route = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "bluetooth-car-route".getBytes(StandardCharsets.UTF_8));

        CommandResult result = runRetiredCommand("set", route, "5", "15", "1",
                lease.getAbsolutePath().replace('\\', '/'), token, "100000");

        assertRetired(result);
        assertEquals(token, new String(Files.readAllBytes(lease.toPath()),
                StandardCharsets.US_ASCII));
    }

    private static void assertRetired(CommandResult result) {
        assertEquals(result.output, 2, result.exitCode);
        assertTrue(result.output,
                result.output.trim().startsWith("AAARP_CAR_VOLUME_REJECTED"));
        assertFalse(result.output, result.output.contains("AAARP_CAR_VOLUME_V1|"));
        assertFalse(result.output, result.output.contains("AAARP_CAR_VOLUME_CHANGED"));
    }

    private static CommandResult runRetiredCommand(String... arguments) throws Exception {
        File java = new File(System.getProperty("java.home"), "bin/java");
        if (!java.isFile()) {
            java = new File(System.getProperty("java.home"), "bin/java.exe");
        }
        assertTrue("Test JVM must supply its Java executable: " + java, java.isFile());
        assertNotNull(CarVolumeRootCommand.class.getProtectionDomain().getCodeSource());
        URL location = CarVolumeRootCommand.class.getProtectionDomain().getCodeSource()
                .getLocation();
        // Only the compiled app artifact belongs on this classpath. In particular,
        // Android test stubs cannot mask a stale dependency on native audio APIs.
        String classpath = new File(location.toURI()).getAbsolutePath();
        List<String> command = new ArrayList<>(Arrays.asList(java.getAbsolutePath(),
                "-cp", classpath, CarVolumeRootCommand.class.getName()));
        command.addAll(Arrays.asList(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            assertTrue("Retired command did not exit promptly.",
                    process.waitFor(10L, TimeUnit.SECONDS));
            String output = new String(process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            return new CommandResult(process.exitValue(), output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5L, TimeUnit.SECONDS);
            }
            process.getInputStream().close();
            process.getOutputStream().close();
            process.getErrorStream().close();
        }
    }

    private static final class CommandResult {
        final int exitCode;
        final String output;

        CommandResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
