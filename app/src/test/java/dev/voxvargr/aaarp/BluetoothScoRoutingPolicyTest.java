package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class BluetoothScoRoutingPolicyTest {
    @Test
    public void coldIdleAndReconnectCannotReserveACallChannel() {
        assertEquals(BluetoothScoRoutingPolicy.Action.KEEP_SCO_CLOSED,
                BluetoothScoRoutingPolicy.action(true, true, false, false));
        // Reconnecting Android Auto is another idle pass, not communication authorization.
        assertEquals(BluetoothScoRoutingPolicy.Action.KEEP_SCO_CLOSED,
                BluetoothScoRoutingPolicy.action(true, true, false, false));
    }

    @Test
    public void playbackAndPauseBeyondFifteenSecondsDoNotChangeScoPermission() {
        // There is intentionally no playback clock in this policy: the old 15-second
        // expiry reopened Jensen SCO. The same no-communication state must remain closed.
        for (String phase : new String[]{"playing", "paused 15 seconds", "paused 3 minutes", "resumed"}) {
            assertEquals(phase, BluetoothScoRoutingPolicy.Action.KEEP_SCO_CLOSED,
                    BluetoothScoRoutingPolicy.action(true, true, false, false));
        }
    }

    @Test
    public void passiveHotwordWithoutCommunicationDoesNotOpenSco() {
        assertEquals(BluetoothScoRoutingPolicy.Action.KEEP_SCO_CLOSED,
                BluetoothScoRoutingPolicy.action(true, true, false, false));
    }

    @Test
    public void callOrAssistantSessionIsLeftAloneRatherThanReleased() {
        assertEquals(BluetoothScoRoutingPolicy.Action.LEAVE_PROTECTED_SESSION_ALONE,
                BluetoothScoRoutingPolicy.action(true, true, true, false));
        assertEquals(BluetoothScoRoutingPolicy.Action.LEAVE_PROTECTED_SESSION_ALONE,
                BluetoothScoRoutingPolicy.action(true, true, false, true));
        assertEquals(BluetoothScoRoutingPolicy.Action.LEAVE_PROTECTED_SESSION_ALONE,
                BluetoothScoRoutingPolicy.action(false, false, true, true));
    }

    @Test
    public void mediaAndBleRoutesRetainNormalRouteSelection() {
        assertEquals(BluetoothScoRoutingPolicy.Action.ROUTE,
                BluetoothScoRoutingPolicy.action(true, false, false, false));
    }

    @Test
    public void explicitOptOutKeepsExistingScoRoutingBehavior() {
        assertEquals(BluetoothScoRoutingPolicy.Action.ROUTE,
                BluetoothScoRoutingPolicy.action(false, true, false, false));
    }
}
