package dev.crossbeat.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Track;

import java.util.Date;

/**
 * Now Playing: the artwork, its colors, and the song, with its lyrics beside it if the user likes. It has the top
 * screen to itself, or stands next to the deck on one display, where it also opens in full with buttons of its own.
 */
final class NowView extends FrameLayout implements Playback.Listener, Library.Listener, Look.Listener, Songbook.Listener {
    /** On a display of its own, beside the deck, and in full over the deck. */
    static final int TOP = 0, SIDE = 1, FULL = 2;

    private final App app = App.get;
    private final Playback playback = app.playback;
    private final Seek seek;
    private final VideoBox video;
    private final Btn music, tube, close, previous, play, next, shuffle, repeat, below, words;
    private final LyricsPane lyrics;
    private int mode;
    private final Runnable tap;
    /** The other screen shows something else than the deck. */
    private boolean alone;

    private final Paint image = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix fit = new Matrix();
    private final RectF frame = new RectF(), box = new RectF();
    private Art.Large cover, before;
    private float fade = 1;
    private ValueAnimator fader;
    private boolean pressed;

    private final Bitmap plain;
    private int width, height;
    private Track track, upNext;
    private Bitmap nextArt;
    private StaticLayout title;
    private String artist = "", album = "", from = "";
    /** Why the song doesn't play, or null. */
    private StaticLayout note;
    /** Whether there's a line at the bottom with what comes next, and whether the text is in the middle under the picture. */
    private boolean strip, middle;
    /** The text is to the right of the picture. */
    private boolean wide;
    /** The lyrics show, and whether there's room for them. */
    private boolean sung, fits;
    private float artistSize, albumSize;
    private int titleTop, columnLeft, columnRight, artistY, albumY, fromY, noteY;
    private String clock = "";

    /**
     * @param tap  what a tap on the artwork does
     * @param shut closes the full view, or on a screen of its own brings the deck back to the other one
     */
    NowView(Screen screen, int mode, Runnable tap, Runnable shut) {
        super(screen);
        this.mode = mode;
        this.tap = tap;
        setWillNotDraw(false);
        shade.setShadowLayer(60, 0, 26, 0x99000000);
        plain = Art.plain();
        Context ctx = getContext();
        seek = new Seek(ctx, 28, playback::seek);
        video = new VideoBox(ctx, () -> {
            if (getVisibility() != VISIBLE) tap.run();
        });
        music = new Btn(ctx, Btn.FILLED, R.drawable.ic_open, "YouTube Music", () -> Links.open(screen, playback.current(), true)).text(30);
        tube = new Btn(ctx, Btn.CARD, R.drawable.ic_video, "YouTube", () -> Links.open(screen, playback.current(), false)).text(30).edge();
        close = Btn.icon(ctx, Btn.CARD, R.drawable.ic_close, "Close", 42, shut).edge();
        previous = Btn.icon(ctx, Btn.CARD, R.drawable.ic_prev, "Previous song", 54, playback::previous).edge();
        play = Btn.icon(ctx, Btn.FILLED, R.drawable.ic_play, "Play", 66, playback::toggle);
        next = Btn.icon(ctx, Btn.CARD, R.drawable.ic_next, "Next song", 54, playback::next).edge();
        shuffle = Btn.icon(ctx, Btn.CARD, R.drawable.ic_shuffle, "Shuffle", 42, () -> playback.shuffle(!playback.queue.shuffle())).edge();
        repeat = Btn.icon(ctx, Btn.CARD, R.drawable.ic_repeat, "Repeat", 42, playback::cycleRepeat).edge();
        below = new Btn(ctx, Btn.CARD, R.drawable.ic_screens, "Show the library below", shut).text(28).edge();
        words = Btn.icon(ctx, Btn.CARD, R.drawable.ic_lyrics, "Lyrics", 42, this::lyrics).edge();
        lyrics = new LyricsPane(ctx, "Now Playing", () -> this.mode == FULL ? play : seek);
        for (View v : new View[]{video, seek, music, tube, close, shuffle, previous, play, next, repeat, below, words, lyrics}) addView(v);
    }

