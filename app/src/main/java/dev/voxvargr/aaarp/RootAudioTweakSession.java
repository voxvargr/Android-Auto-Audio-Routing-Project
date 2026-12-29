package dev.voxvargr.aaarp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Owns only verified changes made by this RootShell instance. */
final class RootAudioTweakSession {
    interface CommandRunner {
        RootShell.ShellResult run(String command, long timeoutMs);
    }

    private static final String GEARHEAD = "com.google.android.projection.gearhead";
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SET_ROLE = "set-device-role-for-strategy";
    private static final String CLEAR_ROLE = "clear-device-role-for-strategy";
    private static final String[] READ_ROLE = {
            "get-device-role-for-strategy", "get-devices-for-role-and-strategy"
    };
    private static final Pattern DEVICE_STATE = Pattern.compile(
            "(?i)^(?:device(?:type)?|type)\\s*[:=]\\s*(0x[0-9a-f]+|[0-9]+)\\s+"
                    + "(?:address|addr)\\s*[:=]\\s*((?:[0-9a-f]{2}:){5}[0-9a-f]{2}|)$");
    private static final Pattern MODE = Pattern.compile(
            "(?m)^\\s*TAKE_AUDIO_FOCUS:\\s*(allow|ignore|deny|default|foreground)(?:[;\\s]|$)");

    private final CommandRunner runner;
    private final Map<Integer, OwnedRole> roles = new LinkedHashMap<>();
    private final Map<String, String> focusModes = new LinkedHashMap<>();

    RootAudioTweakSession(CommandRunner runner) {
        this.runner = runner;
    }

    synchronized RootShell.ShellResult apply(boolean notifications, int notificationDevice,
                                              String notificationAddress, boolean ducking,
                                              boolean media, int mediaDevice, String mediaAddress) {
        return apply(notifications, notificationDevice, notificationAddress, ducking,
                media, mediaDevice, mediaAddress, () -> true);
    }

    synchronized RootShell.ShellResult apply(boolean notifications, int notificationDevice,
                                              String notificationAddress, boolean ducking,
                                              boolean media, int mediaDevice, String mediaAddress,
                                              RootShell.AudioTweakGuard guard) {
        StringBuilder log = new StringBuilder("AAARP audio tweak verification\n");
        try {
            checkGuard(guard);
            RoleReader readCommand = null;
            if (notifications || media) {
                RootShell.ShellResult help = execute("cmd audio help", log);
                checkGuard(guard);
                if (!help.success || !advertisesMutationContracts(help.output)) {
                    throw new VerificationFailure("Unsupported audio-role backend or ambiguous command contract; focus left unchanged");
                }
                for (String candidate : READ_ROLE) {
                    RoleReader advertised = advertisedReader(help.output, candidate);
                    if (advertised != null) {
                        readCommand = advertised;
                        break;
                    }
                }
                if (readCommand == null) {
                    throw new VerificationFailure("Audio-role backend has no advertised readable role state");
                }
                RootShell.ShellResult policy = execute("dumpsys media.audio_policy", log);
                checkGuard(guard);
                if (!policy.success) {
                    throw new VerificationFailure("Unable to discover audio product strategies");
                }
                if (notifications) {
                    applyRole(strategyId(policy.output, "STRATEGY_SONIFICATION_RESPECTFUL"),
                            notificationDevice, notificationAddress, false, readCommand, guard, log);
                }
                if (media) {
                    applyRole(strategyId(policy.output, "STRATEGY_MEDIA"),
                            mediaDevice, mediaAddress, true, readCommand, guard, log);
                }
            }
            // Focus is changed only after every requested role has been verified.
            if (media) {
                suppressFocus(GEARHEAD, guard, log);
            }
            if (ducking) {
                suppressFocus(SYSTEM_UI, guard, log);
            }
            checkGuard(guard);
            log.append("AAARP requested audio tweaks verified\n");
            return new RootShell.ShellResult(true, 0, log.toString());
        } catch (VerificationFailure failure) {
            log.append("ERROR: ").append(failure.getMessage()).append('\n');
            // Failed pinning must release an earlier AAARP-owned focus block too.
            cleanup(ducking, notifications, media, log);
            return new RootShell.ShellResult(false, 42, log.toString());
        }
    }

