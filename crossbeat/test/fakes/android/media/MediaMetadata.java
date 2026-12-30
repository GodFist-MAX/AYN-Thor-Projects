package android.media;

import android.graphics.Bitmap;

import java.util.HashMap;
import java.util.Map;

public final class MediaMetadata {
    public static final String METADATA_KEY_TITLE = "android.media.metadata.TITLE";

    private final Map<String, String> texts = new HashMap<>();

    public String getString(String key) {
        return texts.get(key);
    }

    public static final class Builder {
        private final MediaMetadata made = new MediaMetadata();

        public Builder putString(String key, String value) {
            made.texts.put(key, value);
            return this;
        }

        public Builder putLong(String key, long value) {
            return this;
        }

        public Builder putBitmap(String key, Bitmap value) {
            return this;
        }

        public MediaMetadata build() {
            return made;
        }
    }
}
