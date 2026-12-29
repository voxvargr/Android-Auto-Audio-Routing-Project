package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.Test;

public final class CarBluetoothVolumeControllerTest {
    private static final String CAR_ROUTE = "8:88:49:2D:50:BF:4C";

    @Test
    public void verifiedCarReadbackRetainsExactRouteVolumeAndProtection() {
        CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(
                protocol(CAR_ROUTE, "5", "25", "1", "1", "1"));

        assertTrue(result.snapshot.readable);
        assertEquals(CAR_ROUTE, result.snapshot.routeKey);
        assertTrue(result.snapshot.car);
        assertEquals(5, result.snapshot.volume);
        assertEquals(25, result.snapshot.maxVolume);
        assertTrue(result.protectedAudio);
    }

    @Test
    public void headphonesWithKnownCategoryRemainReadableButCannotTriggerCarVolume() {
        CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(
                protocol("8:B8:84:11:18:D6:DF", "7", "25", "0", "0", "1"));

        assertTrue(result.snapshot.readable);
        assertFalse(result.snapshot.car);
        assertFalse(result.protectedAudio);
    }

    @Test
    public void unknownBluetoothCategoryIsUnavailableEvenWhenCarFlagIsFalse() {
        assertUnavailable(protocol(CAR_ROUTE, "5", "25", "0", "0", "0"));
        assertUnavailable(protocol(CAR_ROUTE, "5", "25", "0", "1", "0"));
        assertUnavailable(protocol("26:41:42:A9:2B:4F:94", "5", "25", "0", "0", "0"));
    }

    @Test
    public void nonBluetoothOutputDoesNotNeedBluetoothCategoryReadback() {
        CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(
                protocol("2:", "3", "25", "0", "0", "0"));

        assertTrue(result.snapshot.readable);
        assertFalse(result.snapshot.car);
        assertEquals("2:", result.snapshot.routeKey);
        assertFalse(result.protectedAudio);
    }

    @Test
    public void nonBluetoothOutputCannotClaimToBeACar() {
        assertUnavailable(protocol("2:", "5", "25", "0", "1", "1"));
        assertUnavailable(protocol("4:", "5", "25", "0", "1", "1"));
    }

    @Test
    public void classicScoCannotBeUsedAsAMediaVolumeRoute() {
        assertUnavailable(protocol("7:88:49:2D:50:BF:4C", "5", "25", "0", "1", "1"));
        assertUnavailable(protocol("7:88:49:2D:50:BF:4C", "5", "25", "0", "0", "1"));
    }

    @Test
    public void bleMediaRoutesUseTheSameVerifiedCategoryRequirement() {
        for (String type : new String[]{"26", "27"}) {
            CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(
                    protocol(type + ":41:42:A9:2B:4F:94", "5", "25", "0", "1", "1"));
            assertTrue(result.snapshot.readable);
            assertTrue(result.snapshot.car);
        }
    }

    @Test
    public void rootLogNoiseAndChangedMarkerDoNotHideAValidReadback() {
        String output = "KernelSU: using existing grant\r\n"
                + "uid=0(root) gid=0(root)\r\n"
                + protocol(CAR_ROUTE, "25", "25", "0", "1", "1")
                + "\r\nAAARP_CAR_VOLUME_CHANGED\r\n";
        CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(output);

        assertTrue(result.snapshot.readable);
        assertEquals(25, result.snapshot.volume);
        assertFalse(result.protectedAudio);
    }

    @Test
    public void duplicateProtocolMarkersAreAmbiguousAndUnavailable() {
        String valid = protocol(CAR_ROUTE, "5", "25", "0", "1", "1");
        assertUnavailable(valid + "\n" + valid);
        assertUnavailable(valid + "\n" + protocol("2:", "5", "25", "0", "0", "0"));
    }

    @Test
    public void malformedBase64AndWrongFieldCountsAreUnavailable() {
        String valid = protocol(CAR_ROUTE, "5", "25", "0", "1", "1");
        for (String encodedRoute : new String[]{"!", "A", "8:88:49", "AA+_"}) {
            assertUnavailable("AAARP_CAR_VOLUME_V1|" + encodedRoute + "|5|25|0|1|1");
        }
        assertUnavailable(valid + "|extra");
        assertUnavailable(valid.substring(0, valid.lastIndexOf('|')));
        assertUnavailable("AAARP_CAR_VOLUME_V1|");
    }

