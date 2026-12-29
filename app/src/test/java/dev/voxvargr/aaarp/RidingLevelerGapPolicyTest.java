package dev.voxvargr.aaarp;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class RidingLevelerGapPolicyTest {
    @Test
    public void disablingOnlyRidingEqDuringASongGapKeepsTheSameLevelerEligible() {
        assertTrue(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike|strong"));
        assertTrue(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=false", "bike|strong"));
    }

    @Test
    public void changingLevelerModeInvalidatesThePreviousGapHold() {
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike|gentle"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike|off"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=false", "bike|stronger"));
    }

    @Test
    public void changingConnectionProfileInvalidatesThePreviousGapHold() {
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "car|strong"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike2|strong"));
    }

    @Test
    public void missingKeysCannotAuthorizeAHold() {
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(null, "bike|strong"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap("bike|strong|ridingEq=true", null));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(null, null));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap("", "bike|strong"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap("bike|strong|ridingEq=true", ""));
    }

    @Test
    public void malformedEffectKeysCannotAuthorizeAHold() {
        for (String active : new String[]{"bike|strong", "bike|strong|ridingEq=",
                "bike|strong|ridingEq=maybe", "bike|strong|ridingEq=true|unexpected",
                "bike|strong|ridingEq=truefalse"}) {
            assertFalse(active, RoutingMonitorService.sameLevelerForPlaybackGap(active, "bike|strong"));
        }
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike"));
        assertFalse(RoutingMonitorService.sameLevelerForPlaybackGap(
                "bike|strong|ridingEq=true", "bike|strong|ridingEq=true"));
    }
}
