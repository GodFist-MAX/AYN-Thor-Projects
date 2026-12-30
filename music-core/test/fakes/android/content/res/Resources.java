package android.content.res;

import java.io.InputStream;

/** The parts of Android's own class that the core uses. */
public class Resources {
    public static class NotFoundException extends RuntimeException {
    }

    public int getIdentifier(String name, String type, String packageName) {
        return 0;
    }

    public InputStream openRawResource(int id) {
        throw new NotFoundException();
    }
}
