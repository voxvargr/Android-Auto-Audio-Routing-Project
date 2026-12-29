package dev.voxvargr.aaarp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A bounded snapshot of Android's persisted audio-device categories.
 *
 * <p>This reads the seven-field {@code audio_device_inventory} format verified on the phone.
 * It does not infer a category from a Bluetooth name or the device-advertised Bluetooth class.
 * A malformed or conflicting snapshot never produces a partial list of eligible cars.
 */
final class BluetoothAudioDeviceCategories {
    private static final int MAX_INVENTORY_LENGTH = 32768;
    private static final int CATEGORY_CAR = 4;
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}");

    private final boolean readable;
    private final Map<String, Integer> categories;
    private final String description;

    private BluetoothAudioDeviceCategories(boolean readable,
                                           Map<String, Integer> categories,
                                           String description) {
        this.readable = readable;
        this.categories = Collections.unmodifiableMap(new LinkedHashMap<>(categories));
        this.description = description;
    }

    static BluetoothAudioDeviceCategories parse(String value) {
        if (value == null || value.length() > MAX_INVENTORY_LENGTH) {
            return unreadable("Audio device categories unavailable or oversized");
        }
        String inventory = value.trim();
        if (inventory.length() == 0 || "null".equals(inventory)) {
            return unreadable("No saved audio device categories");
        }

        Map<String, Integer> categories = new LinkedHashMap<>();
        String[] records = inventory.split("\\|", -1);
        for (int index = 0; index < records.length; index++) {
            String[] fields = records[index].split(",", -1);
            if (fields.length != 7) {
                return invalidRecord(index);
            }
            try {
                int type = parseUnsignedDecimal(fields[0]);
                int internalType = parseUnsignedDecimal(fields[5]);
                int category = parseUnsignedDecimal(fields[6]);
                if (type == 0 || internalType == 0 || category > 7
                        || !isBooleanField(fields[2]) || !isBooleanField(fields[3])
                        || !isBooleanField(fields[4])) {
                    return invalidRecord(index);
                }
                String address = normalizeAddress(fields[1]);
                if (fields[1].length() > 0 && address.length() == 0) {
                    return invalidRecord(index);
                }
                if (!isSupportedBluetoothType(type)) {
                    // Built-in and unrelated devices are valid inventory entries, never cars.
                    continue;
                }
                if (address.length() == 0 || !isMatchingBluetoothInternalType(type, internalType)) {
                    return invalidRecord(index);
                }
                Integer previous = categories.get(address);
                if (previous != null && previous != category) {
                    return unreadable("Conflicting saved Bluetooth audio categories");
                }
                categories.put(address, category);
            } catch (NumberFormatException ignored) {
                return invalidRecord(index);
            }
        }
        return new BluetoothAudioDeviceCategories(true, categories,
                "Saved Bluetooth audio categories: " + categories.size() + " devices");
    }

    boolean isReadable() {
        return readable;
    }

    boolean isCar(String address) {
        if (!readable) {
            return false;
        }
        Integer category = categories.get(normalizeAddress(address));
        return category != null && category == CATEGORY_CAR;
    }

    int deviceCount() {
        return categories.size();
    }

    int carDeviceCount() {
        int count = 0;
        for (Integer category : categories.values()) {
            if (category == CATEGORY_CAR) {
                count++;
            }
        }
        return count;
    }

    String describe() {
        return description;
    }

    /** Returns an uppercase, colon-separated address, or an empty string for invalid input. */
    static String normalizeAddress(String address) {
        return address != null && ADDRESS.matcher(address).matches()
                ? address.toUpperCase(Locale.US) : "";
    }

    private static boolean isSupportedBluetoothType(int type) {
        // AudioDeviceInfo.TYPE_BLUETOOTH_SCO, TYPE_BLUETOOTH_A2DP,
        // TYPE_BLE_HEADSET and TYPE_BLE_SPEAKER.
        return type == 7 || type == 8 || type == 26 || type == 27;
    }

    private static boolean isMatchingBluetoothInternalType(int type, int internalType) {
        switch (type) {
            case 7:
                return internalType == 16 || internalType == 32 || internalType == 64;
            case 8:
                return internalType == 128 || internalType == 256 || internalType == 512;
            case 26:
                return internalType == 536870912;
            case 27:
                return internalType == 536870913;
            default:
                return false;
        }
    }

    private static boolean isBooleanField(String field) {
        return "0".equals(field) || "1".equals(field);
    }

    private static int parseUnsignedDecimal(String field) {
        if (field.length() == 0) {
            throw new NumberFormatException("Empty numeric field");
        }
        for (int index = 0; index < field.length(); index++) {
            char character = field.charAt(index);
            if (character < '0' || character > '9') {
                throw new NumberFormatException("Non-decimal numeric field");
            }
        }
        return Integer.parseInt(field);
    }

    private static BluetoothAudioDeviceCategories invalidRecord(int index) {
        return unreadable("Unrecognized audio device inventory record " + (index + 1));
    }

    private static BluetoothAudioDeviceCategories unreadable(String description) {
        return new BluetoothAudioDeviceCategories(false,
                Collections.<String, Integer>emptyMap(), description);
    }
}
