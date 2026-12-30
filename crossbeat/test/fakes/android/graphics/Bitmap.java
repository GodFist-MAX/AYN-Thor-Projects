package android.graphics;

/** A picture without pixels, for tests that only care which one is shown. */
public final class Bitmap {
    public int getAllocationByteCount() {
        return 4;
    }
}
