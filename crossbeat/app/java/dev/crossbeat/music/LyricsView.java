package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.text.LineBreakConfig;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

import dev.crossbeat.core.LineExtra;

import java.util.List;
import java.util.Locale;

/**
 * A song's lines. The current one stands out and keeps its place while the others go by. Once the user looks around,
 * by hand or with the controller, it stays where they are, and goes back to following the song after a while.
 */
final class LyricsView extends ScrollView implements Nav.Item {
    /** What it leaves to the pane around it. */
    interface Owner {
        /** A line was chosen, with a tap or with A. */
        void chosen(Verses.Verse v);

        /** Y, or a long press. */
        void options();

        /** It follows the song again, or no longer. */
        void following(boolean on);
    }

    /** The texts of one row. */
    private static final class Block {
        /** The line, how it sounds, and what it means. Each can be missing. */
        StaticLayout line, sound, meaning;
        float top, height;
        /** It's written from right to left. */
        boolean right;
        /** 1 for the current one, 0 for the others, and in between while that changes. */
        float glow;
    }

    /** Room on both sides for the bar and the highlight, and around a row's texts. */
    private static final int SIDE = 42, ROOM = 15;
    private static final int BETWEEN = 38, TOP = 26, SOUND_GAP = 9, MEANING_GAP = 6;
    /** How much larger the current line is. It has that much space from the start, so it never wraps anew. */
    private static final float LARGER = 0.06f;
    /** Where its middle stays, from the top. */
    private static final float PLACE = 0.38f;
    private static final int PATIENCE = 6000, GLIDE = 420, GLOW = 240;
    /** Japanese wraps between its phrases and not in the middle of a word. */
    private static final LineBreakConfig PHRASES = new LineBreakConfig.Builder().setLineBreakWordStyle(LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE).build();

    private final Owner owner;
    private final App app = App.get;
    private final Songbook book = app.songbook;
    private final Lines lines;

    private Verses verses = Verses.NONE;
    private List<LineExtra> extras;
    private String language, target, source = "";

    private int height;
    private int current = -1;
    /** The highlighted line once the user moved it, or -1 while it's on the current one. */
    private int cursor = -1;
    private int pressed = -1;
    private boolean lit, following = true, touching, running;
    /** The view scrolls by itself, so it isn't the user. */
    private boolean own;
    private long scrolledAt;