    /** Shows the lyrics beside the song or takes them away. Where there's no room for them, the deck has a page for them. */
    private void lyrics() {
        if (fits) app.songbook.shown(!app.songbook.shown());
        else app.deck(Deck::lyrics);
    }

    /** B. False when there was nothing to close in the lyrics. */
    boolean unwind() {
        return sung && lyrics.unwind();
    }

    void alone(boolean on) {
        if (alone == on) return;
        alone = on;
        arrange();
    }

    Playback.Video video() {
        return video;
    }

    void mode(int m) {
        if (mode == m) return;
        mode = m;
        arrange();
        requestLayout();
    }

    Nav.Item first() {
        return playback.away() != null ? music : play;
    }

    // ---- while it's visible

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            seek.set(playback.position(), playback.duration());
            String now = DateFormat.getTimeFormat(getContext()).format(new Date());
            if (!now.equals(clock)) {
                clock = now;
                invalidate();
            }
            postDelayed(this, Ui.beat());
        }
    };

    void start() {
        playback.add(this);
        app.library.add(this);
        app.look.add(this);
        app.songbook.add(this);
        cover = playback.cover();
        fade = 1;
        onPlayback();
        tick.run();
    }

    void stop() {
        playback.remove(this);
        app.library.remove(this);
        app.look.remove(this);
        app.songbook.remove(this);
        removeCallbacks(tick);
    }

    @Override
    public void onLibrary() {
        if (track == null) invalidate();
    }

    @Override
    public void onLyrics() {
        if (sung != (fits && app.songbook.shown())) arrange();
    }

    @Override
    public void onTone() {
        Ui.repaint(this);
    }

    @Override
    public void onPlayback() {
        Track t = playback.current();
        show(playback.cover());
        track = t;
        Track coming = playback.coming();
        if (coming != upNext) nextArt = null;
        upNext = coming;
        Bitmap small = coming == null ? null : app.art.small(coming, b -> {
            if (upNext != coming) return;
            nextArt = b;
            invalidate();
        });
        if (small != null) nextArt = small;
        play.icon(playback.playing() ? R.drawable.ic_pause : R.drawable.ic_play, playback.playing() ? "Pause" : "Play");
        shuffle.on(playback.queue.shuffle());
        int r = playback.queue.repeat();
        repeat.icon(r == PlayQueue.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat, Playback.repeatName(r));
        repeat.on(r != PlayQueue.REPEAT_OFF);
        seek.set(playback.position(), playback.duration());
        arrange();
        setContentDescription(t == null ? "Nothing playing" : Texts.join(t.title, t.artist, t.album));
    }

    /** Fades from one cover to the next. A fade that has only begun goes on with the newer one. */
    private void show(Art.Large l) {
        if (l == cover) return;
        boolean begun = fader != null && fader.isRunning() && fade < 0.5f;
        if (!begun) before = cover;
        cover = l;
        if (begun) return;
        if (fader != null) fader.cancel();
        fader = ValueAnimator.ofFloat(0, 1);
        fader.setDuration(420);
        fader.setInterpolator(Ui.EASE);
        fader.addUpdateListener(a -> {
            fade = (float) a.getAnimatedValue();
            if (fade >= 1) before = null;
            invalidate();
        });
        fader.start();
    }

    // ---- where everything goes

    /** A new size changes which views there are and where, so that comes before they are measured. */
    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        if (w != width || h != height) {
            width = w;
            height = h;
            arrange();
        }
        super.onMeasure(wSpec, hSpec);
    }

    private void arrange() {
        int w = width, h = height;
        if (w == 0 || h == 0) return;
        boolean on = track != null, watch = playback.video(), full = mode == FULL, away = on && playback.away() != null;
        String why = away ? playback.away() : on ? playback.trouble() : "";
        // Beside the lyrics the title starts at the left, and it's laid out to find out whether they fit.
        middle = false;
        Split split = on && why.isEmpty() ? new Split(mode, w, h, watch, (int) Math.ceil(least()), mode == TOP && alone ? below.natural(76) : 0,
                room -> words(room, Split.column(mode, w, h, watch))) : null;
        fits = split != null && split.fits;
        sung = fits && app.songbook.shown();
        words.on(sung);
        Ui.show(words, on && mode != SIDE);
        Ui.show(close, full);
        Ui.show(below, mode == TOP && alone);
        int corner = w - Split.EDGE - Split.CORNER;
        place(close, corner, Split.EDGE, Split.CORNER, Split.CORNER);
        if (full) corner -= Split.CORNER + Split.BETWEEN;
        place(words, corner, Split.EDGE, Split.CORNER, Split.CORNER);
        Ui.show(lyrics, sung);
        if (sung) {
            beside(split, watch);
            requestLayout();
            invalidate();
            return;
        }
        if (on) corner -= Split.BETWEEN;
        else corner = w - Split.EDGE;
        wide = mode != SIDE && w >= h * 1.45f;
        middle = !wide && mode != SIDE;
        artistSize = watch ? 38 : wide ? 48 : 38;
        albumSize = watch ? 30 : wide ? 36 : 30;
        if (wide) {
            float bw = watch ? Math.min(w * 0.68f, 1280) : Math.min(h - 280, w * 0.42f), bh = watch ? Math.max(bw * 9 / 16, least()) : bw;
            float left = watch ? 64 : 100, top = (h - bh) / 2 - (watch ? 20 : 30);
            box.set(left, top, left + bw, top + bh);
            columnLeft = Math.round(box.right) + (watch ? 56 : 90);
            columnRight = w - (watch ? 56 : 100);
        } else {
            columnLeft = watch ? 40 : mode == SIDE ? 60 : 80;
            columnRight = w - columnLeft;
        }
        int room = columnRight - columnLeft, first = Math.min(room, music.natural(84)), second = tube.natural(84);
        note = why.isEmpty() ? null : lay(why, Type.MEDIUM, 29, 29, room - 48, wide ? 5 : 2);
        float titleSize = watch ? wide ? 56 : 46 : wide ? 88 : mode == SIDE ? 52 : 60;
        title = lay(on ? track.title : "", Type.HEAVY, titleSize, wide && !watch ? 60 : titleSize * 0.8f, room, !wide || note != null ? 2 : watch ? 4 : 3);
        artist = on ? track.artist : "";
        album = on && !track.album.equals(Library.UNKNOWN_ALBUM) ? track.album : "";
        from = on && !playback.from().isEmpty() ? "Playing from " + playback.from() : on ? "Playing" : "";

        boolean beside = first + 20 + second <= room;
        int noteHeight = note == null ? 0 : note.getHeight() + 12;
        // Under the text: the note with the ways to YouTube, or the position. The panel leaves the position to the deck's bar.
        int under = away ? noteHeight + (beside ? 102 : 202) : note != null ? noteHeight : mode == SIDE ? 0 : 84;
        int buttons = full ? 176 : 0;
        int block = (wide ? 52 : 0) + title.getHeight() + Math.round(artistSize * 1.5f) + (album.isEmpty() ? 0 : Math.round(albumSize * 1.5f))
                + (under > 0 ? 34 + under : 0) + buttons;
        strip = wide || !full && !(mode == SIDE && away);
        int y;
        if (wide) {
            y = Math.round(watch ? (h - block) / 2f : box.centerY() - block / 2f);
        } else {
            int left = h - block - (strip ? 150 : 40) - (mode == SIDE ? 36 : 44);
            picture(watch, mode == SIDE ? 92 : 60, left);
            // Nothing lies over the picture, not even a button of this screen.
            if (mode != SIDE && box.right > corner - (mode == TOP && alone ? below.natural(76) : 0) - 20) picture(watch, 140, left);
            y = Math.round(box.bottom) + (mode == SIDE ? 36 : 44);
        }
        fromY = y + 28;
        if (wide) y += 52;
        titleTop = y;
        y += title.getHeight();
        artistY = y + Math.round(artistSize * 1.12f);
        y += Math.round(artistSize * 1.5f);
        albumY = y + Math.round(albumSize * 0.98f);
        if (!album.isEmpty()) y += Math.round(albumSize * 1.5f);
        y += 34;
        noteY = y - 6;

        place(below, corner - below.natural(76), Split.EDGE + (Split.CORNER - 76) / 2, below.natural(76), 76);
        Ui.show(video, watch);
        if (watch) place(video, Math.round(box.left), Math.round(box.top), Math.round(box.width()), Math.round(box.height()));
        // In the panel the deck's own bar has all of these already.
        Ui.show(seek, on && note == null && mode != SIDE);
        place(seek, columnLeft - Seek.ROOM, y, room + 2 * Seek.ROOM, 72);
        Ui.show(music, away);
        Ui.show(tube, away);
        int x = columnLeft + (middle ? (room - first - (beside ? 20 + second : 0)) / 2 : 0);
        place(music, x, y + noteHeight, first, 84);
        if (beside) place(tube, x + first + 20, y + noteHeight, second, 84);
        else place(tube, x, y + noteHeight + 100, first, 84);
        buttons(full, columnLeft, columnRight, y + under + 40 + 68);
        requestLayout();
        invalidate();
    }

    /** The five buttons in a row, around the middle of this room. */
    private void buttons(boolean on, int left, int right, int y) {
        for (View v : new View[]{shuffle, previous, play, next, repeat}) Ui.show(v, on);
        if (!on) return;
        int mid = (left + right) / 2, step = Math.min(148, (right - left) / 5);
        center(play, mid, y, 136);
        center(previous, mid - step - 6, y, 104);
        center(next, mid + step + 6, y, 104);
        center(shuffle, mid - 2 * step - 4, y, 88);
        center(repeat, mid + 2 * step + 4, y, 88);
    }

    /** With the lyrics beside it, the song only keeps its picture, title, and artist. */
    private void beside(Split s, boolean watch) {
        strip = wide = false;
        note = null;
        album = from = "";
        place(video, s.picture);
        Ui.show(video, watch);
        Ui.show(music, false);
        Ui.show(tube, false);
        if (s.picture == null) box.setEmpty();
        else box.set(s.picture.left, s.picture.top, s.picture.right, s.picture.bottom);
        artist = s.text == null ? "" : track.artist;
        if (s.text != null) {
            int high = title.getHeight() + Math.round(artistSize * 1.5f);
            columnLeft = s.text.left;
            columnRight = s.text.right;
            titleTop = s.text.top + Math.max(0, (s.text.height() - high) / 2);
            artistY = titleTop + title.getHeight() + Math.round(artistSize * 1.12f);
        }
        Ui.show(seek, s.seek != null);
        if (s.seek != null) place(seek, s.seek.left - Seek.ROOM, s.seek.top, s.seek.width() + 2 * Seek.ROOM, s.seek.height());
        if (s.buttons != null) buttons(true, s.buttons.left, s.buttons.right, (s.buttons.top + s.buttons.bottom) / 2);
        else buttons(false, 0, 0, 0);
        int size = below.natural(76);
        place(below, s.corner > 0 ? columnLeft : width - Split.EDGE - Split.CORNER - Split.BETWEEN - size, Split.EDGE + (Split.CORNER - 76) / 2, size, 76);
        place(lyrics, s.lyrics);
        lyrics.corner(s.corner);
    }

    /** Lays out the title for the lyrics' side and tells how high it is with the artist: two lines of it in a column, or one. */
    private int words(int room, boolean column) {
        title = lay(track.title, Type.HEAVY, column ? 52 : 44, column ? 40 : 34, room, column ? 2 : 1);
        artistSize = column ? 36 : 32;
        return title.getHeight() + Math.round(artistSize * 1.5f);
    }

    /** Puts the picture under what's at the top of a tall window, with as much room as the text leaves. */
    private void picture(boolean watch, int top, int bottom) {
        float w = width, h = Math.max(160, bottom - top);
        if (watch) {
            h = Math.max(least(), Math.min(h, (w - 48) * 9 / 16));
            w = Math.min(w - 48, Math.max(h * 16 / 9, least()));
        } else {
            w = h = Math.min(h, mode == SIDE ? Math.min(w - 120, height * 0.56f) : Math.min(w - 160, height * 0.44f));
        }
        float y = top + Math.max(0, bottom - top - h) / 3;
        box.set((width - w) / 2, y, (width + w) / 2, y + h);
    }

    /** YouTube asks for at least 200 dp each way. */
    private float least() {
        return Ui.dp(this, 212);
    }

    private static void place(View v, int x, int y, int w, int h) {
        LayoutParams p = (LayoutParams) v.getLayoutParams();
        p.leftMargin = x;
        p.topMargin = y;
        p.width = w;
        p.height = h;
    }

    private static void place(View v, Split.Box b) {
        if (b != null) place(v, b.left, b.top, b.width(), b.height());
    }

    private static void center(View v, int x, int y, int size) {
        place(v, x - size / 2, y - size / 2, size, size);
    }

    /** The text as large as it fits in its lines. */
    private StaticLayout lay(String s, int weight, float size, float least, int room, int lines) {
        while (true) {
            TextPaint p = new TextPaint(Type.paint(weight, size, Tone.TEXT));
            StaticLayout l = StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, room)).setIncludePad(false)
                    .setAlignment(middle ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0, 1.04f).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
            boolean cut = l.getLineCount() > lines || l.getLineCount() > 0 && l.getEllipsisCount(l.getLineCount() - 1) > 0;
            if (!cut || size <= least) return l;
            size = Math.max(least, size - 6);
        }
    }

    // ---- drawing

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        boolean on = track != null;
        if (before != null && fade < 1) backdrop(c, before.backdrop, 1);
        else if (cover == null || !on) backdrop(c, plain, 1);
        if (cover != null && on) backdrop(c, cover.backdrop, before == null && fade >= 1 ? 1 : fade);
        if (!on) {
            idle(c, w, h);
            return;
        }
        if (!playback.video() && !box.isEmpty()) {
            float in = pressed ? 8 : 0, round = Math.min(34, box.height() * 0.16f);
            frame.set(box.left + in, box.top + in, box.right - in, box.bottom - in);
            shade.setColor(0xFF101216);
            c.drawRoundRect(frame, round, round, shade);
            if (before != null && fade < 1) picture(c, before.art, 1, round);
            if (cover != null) picture(c, cover.art, before == null ? 1 : fade, round);
            Ui.outline(c, frame.left, frame.top, frame.right, frame.bottom, round, 3, Tone.EDGE);
        }
        if (sung && mode == SIDE) return;
        int room = columnRight - columnLeft;
        if (wide) line(c, from, Type.paint(Type.MEDIUM, 30, Tone.SOFT), columnLeft, fromY, room, false);
        c.save();
        c.translate(columnLeft, titleTop);
        title.draw(c);
        c.restore();
        line(c, artist, Type.paint(Type.MEDIUM, artistSize, Tone.TEXT), columnLeft, artistY, room, middle);
        line(c, album, Type.paint(Type.REGULAR, albumSize, Tone.SOFT), columnLeft, albumY, room, middle);
        if (note != null) {
            float start = note.getWidth();
            for (int i = 0; i < note.getLineCount(); i++) start = Math.min(start, note.getLineLeft(i));
            Ui.icon(c, R.drawable.ic_info, columnLeft + start + 18, noteY + 19, 36, Tone.WARN);
            c.save();
            c.translate(columnLeft + 48, noteY);
            note.draw(c);
            c.restore();
        }
        if (strip) strip(c, h);
    }

    /** What comes next, and the time. */
    private void strip(Canvas c, int h) {
        float y = h - (wide ? 74 : 92), x = wide ? 100 : columnLeft, right = getWidth() - (wide ? 100 : x), size = 84;
        if (playback.video() && y - size / 2 < box.bottom + 12) return;
        if (mode != SIDE) {
            TextPaint p = Type.digits(Type.BOLD, 40, Tone.TEXT);
            float cw = p.measureText(clock);
            c.drawText(clock, right - cw, y + 14, p);
            right -= cw + 60;
        }
        if (upNext == null) return;
        frame.set(x, y - size / 2, x + size, y + size / 2);
        if (nextArt != null) {
            shader(nextArt);
            c.drawRoundRect(frame, 14, 14, image);
        } else {
            Ui.round(c, frame.left, frame.top, frame.right, frame.bottom, 14, Ui.tone().card);
        }
        Ui.outline(c, frame.left, frame.top, frame.right, frame.bottom, 14, 2, Tone.EDGE);
        float tx = x + size + 24, room = right - tx;
        line(c, "Up next", Type.paint(Type.MEDIUM, 26, Tone.SOFT), tx, y - 10, room, false);
        line(c, Texts.join(upNext.title, upNext.artist), Type.paint(Type.MEDIUM, 32, Tone.TEXT), tx, y + 28, room, false);
    }

    private void idle(Canvas c, int w, int h) {
        String head, text;
        switch (app.library.state) {
            case NO_PERMISSION:
                head = "Let CrossBeat see your music";
                text = mode == TOP ? "Choose Allow on the bottom screen to get started." : "Choose Allow in the library to get started.";
                break;
            case LOADING:
                head = "CrossBeat";
                text = "Looking for your music";
                break;
            default:
                head = app.library.songs.isEmpty() ? "No music on this device yet" : "What do you want to hear?";
                text = app.library.songs.isEmpty() ? "Copy songs to the Music folder, or bring in your TikTok likes."
                        : "Pick a song, or press X to shuffle everything.";
        }
        float size = mode == SIDE ? 150 : 200, y = h / 2f - 150;
        Ui.icon(c, R.drawable.ic_mark, w / 2f, y, size, Tone.BRAND.accent);
        y += size / 2 + 70;
        y = centered(c, head, mode == SIDE ? 44 : 72, Type.HEAVY, Tone.TEXT, w, y) + 26;
        centered(c, text, mode == SIDE ? 30 : 38, Type.MEDIUM, Tone.SOFT, w, y);
    }

    private static float centered(Canvas c, String s, float size, int weight, int color, int w, float y) {
        TextPaint p = new TextPaint(Type.paint(weight, size, color));
        StaticLayout l = StaticLayout.Builder.obtain(s, 0, s.length(), p, w - 120).setIncludePad(false)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0, 1.08f).build();
        c.save();
        c.translate(60, y);
        l.draw(c);
        c.restore();
        return y + l.getHeight();
    }

    private static void line(Canvas c, String s, TextPaint p, float x, float y, float room, boolean middle) {
        if (s.isEmpty() || room <= 0) return;
        CharSequence e = TextUtils.ellipsize(s, p, room, TextUtils.TruncateAt.END);
        if (middle) x += (room - p.measureText(e, 0, e.length())) / 2;
        c.drawText(e, 0, e.length(), x, y, p);
    }

    private void backdrop(Canvas c, Bitmap b, float alpha) {
        int w = getWidth(), h = getHeight();
        float s = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
        image.setShader(null);
        image.setAlpha(Math.round(255 * alpha));
        fit.setScale(s, s);
        fit.postTranslate((w - b.getWidth() * s) / 2, (h - b.getHeight() * s) / 2);
        c.drawBitmap(b, fit, image);
        image.setAlpha(255);
    }

    private void picture(Canvas c, Bitmap b, float alpha, float round) {
        shader(b);
        image.setAlpha(Math.round(255 * alpha));
        c.drawRoundRect(frame, round, round, image);
        image.setAlpha(255);
    }

    /** Fills the frame with a picture, cropped to its shape. */
    private void shader(Bitmap b) {
        float s = Math.max(frame.width() / b.getWidth(), frame.height() / b.getHeight());
        fit.setScale(s, s);
        fit.postTranslate(frame.centerX() - b.getWidth() * s / 2, frame.centerY() - b.getHeight() * s / 2);
        BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(fit);
        image.setShader(sh);
    }

    // ---- a tap on the artwork

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean in = track != null && !playback.video() && box.contains(e.getX(), e.getY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = in;
                break;
            case MotionEvent.ACTION_UP:
                if (pressed && in) {
                    Pad.touched(null);
                    tap.run();
                }
                pressed = false;
                break;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                break;
            default:
                pressed &= in;
        }
        invalidate();
        return true;
    }
}
