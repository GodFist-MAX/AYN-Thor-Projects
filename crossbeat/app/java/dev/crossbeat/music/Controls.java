package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Track;

/** The bar with the song, its buttons, and where it is. */
final class Controls extends ViewGroup {
    /** Its height next to the queue, and stacked in two rows on a narrow screen. */
    static final int HEIGHT = 224, TALL = 356;
    /** What the six buttons need beside the song. */
    private static final int BUTTONS = 632;

    private final App app = App.get;
    private final Seek seek;
    private final Song song;
    private final Btn previous, play, next, shuffle, repeat, lyrics, queue;
    /** Two rows: the song has one of its own. */
    private final boolean tall;

    /**
     * @param open     what a tap on the song does
     * @param words    shows the lyrics or takes them away
     * @param openList shows the queue on a narrow screen, where it has no panel of its own; else null
     */
    Controls(Context ctx, Runnable open, Runnable words, Runnable openList) {
        super(ctx);
        tall = openList != null;
        setWillNotDraw(false);
        Playback p = app.playback;
        seek = new Seek(ctx, 27, p::seek);
        song = new Song(ctx, open);
        previous = Btn.icon(ctx, Btn.BARE, R.drawable.ic_prev, "Previous song", 60, p::previous);
        play = Btn.icon(ctx, Btn.FILLED, R.drawable.ic_play, "Play", 66, p::toggle);
        next = Btn.icon(ctx, Btn.BARE, R.drawable.ic_next, "Next song", 60, p::next);
        shuffle = Btn.icon(ctx, Btn.BARE, R.drawable.ic_shuffle, "Shuffle", 46, () -> {
            p.shuffle(!p.queue.shuffle());
            app.notice(p.queue.shuffle() ? "Shuffle is on" : "Shuffle is off");
        });
        repeat = Btn.icon(ctx, Btn.BARE, R.drawable.ic_repeat, "Repeat", 46, () -> {
            p.cycleRepeat();
            app.notice(Playback.repeatName(p.queue.repeat()));
        });
        lyrics = Btn.icon(ctx, Btn.BARE, R.drawable.ic_lyrics, "Lyrics", 46, words);
        queue = Btn.icon(ctx, Btn.BARE, R.drawable.ic_queue, "Queue", 46, openList);
        for (View v : new View[]{seek, song, previous, play, next, shuffle, repeat, lyrics}) addView(v);
        if (tall) addView(queue);
        refresh();
    }

    Nav.Item first() {
        return play;
    }

    boolean has(Nav.Item item) {
        return ((View) item).getParent() == this;
    }

    void refresh() {
        Playback p = app.playback;
        boolean away = p.away() != null;
        song.set(p.current());
        play.icon(away ? R.drawable.ic_open : p.playing() ? R.drawable.ic_pause : R.drawable.ic_play,
                away ? "Open in YouTube Music" : p.playing() ? "Pause" : "Play");
        shuffle.on(p.queue.shuffle());
        int mode = p.queue.repeat();
        repeat.icon(mode == PlayQueue.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat, Playback.repeatName(mode));
        repeat.on(mode != PlayQueue.REPEAT_OFF);
        tick();
    }

    void lyrics(boolean on) {
        lyrics.on(on);
    }

    void tick() {
        seek.set(app.playback.position(), app.playback.duration());
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = tall ? TALL : HEIGHT;
        setMeasuredDimension(w, h);
        size(seek, w - 48 + 2 * Seek.ROOM, 64);
        size(play, 128, 128);
        size(previous, 108, 108);
        size(next, 108, 108);
        size(shuffle, 88, 88);
        size(repeat, 88, 88);
        size(lyrics, 88, 88);
        size(queue, 88, 88);
        size(song, tall ? w - 48 : w - 48 - BUTTONS, 120);
    }

