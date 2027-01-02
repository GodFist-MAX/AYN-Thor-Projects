package dev.thorfiles.app;

/**
 * One part of the app. {@link Registry} finds it by its class name, so a build can leave it out. Nothing outside a part
 * uses its classes directly.
 */
public interface Part {
    /**
     * Says what the part adds. Runs once when the app's process starts, on the main thread and also when only a service
     * runs, so it opens nothing and reads next to nothing.
     */
    void register(Registry r);
}
