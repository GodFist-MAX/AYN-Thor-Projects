package dev.thorfiles.view;

/**
 * How a picture lies in its file, in the numbers of EXIF: 1 is upright, 6 has to be turned to the right, 3 stands on its
 * head, 8 has to be turned to the left. 2, 7, 4 and 5 are the same four, but mirrored.
 */
final class Upright {
    private static final int[] RIGHT = {1, 6, 7, 8, 5, 2, 3, 4, 1};

    private Upright() {
    }

    /** The same after it was turned to the right so many times. */
    static int turned(int lie, int times) {
        for (int i = times & 3; i > 0; i--) lie = RIGHT[lie];
        return lie;
    }

    /** Whether width and height change places. */
    static boolean swaps(int lie) {
        return lie >= 5;
    }

    /** The nine numbers of a matrix that leads from a stored picture of this size to the one to be seen. */
    static float[] matrix(int lie, float w, float h) {
        switch (lie) {
            case 2: return of(-1, 0, w, 0, 1, 0);
            case 3: return of(-1, 0, w, 0, -1, h);
            case 4: return of(1, 0, 0, 0, -1, h);
            case 5: return of(0, 1, 0, 1, 0, 0);
            case 6: return of(0, -1, h, 1, 0, 0);
            case 7: return of(0, -1, h, -1, 0, w);
            case 8: return of(0, 1, 0, -1, 0, w);
            default: return of(1, 0, 0, 0, 1, 0);
        }
    }

    private static float[] of(float a, float b, float x, float c, float d, float y) {
        return new float[] {a, b, x, c, d, y, 0, 0, 1};
    }

    /** Where a part of the picture to be seen lies in the stored one: left, top, right and bottom for left, top, right and bottom. */
    static float[] stored(int lie, float w, float h, float[] seen) {
        float[] m = matrix(lie, w, h);
        // It only turns and mirrors, so the way back is the same with rows and columns swapped.
        float l = seen[0] - m[2], t = seen[1] - m[5], r = seen[2] - m[2], b = seen[3] - m[5];
        float x1 = m[0] * l + m[3] * t, y1 = m[1] * l + m[4] * t, x2 = m[0] * r + m[3] * b, y2 = m[1] * r + m[4] * b;
        return new float[] {Math.min(x1, x2), Math.min(y1, y2), Math.max(x1, x2), Math.max(y1, y2)};
    }
}
