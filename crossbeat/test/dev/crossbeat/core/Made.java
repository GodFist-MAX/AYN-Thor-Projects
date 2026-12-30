package dev.crossbeat.core;

/** Makes what only the core can make, for the app's tests. */
public final class Made {
    private Made() {}

    public static Extension extension(String authority, Extension.State state) {
        return new Extension("com.example.extension", "Sample Extension", authority, "AB:CD", state);
    }
}