    synchronized RootShell.ShellResult clear(boolean ducking, boolean notifications, boolean media) {
        StringBuilder log = new StringBuilder("AAARP owned audio tweak cleanup\n");
        boolean success = cleanup(ducking, notifications, media, log);
        return new RootShell.ShellResult(success, success ? 0 : 42, log.toString());
    }

    private void applyRole(int strategy, int device, String address, boolean media,
                           RoleReader readCommand, RootShell.AudioTweakGuard guard,
                           StringBuilder log) throws VerificationFailure {
        if (device <= 0 || address == null) {
            throw new VerificationFailure("Missing requested output device");
        }
        OwnedRole desired = new OwnedRole(strategy, device, address, media, readCommand);
        RoleState before = readRole(desired, log);
        checkGuard(guard);
        if (!before.known) {
            throw new VerificationFailure("Audio-role readback is unknown or ambiguous");
        }
        if (before.matches(desired)) {
            log.append("Requested role already verified for strategy ").append(strategy).append('\n');
            return;
        }
        if (!before.empty || roles.containsKey(strategy)) {
            throw new VerificationFailure("Refusing to replace another or uncertain audio-role preference");
        }
        // Record the attempt before dispatch: a timeout may have changed external state.
        checkGuard(guard);
        roles.put(strategy, desired);
        RootShell.ShellResult set = execute("cmd audio " + SET_ROLE + " " + strategy
                + " 1 " + device + " " + quote(address), log);
        checkGuard(guard);
        RoleState after = readRole(desired, log);
        checkGuard(guard);
        if (!set.success || !after.matches(desired)) {
            throw new VerificationFailure("Requested audio role was not verified for strategy " + strategy);
        }
        log.append("Verified requested role for strategy ").append(strategy).append('\n');
    }

    private void suppressFocus(String packageName, RootShell.AudioTweakGuard guard,
                               StringBuilder log) throws VerificationFailure {
        checkGuard(guard);
        String before = readMode(packageName, log);
        checkGuard(guard);
        if (before == null) {
            throw new VerificationFailure("Cannot establish prior focus policy for " + packageName);
        }
        if ("ignore".equals(before)) {
            log.append("Existing focus ignore retained for ").append(packageName).append('\n');
            return;
        }
        checkGuard(guard);
        if (!focusModes.containsKey(packageName)) {
            focusModes.put(packageName, before);
        }
        RootShell.ShellResult set = execute(focusSet(packageName, "ignore"), log);
        checkGuard(guard);
        String after = readMode(packageName, log);
        checkGuard(guard);
        if (!set.success || !"ignore".equals(after)) {
            throw new VerificationFailure("Focus suppression was not verified for " + packageName);
        }
    }

    private boolean cleanup(boolean ducking, boolean notifications, boolean media, StringBuilder log) {
        boolean success = true;
        boolean mediaFocusRestored = true;
        // Restore focus before attempting role cleanup, including unsupported/failed pins.
        if (media) {
            mediaFocusRestored = restoreFocus(GEARHEAD, log);
            success &= mediaFocusRestored;
        }
        if (ducking) {
            success &= restoreFocus(SYSTEM_UI, log);
        }
        for (OwnedRole role : new ArrayList<>(roles.values())) {
            if ((role.media && media) || (!role.media && notifications)) {
                if (role.media && !mediaFocusRestored) {
                    log.append("ERROR: Retaining owned media role until focus restoration succeeds\n");
                    continue;
                }
                RoleState current = readRole(role, log);
                if (!current.known) {
                    log.append("ERROR: Role cleanup pending; current preference is unknown\n");
                    success = false;
                } else if (current.empty || !current.matches(role)) {
                    // An external replacement is no longer ours to remove.
                    roles.remove(role.strategy);
                    log.append("No owned role remains for strategy ").append(role.strategy).append('\n');
                } else {
                    RootShell.ShellResult clear = execute("cmd audio " + CLEAR_ROLE
                            + " " + role.strategy + " 1", log);
                    RoleState after = readRole(role, log);
                    if (after.known && after.empty) {
                        roles.remove(role.strategy);
                    }
                    if (!clear.success || !after.known || !after.empty) {
                        log.append("ERROR: Role removal not verified\n");
                        success = false;
                    }
                }
            }
        }
        return success;
    }

