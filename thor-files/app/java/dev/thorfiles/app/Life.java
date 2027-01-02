package dev.thorfiles.app;

/** When the app comes and goes, for what has to stop or lock then. On the main thread. */
public interface Life {
    /** It shows on at least one display again. */
    default void front() {
    }

    /** It shows on no display any more. */
    default void back() {
    }

    /** The device's screen went dark. */
    default void dark() {
    }
}