    LyricsView(Context ctx, Owner owner) {
        super(ctx);
        this.owner = owner;
        setVerticalScrollBarEnabled(false);
        setFocusable(false);
        setContentDescription("Lyrics");
        lines = new Lines(ctx);
        addView(lines, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    // ---- what it shows

    /**
     * @param extras   one for each of the song's lines, or null
     * @param language of the lines, or null when the letters don't tell
     * @param target   the language of the translation
     * @param source   where they are from, for the end of the list
     */
    void show(Verses verses, List<LineExtra> extras, String language, String target, String source) {
        if (verses == this.verses && extras == this.extras && source.equals(this.source)) return;
        boolean other = verses != this.verses;
        // What is under the lines makes them longer. The one that the user looks at stays where it is.
        int anchor = other || following && current >= 0 ? -1 : rowAt(getScrollY() + height * PLACE);
        float offset = anchor < 0 ? 0 : lines.blocks[anchor].top - getScrollY();
        this.verses = verses;
        this.extras = extras;
        this.language = language;
        this.target = target;
        this.source = source;
        if (other) {
            cursor = -1;
            follows(true);
        }
        current = verses.at(book.position());
        lines.lay(lines.getWidth());
        lines.requestLayout();
        // Its new size only counts after the next layout.
        placed = anchor;
        placedAt = offset;
        place = true;
    }

    /** After the next layout this row, or the current one when it's -1, goes where it was, or where it belongs. */
    private boolean place;
    private int placed;
    private float placedAt;

    void start() {
        if (running) return;
        running = true;
        cursor = -1;
        follows(true);
        current = verses.at(book.position());
        for (int i = 0; i < lines.blocks.length; i++) lines.blocks[i].glow = lit(i) ? 1 : 0;
        move(rest());
        tick.run();
        lines.invalidate();
    }

    void stop() {
        running = false;
        touching = false;
        removeCallbacks(tick);
        removeCallbacks(back);
        removeCallbacks(glide);
    }

    /** The song went on, jumped, or stopped. */
    void playback() {
        if (running) tick.run();
    }

    private final Runnable tick = this::tick;

    private void tick() {
        removeCallbacks(tick);
        long ms = book.position();
        int now = verses.at(ms);
        if (now != current) {
            current = now;
            for (int i = 0; i < lines.blocks.length; i++) if (!inView(i)) lines.blocks[i].glow = lit(i) ? 1 : 0;
            setStateDescription(now < 0 ? null : verses.all.get(now).text);
            if (following) glide(rest());
            lines.invalidate();
        }
        if (!running || !verses.synced || !app.playback.playing()) return;
        boolean dots = now >= 0 && verses.all.get(now).kind == Verses.Kind.REST;
        if (dots) lines.invalidate();
        postDelayed(tick, Math.max(1, Math.min(verses.until(now) - ms, dots && Ui.moves() ? 40 : 250)));
    }

    /** For the dump: which line is the current one, and when that changes. */
    String where() {
        long ms = book.position();
        String at = current < 0 ? "no line yet" : verses.all.get(current).kind == Verses.Kind.REST ? "a break since " + verses.all.get(current).start + " ms"
                : "line " + (verses.all.get(current).line + 1) + " since " + verses.all.get(current).start + " ms";
        long until = verses.until(current);
        return (verses.synced ? "marks " + at + ", " + (until == Long.MAX_VALUE ? "until the end" : "until " + until + " ms") + ", at " + ms + " ms"
                : "shows plain lines") + (following ? "" : ", scrolled by the user");
    }

    private boolean lit(int i) {
        return current >= 0 && (i == current || verses.together(i, current));
    }

    private boolean inView(int i) {
        Block b = lines.blocks[i];
        return b.top + b.height > getScrollY() && b.top < getScrollY() + height;
    }

    // ---- where it is

    /** Where it scrolls to for the current line. A line that is taller than the view starts at the top. */
    private int rest() {
        return current < 0 ? 0 : rest(current, verses.last(current));
    }

    private int rest(int first, int last) {
        if (first >= lines.blocks.length) return 0;
        Block a = lines.blocks[first], b = lines.blocks[last];
        float tall = b.top + b.height - a.top, y = tall > height * 0.7f ? a.top - TOP : a.top + tall / 2 - height * PLACE;
        return Math.max(0, Math.min(Math.round(y), Math.max(0, lines.getHeight() - height)));
    }

    private void move(int y) {
        own = true;
        scrollTo(0, y);
        own = false;
    }

    private int glideFrom, glideTo;
    private long glideAt;

    private final Runnable glide = new Runnable() {
        @Override
        public void run() {
            float t = Math.min(1, (SystemClock.uptimeMillis() - glideAt) / (float) GLIDE);
            move(Math.round(glideFrom + (glideTo - glideFrom) * Ui.EASE.getInterpolation(t)));
            if (t < 1) postOnAnimation(this);
        }
    };

    private void glide(int to) {
        removeCallbacks(glide);
        if (touching) return;
        glideFrom = getScrollY();
        glideTo = to;
        if (!Ui.moves() || !isShown()) {
            move(to);
            return;
        }
        // From far away it only shows the last part of the way.
        if (Math.abs(to - glideFrom) > 2 * height) glideFrom = to > glideFrom ? to - height : to + height;
        glideAt = SystemClock.uptimeMillis();
        postOnAnimation(glide);
    }

    private void follows(boolean on) {
        removeCallbacks(back);
        if (following == on) return;
        following = on;
        owner.following(on);
    }

    boolean follows() {
        return following;
    }

    /** Back to the current line. */
    void follow() {
        cursor = -1;
        follows(true);
        glide(rest());
        lines.invalidate();
    }

    /** The user looks around in the lines. */
    private void look() {
        // Plain lines have nothing to follow.
        if (!verses.synced) return;
        follows(false);
        postDelayed(back, PATIENCE);
    }

    private final Runnable back = this::back;

    private void back() {
        // While the song rests there's nothing to follow, and the user may be reading.
        if (touching || !app.playback.playing()) postDelayed(back, PATIENCE);
        else follow();
    }

    /** B. False when it follows the song already. */
    boolean unwind() {
        if (following) return false;
        follow();
        return true;
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldL, int oldT) {
        super.onScrollChanged(l, t, oldL, oldT);
        lines.invalidate();
        if (own) return;
        scrolledAt = SystemClock.uptimeMillis();
        pressed = -1;
        look();
    }

    @Override
    protected void onMeasure(int w, int h) {
        height = MeasureSpec.getSize(h);
        super.onMeasure(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (following && verses.synced) {
            place = true;
            placed = -1;
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        own = true;
        super.onLayout(changed, l, t, r, b);
        own = false;
        if (!place) return;
        place = false;
        removeCallbacks(glide);
        move(placed < 0 || placed >= lines.blocks.length ? rest() : Math.round(lines.blocks[placed].top - placedAt));
    }

    /** Android's own scrolling to a focused child would fight with it. */
    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return 0;
    }

    // ---- touch

    private final GestureDetector taps = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
        private boolean stopped;

        @Override
        public boolean onDown(MotionEvent e) {
            // This touch only stops the list, which still ran from the last one.
            stopped = SystemClock.uptimeMillis() - scrolledAt < 60;
            return true;
        }

        @Override
        public void onShowPress(MotionEvent e) {
            press(rowAt(e.getY() + getScrollY()));
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            int i = rowAt(e.getY() + getScrollY());
            if (!stopped && i >= 0) choose(i);
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            press(-1);
            owner.options();
        }
    });

    private void press(int row) {
        pressed = verses.synced && row >= 0 && verses.all.get(row).kind == Verses.Kind.LINE ? row : -1;
        lines.invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                removeCallbacks(glide);
                Pad.touched(this);
                break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                touching = false;
                // On from where it stopped for the finger, unless that moved it.
                if (following && verses.synced) glide(rest());
                break;
            default:
        }
        taps.onTouchEvent(e);
        if (!touching) press(-1);
        return super.onTouchEvent(e);
    }

