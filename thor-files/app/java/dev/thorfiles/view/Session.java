package dev.thorfiles.view;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

/**
 * What the rest of the device knows about what plays here: headphones and the lock screen can control it, and it makes
 * room for calls and for other players. Belongs to the main thread.
 */
final class Session {
    /** What can be asked of the one who plays. */
    interface Orders {
        void play();

        void pause();

        void next();

        void previous();

        void seek(long ms);
    }

    private static final long CAN = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
            | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;

    final MediaSession session;
    private final Context context;
    private final Orders orders;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    /** Headphones were pulled out, and it must not go on over the speaker. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            orders.pause();
        }
    };
    private boolean mine, listens, goesOn;

    Session(Context c, boolean film, Orders orders) {
        context = c.getApplicationContext();
        this.orders = orders;
        audio = context.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(Player.attributes(film))
                .setWillPauseWhenDucked(film).setOnAudioFocusChangeListener(this::focus, new Handler(Looper.getMainLooper())).build();
        session = new MediaSession(context, "FileDeck");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                orders.play();
            }

            @Override
            public void onPause() {
                orders.pause();
            }

            @Override
            public void onStop() {
                orders.pause();
            }

            @Override
            public void onSkipToNext() {
                orders.next();
            }

            @Override
            public void onSkipToPrevious() {
                orders.previous();
            }

            @Override
            public void onSeekTo(long ms) {
                orders.seek(ms);
            }
        });
    }

    private void focus(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                if (goesOn) orders.play();
                goesOn = false;
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                mine = false;
                goesOn = false;
                orders.pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                // Android turns music down by itself for a short sound, so that comes only to films.
                orders.pause();
                goesOn = true;
                break;
            default:
        }
    }

    /** Before it plays. False if something more important is going on, such as a call. */
    boolean take() {
        goesOn = false;
        if (!mine) mine = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (mine && !listens) {
            context.registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            listens = true;
        }
        return mine;
    }

    /** After it stopped. short: it goes on soon, so what played before doesn't start again. */
    void give(boolean briefly) {
        if (listens) context.unregisterReceiver(noisy);
        listens = false;
        if (briefly) return;
        if (mine) audio.abandonAudioFocusRequest(focus);
        mine = false;
        goesOn = false;
    }

    void title(String title, String artist, String album, long length, Bitmap cover) {
        MediaMetadata.Builder b = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist == null ? "" : artist).putString(MediaMetadata.METADATA_KEY_ALBUM, album == null ? "" : album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, length > 0 ? length : -1);
        if (cover != null) b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover);
        session.setMetadata(b.build());
    }

    void state(boolean playing, boolean waiting, long at, float speed) {
        session.setPlaybackState(new PlaybackState.Builder().setActions(CAN)
                .setState(playing ? waiting ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, at, playing && !waiting ? speed : 0).build());
        session.setActive(true);
    }

    void close() {
        give(false);
        session.setActive(false);
        session.release();
    }
}
