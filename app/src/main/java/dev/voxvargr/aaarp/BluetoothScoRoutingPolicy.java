package dev.voxvargr.aaarp;

/** SCO is a communication channel, not a route to reserve while waiting for music. */
final class BluetoothScoRoutingPolicy {
    enum Action {
        ROUTE,
        KEEP_SCO_CLOSED,
        LEAVE_PROTECTED_SESSION_ALONE
    }

    private BluetoothScoRoutingPolicy() { }

    static Action action(boolean avoidCallQualityBluetooth, boolean selectedRouteIsSco,
                         boolean communicationActive, boolean assistantActive) {
        if (communicationActive || assistantActive) {
            return Action.LEAVE_PROTECTED_SESSION_ALONE;
        }
        // Deliberately independent of playback state, pause duration and hotword activity.
        // None of those is evidence that a communication session needs our SCO request.
        return avoidCallQualityBluetooth && selectedRouteIsSco
                ? Action.KEEP_SCO_CLOSED
                : Action.ROUTE;
    }
}
