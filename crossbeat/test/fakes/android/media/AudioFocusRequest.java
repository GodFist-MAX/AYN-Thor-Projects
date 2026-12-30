package android.media;

import android.os.Handler;

public final class AudioFocusRequest {
    AudioManager.OnAudioFocusChangeListener listener;

    public static final class Builder {
        private final AudioFocusRequest made = new AudioFocusRequest();

        public Builder(int gain) {}

        public Builder setAudioAttributes(AudioAttributes a) {
            return this;
        }

        public Builder setAcceptsDelayedFocusGain(boolean accepts) {
            return this;
        }

        public Builder setOnAudioFocusChangeListener(AudioManager.OnAudioFocusChangeListener l, Handler h) {
            made.listener = l;
            return this;
        }

        public AudioFocusRequest build() {
            return made;
        }
    }
}