    @Test
    public void flagsMustBeLiteralZeroOrOne() {
        for (String invalid : new String[]{"", "true", "false", "2", "-1", " 1"}) {
            assertUnavailable(protocol(CAR_ROUTE, "5", "25", invalid, "1", "1"));
            assertUnavailable(protocol(CAR_ROUTE, "5", "25", "0", invalid, "1"));
            assertUnavailable(protocol(CAR_ROUTE, "5", "25", "0", "1", invalid));
        }
    }

    @Test
    public void invalidRouteKeysAndAddressesCannotBecomeReadableSnapshots() {
        for (String route : new String[]{
                "", "car", "8", "0:", "8:", "8:88492D50BF4C",
                "8:88-49-2D-50-BF-4C", "8:88:49:2D:50:BF:4C\n2:",
                "8:88:49:2D:50:BF:4C\r", "8:88:49:2D:50:BF:4C|injected",
                " 8:88:49:2D:50:BF:4C", "8:88:49:2D:50:BF:4C "
        }) {
            assertUnavailable(protocol(route, "5", "25", "0", "1", "1"));
        }
    }

    @Test
    public void invalidVolumeBoundsAndNonNumericValuesAreUnavailable() {
        for (String[] bounds : new String[][]{
                {"-1", "25"}, {"26", "25"}, {"0", "0"}, {"5", "-1"},
                {"five", "25"}, {"5", "twenty-five"}, {"2147483648", "25"},
                {"5", "2147483648"}
        }) {
            assertUnavailable(protocol(CAR_ROUTE, bounds[0], bounds[1], "0", "1", "1"));
        }
    }

    @Test
    public void nullMissingAndOversizedProtocolOutputIsUnavailable() {
        assertUnavailable(null);
        assertUnavailable("");
        assertUnavailable("ordinary root log without a protocol marker");
        assertUnavailable("AAARP_CAR_VOLUME_V2|different future protocol");
        StringBuilder output = new StringBuilder(protocol(CAR_ROUTE, "5", "25", "0", "1", "1"));
        while (output.length() <= 8192) {
            output.append('\n').append("root log noise");
        }
        assertUnavailable(output.toString());
    }

    @Test
    public void changedMarkerRequiresAnExactOutputLine() {
        assertTrue(CarBluetoothVolumeController.hasChangedMarker("AAARP_CAR_VOLUME_CHANGED"));
        assertTrue(CarBluetoothVolumeController.hasChangedMarker(
                "root log\nAAARP_CAR_VOLUME_CHANGED\n"));
        assertTrue(CarBluetoothVolumeController.hasChangedMarker(
                "root log\r\nAAARP_CAR_VOLUME_CHANGED\r\nmore root log"));
    }

    @Test
    public void markerSuffixesPrefixesAndOrdinaryRootNoiseCannotConfirmAChange() {
        for (String output : new String[]{
                null, "", "ordinary root log", "AAARP_CAR_VOLUME_CHANGED_UNCERTAIN",
                "AAARP_CAR_VOLUME_CHANGED extra", "prefix AAARP_CAR_VOLUME_CHANGED",
                " AAARP_CAR_VOLUME_CHANGED", "AAARP_CAR_VOLUME_CHANGED ",
                "AAARP_CAR_VOLUME_UNCERTAIN", "AAARP_CAR_VOLUME_REJECTED"
        }) {
            assertFalse(String.valueOf(output), CarBluetoothVolumeController.hasChangedMarker(output));
        }
    }

    private static String protocol(String route, String volume, String maxVolume,
                                   String protectedAudio, String car, String categoryKnown) {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                route.getBytes(StandardCharsets.UTF_8));
        return "AAARP_CAR_VOLUME_V1|" + encoded + "|" + volume + "|" + maxVolume
                + "|" + protectedAudio + "|" + car + "|" + categoryKnown;
    }

    private static void assertUnavailable(String output) {
        CarBluetoothVolumeController.Readback result = CarBluetoothVolumeController.parseReadback(output);
        assertFalse(String.valueOf(output), result.snapshot.readable);
        assertTrue("Unavailable readback must keep audio protected", result.protectedAudio);
        assertFalse(result.snapshot.car);
    }
}
