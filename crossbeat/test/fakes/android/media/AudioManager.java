package android.media;

/** Who has the speaker. The test plays the other apps. */
public class AudioManager {
    public static final String ACTION_AUDIO_BECOMING_NOISY = "android.media.AUDIO_BECOMING_NOISY";
    public static final int AUDIOFOCUS_GAIN = 1, AUDIOFOCUS_LOSS = -1, AUDIOFOCUS_LOSS_TRANSIENT = -2, AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK = -3;
    public static final int AUDIOFOCUS_REQUEST_FAILED = 0, AUDIOFOCUS_REQUEST_GRANTED = 1, AUDIOFOCUS_REQUEST_DELAYED = 2;

    public interface OnAudioFocusChangeListener {
        void onAudioFocusChange(int change);
    }

    /** The answer to the next requests. */
    public int answer = AUDIOFOCUS_REQUEST_GRANTED;
    /** The app's request, from when it's granted or waits until it's given up. */
    public AudioFocusRequest held;

    public int requestAudioFocus(AudioFocusRequest r) {
        if (answer != AUDIOFOCUS_REQUEST_FAILED) held = r;
        return answer;
    }

    public int abandonAudioFocusRequest(AudioFocusRequest r) {
        if (held == r) held = null;
        return AUDIOFOCUS_REQUEST_GRANTED;
    }

    /** Another app takes the speaker or gives it back. Android only tells an app that still holds a request. */
    public void change(int focus) {
        if (held != null) held.listener.onAudioFocusChange(focus);
    }
}
