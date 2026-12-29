package dev.voxvargr.aaarp;

import android.media.AudioDeviceInfo;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class CommunicationRouteSelectionTest {
    private final RouteDevice earpiece = route(1, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "Phone", "");
    private final RouteDevice other = route(2, AudioDeviceInfo.TYPE_BLE_HEADSET, "Other headset", "AA:BB:CC:DD:EE:FF");
    private final RouteDevice jensen = route(3, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "Jensen Media Player", "11:22:33:44:55:66");
    private static final String TARGET = "Jensen Media Player|11:22:33:44:55:66";

    @Test public void missingTargetCannotFallBackToPhone() {
        assertNull(AudioRouteController.findSelected(Collections.singletonList(earpiece), "old-key", TARGET));
    }
    @Test public void missingTargetCannotFallBackToAnotherBluetoothDevice() {
        assertNull(AudioRouteController.findSelected(Arrays.asList(earpiece, other), other.key(), TARGET));
    }
    @Test public void targetIdentitySurvivesTransientDeviceKeyChanges() {
        assertSame(jensen, AudioRouteController.findSelected(Arrays.asList(other, jensen), "old-key", TARGET));
    }
    @Test public void staleExplicitSelectionDoesNotPickAnUnselectedRoute() {
        assertNull(AudioRouteController.findSelected(Arrays.asList(earpiece, other), "old-key", null));
    }
    @Test public void explicitNonBluetoothSelectionIsStillAllowed() {
        assertSame(earpiece, AudioRouteController.findSelected(Arrays.asList(earpiece, other), earpiece.key(), null));
    }
    @Test public void unconfiguredSelectionUsesBluetoothOnly() {
        assertSame(other, AudioRouteController.findSelected(Arrays.asList(earpiece, other), "", ""));
        assertNull(AudioRouteController.findSelected(Collections.singletonList(earpiece), null, null));
    }
    @Test public void noAvailableRoutesReturnsNoSelection() {
        assertNull(AudioRouteController.findSelected(Collections.emptyList(), "old-key", TARGET));
    }
    private static RouteDevice route(int id, int type, String name, String address) {
        return new RouteDevice(id, type, name, address, false, true, true);
    }
}
