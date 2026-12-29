package dev.voxvargr.aaarp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class BluetoothAudioDeviceCategoriesTest {
    private static final String CAR = "88:49:2D:50:BF:4C";
    private static final String HEADPHONES = "B8:84:11:18:D6:DF";
    private static final String CAR_RECORD = "8," + CAR + ",0,0,0,128,4";

    @Test
    public void verifiedPhoneInventoryRecognizesCarsAcrossProfilesAndExcludesHeadphones() {
        BluetoothAudioDeviceCategories snapshot = BluetoothAudioDeviceCategories.parse(
                "2,,0,0,0,2,0|4,,0,0,0,8,0"
                        + "|8," + HEADPHONES + ",1,0,0,128,3"
                        + "|7," + HEADPHONES + ",0,0,0,32,3"
                        + "|" + CAR_RECORD + "|7," + CAR + ",0,0,0,64,4"
                        + "|8,41:42:A9:2B:4F:94,0,0,0,128,4"
                        + "|7,41:42:A9:2B:4F:94,0,0,0,16,4"
                        + "|26,41:42:A9:2B:4F:94,0,0,0,536870912,4"
                        + "|8,00:5D:60:97:22:DA,0,0,0,128,4"
                        + "|8,1C:50:1E:8C:4D:8A,0,0,0,128,4\r\n");

        assertTrue(snapshot.isReadable());
        assertEquals(5, snapshot.deviceCount());
        assertEquals(4, snapshot.carDeviceCount());
        assertTrue(snapshot.isCar(CAR));
        assertTrue(snapshot.isCar("41:42:A9:2B:4F:94"));
        assertTrue(snapshot.isCar("00:5D:60:97:22:DA"));
        assertTrue(snapshot.isCar("1C:50:1E:8C:4D:8A"));
        assertFalse(snapshot.isCar(HEADPHONES));
        assertFalse(snapshot.isCar("00:00:00:00:00:00"));
    }

    @Test
    public void addressCaseIsNormalizedWithoutGuessingMalformedOrPartialAddresses() {
        BluetoothAudioDeviceCategories snapshot = BluetoothAudioDeviceCategories.parse(
                CAR_RECORD.toLowerCase(java.util.Locale.US));

        assertTrue(snapshot.isCar(CAR));
        assertTrue(snapshot.isCar(CAR.toLowerCase(java.util.Locale.US)));
        assertFalse(snapshot.isCar("88492D50BF4C"));
        assertFalse(snapshot.isCar("88-49-2D-50-BF-4C"));
        assertFalse(snapshot.isCar(" " + CAR));
        assertFalse(snapshot.isCar("F600_1B1A772C"));
        assertFalse(snapshot.isCar(null));
    }

    @Test
    public void nullEmptyAndUnavailableSettingsNeverProduceAnEligibleCar() {
        for (String value : new String[]{null, "", " \r\n", "null", "Permission denied"}) {
            assertUnreadable(value);
        }
    }

    @Test
    public void malformedOrTruncatedRecordInvalidatesEarlierEligibleCar() {
        for (String suffix : new String[]{
                "", "8," + HEADPHONES + ",0,0,0,128",
                "8," + HEADPHONES + ",0,0,0,128,3,extra",
                "8,invalid,0,0,0,128,4",
                "8," + HEADPHONES + ",0,0,0,128,99",
                "8," + HEADPHONES + ",0,0,0,128,-1",
                "8," + HEADPHONES + ",2,0,0,128,3",
                "8," + HEADPHONES + ",0,true,0,128,3",
                "8," + HEADPHONES + ",0,0,0,999999999999999,3",
                "8," + HEADPHONES + ",0,0,0,128,3\n[AAARP diagnostics truncated]"
        }) {
            assertUnreadable(CAR_RECORD + "|" + suffix);
        }
    }

    @Test
    public void conflictingProfileCategoriesInvalidateTheWholeSnapshot() {
        assertUnreadable(CAR_RECORD + "|7," + CAR + ",0,0,0,64,3");
        assertUnreadable(CAR_RECORD + "|26," + CAR + ",0,0,0,536870912,0");
    }

    @Test
    public void matchingDuplicateProfilesCountOneDevice() {
        BluetoothAudioDeviceCategories snapshot = BluetoothAudioDeviceCategories.parse(
                CAR_RECORD + "|" + CAR_RECORD + "|7," + CAR + ",0,0,0,16,4");

        assertTrue(snapshot.isReadable());
        assertEquals(1, snapshot.deviceCount());
        assertEquals(1, snapshot.carDeviceCount());
    }

    @Test
    public void unrelatedOrBuiltInDevicesDoNotBecomeBluetoothCars() {
        BluetoothAudioDeviceCategories snapshot = BluetoothAudioDeviceCategories.parse(
                "2,,0,0,0,2,4|23," + CAR + ",0,0,0,134217728,4");

        assertTrue(snapshot.isReadable());
        assertEquals(0, snapshot.deviceCount());
        assertFalse(snapshot.isCar(CAR));
    }

    @Test
    public void bluetoothProfileMustHaveAnAddressAndMatchingNativeDeviceType() {
        assertUnreadable("8,,0,0,0,128,4");
        assertUnreadable("8," + CAR + ",0,0,0,2,4");
        assertUnreadable("26," + CAR + ",0,0,0,128,4");
    }

    @Test
    public void allRecognizedBluetoothMediaProfilesCanStoreACarCategory() {
        for (String record : new String[]{
                "8," + CAR + ",0,0,0,128,4",
                "8," + CAR + ",0,0,0,256,4",
                "8," + CAR + ",0,0,0,512,4",
                "26," + CAR + ",0,0,0,536870912,4",
                "27," + CAR + ",0,0,0,536870913,4"
        }) {
            assertTrue(record, BluetoothAudioDeviceCategories.parse(record).isCar(CAR));
        }
    }

    @Test
    public void oversizedSnapshotIsRejected() {
        StringBuilder oversized = new StringBuilder();
        while (oversized.length() <= 32768) {
            oversized.append(CAR_RECORD).append('|');
        }
        assertUnreadable(oversized.toString());
    }

    private static void assertUnreadable(String value) {
        BluetoothAudioDeviceCategories snapshot = BluetoothAudioDeviceCategories.parse(value);
        assertFalse(String.valueOf(value), snapshot.isReadable());
        assertFalse(snapshot.isCar(CAR));
        assertEquals(0, snapshot.deviceCount());
        assertEquals(0, snapshot.carDeviceCount());
    }
}
