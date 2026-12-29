package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RootAudioTweakSessionTest {
    private static final String GEARHEAD = "com.google.android.projection.gearhead";
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String ADDRESS = "AA:BB:CC:DD:EE:FF";

    @Test
    public void stockHelpWithZeroExitDoesNotDispatchUnsupportedRolesOrFocusChanges() {
        FakeBackend backend = new FakeBackend();
        backend.help = "Audio service commands:\n  set-volume [stream] [index]\n";
        RootShell.ShellResult result = applyMedia(new RootAudioTweakSession(backend));

        assertFalse(result.success);
        assertTrue(result.exitCode != 0);
        assertTrue(result.output.contains("Unsupported audio-role backend"));
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void setterSupportWithoutAdvertisedReadbackLeavesEverythingUnchanged() {
        FakeBackend backend = new FakeBackend();
        backend.help = " set-device-role-for-strategy STRATEGY ROLE DEVICE ADDRESS\n"
                + " clear-device-role-for-strategy STRATEGY ROLE\n";
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void zeroExitButUnchangedRoleNeverBlocksAndroidAutoFocus() {
        FakeBackend backend = new FakeBackend();
        backend.ignoreRoleSet = true;
        RootShell.ShellResult result = applyMedia(new RootAudioTweakSession(backend));

        assertFalse(result.success);
        assertTrue(result.exitCode != 0);
        assertTrue(backend.roles.isEmpty());
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void unknownReadbackWithZeroExitIsRejectedBeforeAnyRoleMutation() {
        FakeBackend backend = new FakeBackend();
        backend.unknownReadback = true;
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void ambiguousReadbackArgumentOrderIsRejectedBeforeAnyMutation() {
        FakeBackend backend = new FakeBackend();
        backend.help = backend.help.replace("get-device-role-for-strategy STRATEGY ROLE",
                "get-device-role-for-strategy ID ID");
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void explicitlyReversedReadbackSyntaxUsesItsAdvertisedOrder() {
        FakeBackend backend = new FakeBackend();
        backend.help = backend.help.replace("get-device-role-for-strategy STRATEGY ROLE",
                "get-devices-for-role-and-strategy <ROLE_ID> <STRATEGY_ID>");
        backend.readRoleFirst = true;
        RootAudioTweakSession session = new RootAudioTweakSession(backend);

        assertTrue(applyMedia(session).success);
        assertTrue(backend.commands.contains("cmd audio get-devices-for-role-and-strategy 1 5"));
        assertEquals("device:128 address:" + ADDRESS, backend.roles.get(5));
        assertFalse(backend.roles.containsKey(1));
        assertTrue(session.clear(false, false, true).success);
    }

    @Test
    public void diagnosticProseContainingDeviceAndAddressCannotVerifyRole() {
        FakeBackend backend = new FakeBackend();
        backend.readbackPrefix = "ERROR: command unavailable; last requested ";
        backend.roles.put(5, "device:128 address:" + ADDRESS);
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void redactedAddressIsUnknownAndNeverConfusedWithMatchingRole() {
        FakeBackend backend = new FakeBackend();
        backend.roles.put(5, "device:128 address:XX:XX:XX:XX:EE:FF");
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void reorderedSetterContractIsRejectedBeforeAnyMutation() {
        FakeBackend backend = new FakeBackend();
        backend.help = backend.help.replace("set-device-role-for-strategy STRATEGY ROLE DEVICE ADDRESS",
                "set-device-role-for-strategy ROLE STRATEGY DEVICE ADDRESS");
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void ambiguousClearContractIsRejectedBeforeAnyMutation() {
        FakeBackend backend = new FakeBackend();
        backend.help = backend.help.replace("clear-device-role-for-strategy STRATEGY ROLE",
                "clear-device-role-for-strategy ID ID");
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void alreadyCancelledSessionDoesNotDispatchEvenDiscovery() {
        FakeBackend backend = new FakeBackend();
        RootShell.ShellResult result = new RootAudioTweakSession(backend)
                .apply(false, 0, "", false, true, 128, ADDRESS, () -> false);
        assertFalse(result.success);
        assertTrue(backend.commands.isEmpty());
    }

    @Test
    public void protectionStartingDuringHelpCancelsBeforeAnyMutation() {
        FakeBackend backend = new FakeBackend();
        AtomicBoolean permit = new AtomicBoolean(true);
        backend.afterHelp = () -> permit.set(false);

        assertFalse(applyGuardedMedia(new RootAudioTweakSession(backend), permit).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
        assertFalse(backend.commands.contains("dumpsys media.audio_policy"));
    }

    @Test
    public void protectionStartingDuringStrategyDiscoveryCancelsBeforeAnyMutation() {
        FakeBackend backend = new FakeBackend();
        AtomicBoolean permit = new AtomicBoolean(true);
        backend.afterPolicy = () -> permit.set(false);

        assertFalse(applyGuardedMedia(new RootAudioTweakSession(backend), permit).success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void protectionStartingDuringRoleReadbackRollsBackWithoutBlockingFocus() {
        FakeBackend backend = new FakeBackend();
        AtomicBoolean permit = new AtomicBoolean(true);
        backend.afterOwnedRoleReadback = () -> permit.set(false);

        assertFalse(applyGuardedMedia(new RootAudioTweakSession(backend), permit).success);
        assertEquals(1, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void protectionStartingDuringFocusReadbackRollsBackBeforeFocusMutation() {
        FakeBackend backend = new FakeBackend();
        AtomicBoolean permit = new AtomicBoolean(true);
        backend.afterGearheadModeRead = () -> permit.set(false);

        assertFalse(applyGuardedMedia(new RootAudioTweakSession(backend), permit).success);
        assertEquals(0, backend.focusWrites);
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void protectionStartingDuringFocusDispatchImmediatelyRestoresOwnedEffects() {
        FakeBackend backend = new FakeBackend();
        AtomicBoolean permit = new AtomicBoolean(true);
        backend.afterGearheadFocusWrite = () -> permit.set(false);

        assertFalse(applyGuardedMedia(new RootAudioTweakSession(backend), permit).success);
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertEquals(2, backend.focusWrites);
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void unavailableGuardFailsClosedWithoutAnyMutation() {
        FakeBackend backend = new FakeBackend();
        RootShell.ShellResult result = new RootAudioTweakSession(backend)
                .apply(false, 0, "", false, true, 128, ADDRESS, () -> {
                    throw new IllegalStateException("Audio mode unavailable");
                });
        assertFalse(result.success);
        assertTrue(backend.commands.isEmpty());
    }

    @Test
    public void verifiedPinPrecedesFocusAndCleanupRestoresPriorDenyMode() {
        FakeBackend backend = new FakeBackend();
        backend.modes.put(GEARHEAD, "deny");
        RootAudioTweakSession session = new RootAudioTweakSession(backend);

        assertTrue(applyMedia(session).success);
        assertEquals("ignore", backend.modes.get(GEARHEAD));
        assertEquals("device:128 address:" + ADDRESS, backend.roles.get(5));
        assertTrue(backend.verifiedRoleSeenBeforeFirstFocusWrite);

        assertTrue(session.clear(false, false, true).success);
        assertEquals("deny", backend.modes.get(GEARHEAD));
        assertTrue(backend.roles.isEmpty());
        assertTrue(backend.focusRestoredBeforeFirstRoleClear);
    }

    @Test
    public void unknownPriorFocusPolicyRollsBackPinWithoutSettingAppOps() {
        FakeBackend backend = new FakeBackend();
        backend.unknownFocusPolicy = true;
        assertFalse(applyMedia(new RootAudioTweakSession(backend)).success);
        assertEquals(0, backend.focusWrites);
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void preexistingIgnoreIsNeverClaimedOrResetToAllow() {
        FakeBackend backend = new FakeBackend();
        backend.modes.put(GEARHEAD, "ignore");
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(applyMedia(session).success);
        assertTrue(session.clear(false, false, true).success);

        assertEquals("ignore", backend.modes.get(GEARHEAD));
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void externalFocusAndRoleChangesArePreservedDuringCleanup() {
        FakeBackend backend = new FakeBackend();
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(applyMedia(session).success);
        backend.roles.put(5, "device:2 address:");
        backend.modes.put(GEARHEAD, "foreground");

        assertTrue(session.clear(false, false, true).success);
        assertEquals("foreground", backend.modes.get(GEARHEAD));
        assertEquals("device:2 address:", backend.roles.get(5));
        assertEquals(0, backend.roleClears);
    }

    @Test
    public void failedCleanupRetainsOwnershipForRetry() {
        FakeBackend backend = new FakeBackend();
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(applyMedia(session).success);
        backend.failRoleClear = true;

        assertFalse(session.clear(false, false, true).success);
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertFalse(backend.roles.isEmpty());

        backend.failRoleClear = false;
        assertTrue(session.clear(false, false, true).success);
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void failedFocusRestoreDoesNotRemoveStillNeededMediaPin() {
        FakeBackend backend = new FakeBackend();
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(applyMedia(session).success);
        backend.failFocusRestore = true;

        assertFalse(session.clear(false, false, true).success);
        assertEquals("ignore", backend.modes.get(GEARHEAD));
        assertFalse(backend.roles.isEmpty());
        assertEquals(0, backend.roleClears);

        backend.failFocusRestore = false;
        assertTrue(session.clear(false, false, true).success);
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void noDiscoveredNotificationStrategyDoesNotFallBackToMediaOrRingtone() {
        FakeBackend backend = new FakeBackend();
        backend.policy = " -STRATEGY_SONIFICATION (id: 1)\n -STRATEGY_MEDIA (id: 5)\n";
        RootShell.ShellResult result = new RootAudioTweakSession(backend)
                .apply(true, 2, "", false, false, 0, "");

        assertFalse(result.success);
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void notificationPinUsesItsDiscoveredStrategyWithoutTouchingMediaFocus() {
        FakeBackend backend = new FakeBackend();
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(session.apply(true, 2, "", false, false, 0, "").success);

        assertEquals("device:2 address:", backend.roles.get(4));
        assertFalse(backend.roles.containsKey(5));
        assertEquals(0, backend.focusWrites);
        assertTrue(session.clear(false, true, false).success);
    }

    @Test
    public void duckingAloneWorksWithoutRoleBackendAndRestoresImplicitDefault() {
        FakeBackend backend = new FakeBackend();
        backend.help = "No supported role commands";
        backend.modes.put(SYSTEM_UI, "default");
        RootAudioTweakSession session = new RootAudioTweakSession(backend);

        assertTrue(session.apply(false, 0, "", true, false, 0, "").success);
        assertEquals("ignore", backend.modes.get(SYSTEM_UI));
        assertEquals(0, backend.roleWrites);
        assertTrue(session.clear(true, false, false).success);
        assertEquals("default", backend.modes.get(SYSTEM_UI));
    }

    @Test
    public void preexistingForeignRoleIsNeverOverwrittenOrCleared() {
        FakeBackend backend = new FakeBackend();
        backend.roles.put(5, "device:2 address:");
        RootAudioTweakSession session = new RootAudioTweakSession(backend);

        assertFalse(applyMedia(session).success);
        assertEquals("device:2 address:", backend.roles.get(5));
        assertEquals(0, backend.roleWrites);
        assertEquals(0, backend.roleClears);
        assertEquals(0, backend.focusWrites);
    }

    @Test
    public void failedSecondFocusRequestRollsBackOwnedPinAndFirstFocusChange() {
        FakeBackend backend = new FakeBackend();
        backend.failSystemUiFocusSet = true;
        RootShell.ShellResult result = new RootAudioTweakSession(backend)
                .apply(false, 0, "", true, true, 128, ADDRESS);

        assertFalse(result.success);
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertEquals("allow", backend.modes.get(SYSTEM_UI));
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void changedCapabilityOnReassertReleasesEarlierOwnedFocusBlock() {
        FakeBackend backend = new FakeBackend();
        RootAudioTweakSession session = new RootAudioTweakSession(backend);
        assertTrue(applyMedia(session).success);
        backend.help = "Unknown command";

        assertFalse(applyMedia(session).success);
        assertEquals("allow", backend.modes.get(GEARHEAD));
        assertTrue(backend.roles.isEmpty());
    }

    @Test
    public void clearingWithoutOwnershipDoesNotInventAnyRestoreCommands() {
        FakeBackend backend = new FakeBackend();
        assertTrue(new RootAudioTweakSession(backend).clear(true, true, true).success);
        assertTrue(backend.commands.isEmpty());
    }

    private static RootShell.ShellResult applyMedia(RootAudioTweakSession session) {
        return session.apply(false, 0, "", false, true, 128, ADDRESS);
    }

    private static RootShell.ShellResult applyGuardedMedia(RootAudioTweakSession session,
                                                           AtomicBoolean permit) {
        return session.apply(false, 0, "", false, true, 128, ADDRESS, permit::get);
    }

    private static final class FakeBackend implements RootAudioTweakSession.CommandRunner {
        final List<String> commands = new ArrayList<>();
        final Map<Integer, String> roles = new HashMap<>();
        final Map<String, String> modes = new HashMap<>();
        String help = "  set-device-role-for-strategy STRATEGY ROLE DEVICE ADDRESS\n"
                + "  clear-device-role-for-strategy STRATEGY ROLE\n"
                + "  get-device-role-for-strategy STRATEGY ROLE\n";
        String policy = " -STRATEGY_MEDIA (id: 5)\n -STRATEGY_SONIFICATION_RESPECTFUL (id: 4)\n";
        boolean ignoreRoleSet;
        boolean unknownReadback;
        boolean unknownFocusPolicy;
        boolean readRoleFirst;
        String readbackPrefix = "";
        boolean failRoleClear;
        boolean failSystemUiFocusSet;
        boolean failFocusRestore;
        boolean verifiedRoleSeenBeforeFirstFocusWrite;
        boolean focusRestoredBeforeFirstRoleClear;
        int roleWrites;
        int roleClears;
        int focusWrites;
        boolean roleReadBack;
        Runnable afterHelp;
        Runnable afterPolicy;
        Runnable afterOwnedRoleReadback;
        Runnable afterGearheadModeRead;
        Runnable afterGearheadFocusWrite;

        FakeBackend() {
            modes.put(GEARHEAD, "allow");
            modes.put(SYSTEM_UI, "allow");
        }

        @Override
        public RootShell.ShellResult run(String command, long timeoutMs) {
            commands.add(command);
            if (command.equals("cmd audio help")) {
                Runnable hook = afterHelp;
                afterHelp = null;
                if (hook != null) {
                    hook.run();
                }
                return ok(help);
            }
            if (command.equals("dumpsys media.audio_policy")) {
                Runnable hook = afterPolicy;
                afterPolicy = null;
                if (hook != null) {
                    hook.run();
                }
                return ok(policy);
            }
            String[] parts = command.split(" ", -1);
            if (command.startsWith("cmd audio get-")) {
                if (unknownReadback) {
                    return ok("Unknown command");
                }
                int strategy = Integer.parseInt(parts[readRoleFirst ? 4 : 3]);
                String role = roles.get(strategy);
                roleReadBack |= role != null;
                if (role != null) {
                    Runnable hook = afterOwnedRoleReadback;
                    afterOwnedRoleReadback = null;
                    if (hook != null) {
                        hook.run();
                    }
                }
                return ok(readbackPrefix + (role == null ? "devices: []" : role));
            }
            if (command.startsWith("cmd audio set-")) {
                roleWrites++;
                if (!ignoreRoleSet) {
                    roles.put(Integer.parseInt(parts[3]), "device:" + parts[5]
                            + " address:" + parts[6].replace("'", ""));
                }
                return ok("");
            }
            if (command.startsWith("cmd audio clear-")) {
                if (roleClears++ == 0) {
                    focusRestoredBeforeFirstRoleClear = !"ignore".equals(modes.get(GEARHEAD));
                }
                if (failRoleClear) {
                    return new RootShell.ShellResult(false, 1, "clear refused");
                }
                roles.remove(Integer.parseInt(parts[3]));
                return ok("");
            }
            if (command.startsWith("cmd appops get ")) {
                if (unknownFocusPolicy) {
                    return ok("Unrecognized policy output");
                }
                String mode = modes.get(parts[5]);
                if (GEARHEAD.equals(parts[5])) {
                    Runnable hook = afterGearheadModeRead;
                    afterGearheadModeRead = null;
                    if (hook != null) {
                        hook.run();
                    }
                }
                return ok("default".equals(mode) ? "No operations."
                        : "TAKE_AUDIO_FOCUS: " + mode + "; time=1s ago");
            }
            if (command.startsWith("cmd appops set ")) {
                if (focusWrites++ == 0) {
                    verifiedRoleSeenBeforeFirstFocusWrite = roleReadBack;
                }
                if (SYSTEM_UI.equals(parts[5]) && failSystemUiFocusSet) {
                    return new RootShell.ShellResult(false, 1, "set refused");
                }
                if (GEARHEAD.equals(parts[5]) && !"ignore".equals(parts[7]) && failFocusRestore) {
                    return new RootShell.ShellResult(false, 1, "restore refused");
                }
                modes.put(parts[5], parts[7]);
                if (GEARHEAD.equals(parts[5])) {
                    Runnable hook = afterGearheadFocusWrite;
                    afterGearheadFocusWrite = null;
                    if (hook != null) {
                        hook.run();
                    }
                }
                return ok("");
            }
            throw new AssertionError("Unexpected command: " + command);
        }

        private static RootShell.ShellResult ok(String output) {
            return new RootShell.ShellResult(true, 0, output);
        }
    }
}
