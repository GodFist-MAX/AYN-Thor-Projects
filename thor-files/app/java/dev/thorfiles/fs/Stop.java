package dev.thorfiles.fs;

/** Tells a call that nobody waits for it any more. {@link StopSwitch} is the one to hand out. */
public interface Stop {
    /** For calls that always run to their end. */
    Stop NEVER = new Stop() {
        @Override
        public boolean stopped() {
            return false;
        }

        @Override
        public void onStop(Runnable close) {
        }
    };

    boolean stopped();

    /**
     * Runs once when the stop comes, or right away if it has come already. It ends a call that hangs, for example by
     * closing its socket.
     */
    void onStop(Runnable close);

    /** Takes an {@link #onStop} back once its call is over, so that a long job with many files doesn't keep them all. */
    default void forget(Runnable close) {
    }

    /** Throws if the stop has come. For loops. */
    default void check() throws StoppedException {
        if (stopped()) throw new StoppedException();
    }
}