    private static void size(View v, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, y = tall ? 278 : 146, mid = tall ? w / 2 : w - 24 - 346;
        put(seek, w / 2, tall ? 170 : 46);
        put(song, 24 + song.getMeasuredWidth() / 2, tall ? 76 : 146);
        put(play, mid, y);
        put(previous, mid - 122, y);
        put(next, mid + 122, y);
        if (tall) {
            put(shuffle, 80, y);
            put(repeat, 188, y);
            put(lyrics, w - 188, y);
            put(queue, w - 80, y);
        } else {
            put(shuffle, mid - 220, y);
            put(repeat, mid + 220, y);
            put(lyrics, mid + 308, y);
        }
    }

    private static void put(View v, int x, int y) {
        int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
        v.layout(x - w / 2, y - h / 2, x - w / 2 + w, y - h / 2 + h);
    }

    @Override
    protected void onDraw(Canvas c) {
        Ui.round(c, 0, 0, getWidth(), getHeight(), 30, Ui.tone().panel);
    }

    /** The cover with the title and artist. */
    private static final class Song extends View implements Nav.Item {
        private final Paint picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Matrix fit = new Matrix();
        private final Runnable open;
        private Track track;
        private Bitmap art;
        private String title = "", artist = "";
        private boolean lit;

        Song(Context ctx, Runnable open) {
            super(ctx);
            this.open = open;
            setOnClickListener(v -> {
                Pad.touched(this);
                open.run();
            });
        }

        void set(Track t) {
            Bitmap b = t == null ? null : App.get.art.small(t, later -> {
                if (track == t) art(later);
            });
            if (t == track && !title.isEmpty()) {
                if (b != null) art(b);
                return;
            }
            track = t;
            title = t == null ? "Nothing playing" : t.title;
            artist = t == null ? "Pick a song to start" : t.artist;
            setContentDescription(Texts.join(title, artist));
            art(b);
            invalidate();
        }

        private void art(Bitmap b) {
            if (b != null && b == art) return;
            art = b;
            picture.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            invalidate();
        }

        @Override
        public void navFocus(boolean on) {
            lit = on;
            invalidate();
        }

        @Override
        public void navClick() {
            open.run();
        }

        @Override
        public void navRect(Rect out) {
            out.set(0, 0, getWidth(), getHeight());
        }

        @Override
        protected void onDraw(Canvas c) {
            Tone t = Ui.tone();
            float w = getWidth(), h = getHeight(), pad = 6, size = h - 2 * pad;
            if (lit || isPressed()) Ui.round(c, 0, 0, w, h, 24, t.high);
            if (art != null) {
                float s = Math.max(size / art.getWidth(), size / art.getHeight());
                fit.setScale(s, s);
                fit.postTranslate(pad + (size - art.getWidth() * s) / 2, pad + (size - art.getHeight() * s) / 2);
                picture.getShader().setLocalMatrix(fit);
                c.drawRoundRect(pad, pad, pad + size, pad + size, 18, 18, picture);
                Ui.outline(c, pad, pad, pad + size, pad + size, 18, 2, Tone.EDGE);
            } else {
                Ui.round(c, pad, pad, pad + size, pad + size, 18, t.card);
                Ui.icon(c, R.drawable.ic_song, pad + size / 2, h / 2, 50, Tone.SOFT);
            }
            float x = pad + size + 22, room = w - x - 14;
            TextPaint a = Type.paint(Type.BOLD, 34, Tone.TEXT);
            CharSequence one = TextUtils.ellipsize(title, a, room, TextUtils.TruncateAt.END);
            c.drawText(one, 0, one.length(), x, artist.isEmpty() ? h / 2 + 12 : h / 2 - 6, a);
            TextPaint b = Type.paint(Type.REGULAR, 28, Tone.SOFT);
            CharSequence two = TextUtils.ellipsize(artist, b, room, TextUtils.TruncateAt.END);
            c.drawText(two, 0, two.length(), x, h / 2 + 34, b);
            if (lit) Ui.ring(c, 0, 0, w, h, 24);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }
    }
}