    /** The row at this height of the content, or the nearest one. -1 when there are none. */
    private int rowAt(float y) {
        int best = -1;
        float least = Float.MAX_VALUE;
        for (int i = 0; i < lines.blocks.length; i++) {
            Block b = lines.blocks[i];
            float d = Math.max(0, Math.max(b.top - y, y - b.top - b.height));
            if (d >= least) continue;
            least = d;
            best = i;
        }
        return best;
    }

    private void choose(int row) {
        Verses.Verse v = verses.all.get(row);
        if (!verses.synced || v.kind == Verses.Kind.GAP) return;
        owner.chosen(v);
        follow();
    }

    // ---- the controller

    /** The highlighted row, or -1 when there are none. */
    private int at() {
        return cursor >= 0 ? cursor : current >= 0 ? current : verses.beside(-1, true);
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        if (on && !following && cursor < 0) cursor = rowAt(getScrollY() + height * PLACE);
        // A finger that touches the lines hides the highlight, and is about to look around itself.
        if (!on && !following && !touching) follow();
        lines.invalidate();
    }

    @Override
    public void navClick() {
        if (at() >= 0) choose(at());
    }

    @Override
    public boolean navOptions() {
        owner.options();
        return true;
    }

    @Override
    public boolean navMove(int dir, int repeat) {
        if (dir == Nav.LEFT || dir == Nav.RIGHT) return false;
        boolean down = dir == Nav.DOWN;
        int at = at();
        if (at < 0 || !verses.synced || tall(at, down)) {
            if (!canScrollVertically(down ? 1 : -1)) return repeat > 0;
            look();
            glide(getScrollY() + (down ? height : -height) / 3);
            return true;
        }
        int next = verses.beside(at, down);
        // Held down, it stops at the end. The next press goes on to what is beside the lines.
        if (next < 0) return repeat > 0;
        cursor = next;
        look();
        glide(rest(next, next));
        lines.invalidate();
        return true;
    }

