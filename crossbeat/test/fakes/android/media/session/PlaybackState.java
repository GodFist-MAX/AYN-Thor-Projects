package android.media.session;

public final class PlaybackState {
    public static final int STATE_PAUSED = 2, STATE_PLAYING = 3, STATE_BUFFERING = 6;

    private int state;
    private long position;

    public int getState() {
        return state;
    }

    public long getPosition() {
        return position;
    }

    public static final class Builder {
        private final PlaybackState made = new PlaybackState();

        public Builder setActions(long actions) {
            return this;
        }

        public Builder addCustomAction(String action, String name, int icon) {
            return this;
        }

        public Builder setState(int state, long position, float speed) {
            made.state = state;
            made.position = position;
            return this;
        }

        public PlaybackState build() {
            return made;
        }
    }
}
