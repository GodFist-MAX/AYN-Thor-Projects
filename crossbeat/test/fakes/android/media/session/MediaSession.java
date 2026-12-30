package android.media.session;

import android.app.PendingIntent;
import android.content.Context;
import android.media.MediaMetadata;
import android.os.Bundle;
import android.os.Handler;

/** What the notification and the lock screen show, and what a headset's buttons call. */
public final class MediaSession {
    public abstract static class Callback {
        public void onPlay() {}

        public void onPause() {}

        public void onStop() {}

        public void onSkipToNext() {}

        public void onSkipToPrevious() {}

        public void onSeekTo(long ms) {}

        public void onCustomAction(String action, Bundle extras) {}
    }

    public Callback callback;
    public MediaMetadata metadata;
    public PlaybackState state;
    public boolean active;

    public MediaSession(Context ctx, String tag) {}

    public void setSessionActivity(PendingIntent i) {}

    public void setCallback(Callback c, Handler h) {
        callback = c;
    }

    public void setMetadata(MediaMetadata m) {
        metadata = m;
    }

    public void setPlaybackState(PlaybackState s) {
        state = s;
    }

    public void setActive(boolean on) {
        active = on;
    }
}