    /** There's more of this line to see on that side. */
    private boolean tall(int i, boolean down) {
        Block b = lines.blocks[i];
        if (b.height < height * 0.7f) return false;
        return down ? b.top + b.height > getScrollY() + height && b.top < getScrollY() + height : b.top < getScrollY() && b.top + b.height > getScrollY();
    }

    @Override
    public void navRect(Rect out) {
        int i = verses.synced ? at() : -1;
        if (i < 0 || i >= lines.blocks.length) {
            out.set(0, getScrollY(), getWidth(), getScrollY() + getHeight());
            return;
        }
        Block b = lines.blocks[i];
        out.set(0, (int) b.top - ROOM, getWidth(), (int) (b.top + b.height) + ROOM);
    }

    // ---- drawing

    /** All of the lines, as tall as they are. It draws only what is in view. */
    private final class Lines extends View {
        private Block[] blocks = {};
        private StaticLayout end;
        private float endTop;
        private int laid = -1;
        private long drawnAt;

        Lines(Context ctx) {
            super(ctx);
        }

        private void lay(int w) {
            laid = w;
            int n = w == 0 ? 0 : verses.all.size();
            blocks = new Block[n];
            end = null;
            // The current one can be larger without wrapping anew.
            int room = Math.max(100, (int) ((w - 2 * SIDE) / (1 + LARGER)));
            float size = Math.max(38, Math.min(52, w * 0.048f)), small = Math.max(27, size * 0.62f), y = TOP;
            TextPaint text = paint(Type.BOLD, size, language), sound = paint(Type.MEDIUM, small, "en"), meaning = paint(Type.MEDIUM, small, target);
            for (int i = 0; i < n; i++) {
                Verses.Verse v = verses.all.get(i);
                Block b = blocks[i] = new Block();
                b.top = y;
                b.glow = lit(i) ? 1 : 0;
                if (v.kind == Verses.Kind.LINE) {
                    b.right = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(v.text, 0, v.text.length());
                    LineExtra x = extras != null && v.line < extras.size() ? extras.get(v.line) : null;
                    b.line = lay(v.text, text, room, b.right);
                    b.height = b.line.getHeight();
                    if (x != null && x.romanization != null) {
                        b.sound = lay(x.romanization, sound, room, b.right);
                        b.height += SOUND_GAP + b.sound.getHeight();
                    }
                    if (x != null && x.translation != null) {
                        b.meaning = lay(x.translation, meaning, room, b.right);
                        b.height += MEANING_GAP + b.meaning.getHeight();
                    }
                } else {
                    b.height = v.kind == Verses.Kind.REST ? size * 0.8f : 1;
                }
                y += b.height + BETWEEN;
            }
            if (n > 0 && !source.isEmpty()) {
                endTop = y + 12;
                end = lay(source, paint(Type.MEDIUM, 27, "en"), room, false);
            }
        }

        private TextPaint paint(int weight, float size, String language) {
            TextPaint p = new TextPaint(Type.paint(weight, size, Tone.SOFT));
            p.setTextLocale(language == null ? Locale.getDefault() : Locale.forLanguageTag(language));
            return p;
        }