    private boolean restoreFocus(String packageName, StringBuilder log) {
        String prior = focusModes.get(packageName);
        if (prior == null) {
            return true;
        }
        String current = readMode(packageName, log);
        if (current == null) {
            log.append("ERROR: Focus cleanup pending; current policy is unknown\n");
            return false;
        }
        if (!"ignore".equals(current)) {
            focusModes.remove(packageName);
            log.append("External focus policy retained for ").append(packageName).append('\n');
            return true;
        }
        RootShell.ShellResult set = execute(focusSet(packageName, prior), log);
        if (set.success && prior.equals(readMode(packageName, log))) {
            focusModes.remove(packageName);
            log.append("Restored prior focus policy ").append(prior).append(" for ")
                    .append(packageName).append('\n');
            return true;
        }
        log.append("ERROR: Prior focus policy restoration not verified\n");
        return false;
    }

    private RoleState readRole(OwnedRole role, StringBuilder log) {
        RootShell.ShellResult result = execute(role.readCommand.commandFor(role.strategy), log);
        return result.success ? parseRole(result.output) : RoleState.unknown();
    }

    private String readMode(String packageName, StringBuilder log) {
        RootShell.ShellResult result = execute("cmd appops get --user current "
                + packageName + " TAKE_AUDIO_FOCUS", log);
        if (!result.success || result.output.contains("Uid mode:")) {
            return null;
        }
        if ("No operations.".equals(result.output.trim())) {
            return "default";
        }
        Matcher modes = MODE.matcher(result.output);
        if (!modes.find()) {
            return null;
        }
        String mode = modes.group(1);
        return modes.find() ? null : mode;
    }

    private RootShell.ShellResult execute(String command, StringBuilder log) {
        RootShell.ShellResult result = runner.run(command, 3000);
        log.append(command).append(" => exit=").append(result.exitCode).append('\n');
        if (!result.success) {
            log.append(result.output).append('\n');
        }
        return result;
    }

    private static String focusSet(String packageName, String mode) {
        return "cmd appops set --user current " + packageName + " TAKE_AUDIO_FOCUS " + mode;
    }

    private static void checkGuard(RootShell.AudioTweakGuard guard) throws VerificationFailure {
        try {
            if (guard != null && guard.permitsMutation()) {
                return;
            }
        } catch (RuntimeException unavailable) {
            throw new VerificationFailure("Unable to verify protected-audio/session mutation guard");
        }
        throw new VerificationFailure("Protected audio or session changed; root tweaks cancelled");
    }

    private static boolean advertisesMutationContracts(String help) {
        String[] set = advertisedArguments(help, SET_ROLE);
        String[] clear = advertisedArguments(help, CLEAR_ROLE);
        return set != null && set.length == 4 && isStrategy(set[0]) && isRole(set[1])
                && ("device".equals(set[2]) || "devicetype".equals(set[2]) || "type".equals(set[2]))
                && ("address".equals(set[3]) || "deviceaddress".equals(set[3]))
                && clear != null && clear.length == 2 && isStrategy(clear[0]) && isRole(clear[1]);
    }

