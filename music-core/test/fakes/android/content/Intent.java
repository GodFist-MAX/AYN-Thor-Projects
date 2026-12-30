package android.content;

import android.net.Uri;

import java.util.HashMap;
import java.util.Map;

public class Intent {
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;

    private final Map<String, String> extras = new HashMap<>();
    private final String action;
    private final Uri data;
    private String packageName;
    private int flags;

    public Intent() {
        this(null, null);
    }

    public Intent(String action) {
        this(action, null);
    }

    public Intent(String action, Uri data) {
        this.action = action;
        this.data = data;
    }

    public String getAction() {
        return action;
    }

    public Uri getData() {
        return data;
    }

    public Intent setPackage(String name) {
        packageName = name;
        return this;
    }

    public String getPackage() {
        return packageName;
    }

    public Intent addFlags(int more) {
        flags |= more;
        return this;
    }

    public int getFlags() {
        return flags;
    }

    public Intent putExtra(String key, String value) {
        extras.put(key, value);
        return this;
    }

    public String getStringExtra(String key) {
        return extras.get(key);
    }
}
