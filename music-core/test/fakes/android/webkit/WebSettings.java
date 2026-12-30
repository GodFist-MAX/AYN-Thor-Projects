package android.webkit;

import java.util.Map;
import java.util.TreeMap;

/** Remembers what was set. */
public class WebSettings {
    public static final int MIXED_CONTENT_NEVER_ALLOW = 1;

    public final Map<String, Object> values = new TreeMap<>();

    public void setJavaScriptEnabled(boolean on) {
        values.put("javaScript", on);
    }

    public void setDomStorageEnabled(boolean on) {
        values.put("domStorage", on);
    }

    public void setMediaPlaybackRequiresUserGesture(boolean on) {
        values.put("gesture", on);
    }

    public void setMixedContentMode(int mode) {
        values.put("mixedContent", mode);
    }

    public void setSupportMultipleWindows(boolean on) {
        values.put("windows", on);
    }

    public void setAllowFileAccess(boolean on) {
        values.put("files", on);
    }

    public void setAllowContentAccess(boolean on) {
        values.put("content", on);
    }

    public void setGeolocationEnabled(boolean on) {
        values.put("location", on);
    }
}
