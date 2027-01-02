package dev.thorfiles.apk;

import java.util.Locale;

/** A value as it stands in a compiled file: a type, a number, and the text if it is one. */
final class Value {
    static final int NOTHING = 0, REFERENCE = 1, ATTRIBUTE = 2, TEXT = 3, FLOAT = 4, DIMENSION = 5, FRACTION = 6, LATE_REFERENCE = 7, LATE_ATTRIBUTE = 8,
            DECIMAL = 0x10, HEX = 0x11, BOOLEAN = 0x12, FIRST_COLOR = 0x1C, LAST_COLOR = 0x1F;
    private static final String[] UNITS = {"px", "dp", "sp", "pt", "in", "mm"};
    /** What the last digit of a size stands for: the number has 0, 7, 15 or 23 binary digits behind the point. */
    private static final float[] SCALES = {1f / (1 << 8), 1f / (1 << 15), 1f / (1 << 23), 1f / (1L << 31)};

    final int type, data;
    final String text;

    Value(int type, int data, String text) {
        this.type = type;
        this.data = data;
        this.text = text;
    }

    /** Whether it says where the value is, and not what it is. */
    boolean isReference() {
        return type == REFERENCE || type == LATE_REFERENCE;
    }

    /** Written as "@null" or "@empty", which Android takes as if nothing was written. */
    boolean isNothing() {
        return type == NOTHING || isReference() && data == 0;
    }

    boolean isColor() {
        return type >= FIRST_COLOR && type <= LAST_COLOR;
    }

    boolean isNumber() {
        return type >= DECIMAL && type <= LAST_COLOR;
    }

    /** As a number with a point. A size comes without its unit. */
    float number() {
        if (type == FLOAT) return Float.intBitsToFloat(data);
        if (type == DIMENSION || type == FRACTION) return (data & 0xFFFFFF00) * SCALES[data >> 4 & 3];
        return data;
    }

    /** The unit of a size: 0 for pixels, 1 for dp. */
    int unit() {
        return data & 15;
    }

    /** As one would write it in a file for the app packer. References stay numbers here. */
    @Override
    public String toString() {
        switch (type) {
            case NOTHING:
                return data == 1 ? "@empty" : "@null";
            case REFERENCE:
            case LATE_REFERENCE:
                return data == 0 ? "@null" : "@" + hex(data);
            case ATTRIBUTE:
            case LATE_ATTRIBUTE:
                return "?" + hex(data);
            case TEXT:
                return text == null ? "" : text;
            case FLOAT:
                return plain(number());
            case DIMENSION:
                return plain(number()) + (unit() < UNITS.length ? UNITS[unit()] : "");
            case FRACTION:
                return plain(number() * 100) + (unit() == 1 ? "%p" : "%");
            case HEX:
                return "0x" + Integer.toHexString(data);
            case BOOLEAN:
                return data != 0 ? "true" : "false";
            default:
                return isColor() ? String.format(Locale.ROOT, "#%08x", data) : Integer.toString(data);
        }
    }

    static String hex(int id) {
        return String.format(Locale.ROOT, "0x%08x", id);
    }

    private static String plain(float f) {
        return f == Math.rint(f) && Math.abs(f) < 1e7 ? Long.toString((long) f) : Float.toString(f);
    }
}