    private static RoleReader advertisedReader(String help, String command) {
        String[] arguments = advertisedArguments(help, command);
        if (arguments == null || arguments.length != 2) {
            return null;
        }
        if (isStrategy(arguments[0]) && isRole(arguments[1])) {
            return new RoleReader(command, true);
        }
        if (isRole(arguments[0]) && isStrategy(arguments[1])) {
            return new RoleReader(command, false);
        }
        return null;
    }

    private static String[] advertisedArguments(String help, String command) {
        Matcher usage = Pattern.compile("(?m)^\\s*" + Pattern.quote(command)
                + "[ \\t]+([^\\r\\n]+)$").matcher(help);
        if (!usage.find()) {
            return null;
        }
        String[] arguments = usage.group(1).trim().split("[ \\t]+");
        if (usage.find()) {
            return null;
        }
        for (int index = 0; index < arguments.length; index++) {
            arguments[index] = argumentName(arguments[index]);
        }
        return arguments;
    }

    private static String argumentName(String argument) {
        return argument.replaceAll("[<>{}\\[\\]_-]", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean isStrategy(String argument) {
        return "strategy".equals(argument) || "strategyid".equals(argument);
    }

    private static boolean isRole(String argument) {
        return "role".equals(argument) || "roleid".equals(argument);
    }

    private static int strategyId(String policy, String name) throws VerificationFailure {
        Matcher ids = Pattern.compile("(?m)^\\s*-?" + Pattern.quote(name)
                + "\\s*\\(id:\\s*([0-9]+)\\)").matcher(policy);
        if (!ids.find()) {
            throw new VerificationFailure("Product strategy is unavailable: " + name);
        }
        int id;
        try {
            id = Integer.parseInt(ids.group(1));
        } catch (NumberFormatException invalid) {
            throw new VerificationFailure("Invalid product strategy identifier");
        }
        if (ids.find()) {
            throw new VerificationFailure("Ambiguous product strategy: " + name);
        }
        return id;
    }

    private static RoleState parseRole(String output) {
        String value = output.trim();
        if (value.matches("(?i)(?:devices?\\s*[:=]\\s*)?\\[\\s*]")) {
            return new RoleState(true, true, 0, "");
        }
        value = value.replaceFirst("(?i)^devices\\s*[:=]\\s*", "");
        if (value.startsWith("[")) {
            if (!value.endsWith("]")) {
                return RoleState.unknown();
            }
            value = value.substring(1, value.length() - 1).trim();
        }
        Matcher state = DEVICE_STATE.matcher(value);
        if (!state.matches()) {
            return RoleState.unknown();
        }
        int type;
        try {
            type = Integer.decode(state.group(1));
        } catch (NumberFormatException invalid) {
            return RoleState.unknown();
        }
        return new RoleState(true, false, type, state.group(2));
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static final class OwnedRole {
        final int strategy;
        final int device;
        final String address;
        final boolean media;
        final RoleReader readCommand;

        OwnedRole(int strategy, int device, String address, boolean media, RoleReader readCommand) {
            this.strategy = strategy;
            this.device = device;
            this.address = address;
            this.media = media;
            this.readCommand = readCommand;
        }
    }

    private static final class RoleReader {
        final String command;
        final boolean strategyFirst;

        RoleReader(String command, boolean strategyFirst) {
            this.command = command;
            this.strategyFirst = strategyFirst;
        }

        String commandFor(int strategy) {
            return "cmd audio " + command + (strategyFirst ? " " + strategy + " 1" : " 1 " + strategy);
        }
    }

    private static final class RoleState {
        final boolean known;
        final boolean empty;
        final int device;
        final String address;

        RoleState(boolean known, boolean empty, int device, String address) {
            this.known = known;
            this.empty = empty;
            this.device = device;
            this.address = address;
        }

        static RoleState unknown() {
            return new RoleState(false, false, 0, "");
        }

        boolean matches(OwnedRole role) {
            return known && !empty && device == role.device && address.equalsIgnoreCase(role.address);
        }
    }

    private static final class VerificationFailure extends Exception {
        VerificationFailure(String message) {
            super(message);
        }
    }
}