        /** Text in lines of about the same length. What belongs to a line from right to left stands on its side. */
        private StaticLayout lay(String s, TextPaint p, int room, boolean right) {
            boolean own = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(s, 0, s.length());
            return StaticLayout.Builder.obtain(s, 0, s.length(), p, room).setIncludePad(false).setLineSpacing(0, 1.1f)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).setUseLineSpacingFromFallbacks(true)
                    .setAlignment(own == right ? Layout.Alignment.ALIGN_NORMAL : Layout.Alignment.ALIGN_OPPOSITE)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).setLineBreakConfig(PHRASES).build();
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            if (w != laid) lay(w);
            float last = blocks.length == 0 ? 0 : blocks[blocks.length - 1].top + blocks[blocks.length - 1].height;
            if (end != null) last = endTop + end.getHeight();
            // The last line gets as far up as the others.
            int below = verses.synced ? Math.round(height * (1 - PLACE)) - (end == null ? 0 : end.getHeight() + 50) : 0;
            setMeasuredDimension(w, Math.round(last) + Math.max(40, below));
        }

        @Override
        protected void onDraw(Canvas c) {
            Tone t = Ui.tone();
            int w = getWidth(), top = getScroll(), bottom = top + height;
            long now = SystemClock.uptimeMillis();
            float step = Ui.moves() ? Math.min(32, now - drawnAt) / (float) GLOW : 1;
            drawnAt = now;
            boolean moving = false;
            int at = lit ? at() : -1;
            if (lit && !verses.synced) Ui.ring(c, 0, top, w, bottom, 26);
            for (int i = 0; i < blocks.length; i++) {
                Block b = blocks[i];
                if (b.top + b.height + ROOM < top) continue;
                if (b.top - ROOM > bottom) break;
                float to = lit(i) ? 1 : 0;
                if (b.glow != to) {
                    b.glow = to > b.glow ? Math.min(to, b.glow + step) : Math.max(to, b.glow - step);
                    moving |= b.glow != to;
                }
                boolean ring = i == at && verses.synced;
                if (ring || i == pressed) Ui.round(c, 0, b.top - ROOM, w, b.top + b.height + ROOM, 26, t.high);
                if (verses.all.get(i).kind == Verses.Kind.REST) dots(c, i, b, t);
                else if (b.line != null) line(c, b, w, t);
                if (ring) Ui.ring(c, 0, b.top - ROOM, w, b.top + b.height + ROOM, 26);
            }
            if (end != null && endTop < bottom) {
                c.save();
                c.translate(SIDE, endTop);
                end.draw(c);
                c.restore();
            }
            if (moving) postInvalidateOnAnimation();
        }

        private int getScroll() {
            return LyricsView.this.getScrollY();
        }

        private void line(Canvas c, Block b, int w, Tone t) {
            float glow = Ui.EASE.getInterpolation(b.glow), x = b.right ? w - SIDE - b.line.getWidth() : SIDE;
            if (glow > 0) {
                float edge = b.right ? w - 24 : 16;
                Ui.round(c, edge, b.top + 2, edge + 8, b.top + b.height - 2, 4, Contrast.alpha(t.accent, glow));
            }
            c.save();
            float scale = 1 + LARGER * glow;
            c.scale(scale, scale, b.right ? w - SIDE : SIDE, b.top + b.height / 2);
            c.translate(x, b.top);
            draw(c, b.line, Contrast.mix(Tone.SOFT, Tone.TEXT, glow));
            if (b.sound != null) {
                c.translate(0, b.line.getHeight() + SOUND_GAP);
                draw(c, b.sound, Tone.SOFT);
            }
            if (b.meaning != null) {
                c.translate(0, (b.sound == null ? b.line : b.sound).getHeight() + MEANING_GAP);
                draw(c, b.meaning, Contrast.mix(Tone.SOFT, Tone.TEXT, glow));
            }
            c.restore();
        }

        /** The paint is the same for all of them, so it gets its color right before. */
        private void draw(Canvas c, StaticLayout l, int color) {
            l.getPaint().setColor(color);
            l.draw(c);
        }

        /** Three dots that fill up until somebody sings again. */
        private void dots(Canvas c, int i, Block b, Tone t) {
            float y = b.top + b.height / 2, passed = i == current ? verses.passed(i, book.position()) * 3 : 0;
            for (int k = 0; k < 3; k++) {
                float x = SIDE + 12 + k * 42, full = Math.max(0, Math.min(1, passed - k));
                Ui.outline(c, x - 11, y - 11, x + 11, y + 11, 11, 3, t.outline);
                if (full > 0) Ui.circle(c, x, y, 11 * full, t.accent);
            }
        }
    }
}
