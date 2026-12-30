package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.LanguageModel;
import dev.crossbeat.core.LyricsMatch;
import dev.crossbeat.core.LyricsTranslator;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.SongLyrics;
import dev.crossbeat.core.Track;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The lyrics with what belongs to them: the switch for the translation, the options, and what to do when there are
 * none. It stands beside the song on Now Playing, and on a page of its own on the deck. What it asks shows inside it,
 * so it never covers a video next to it.
 */
final class LyricsPane extends LinearLayout implements Songbook.Reader, Playback.Listener, LyricsView.Owner, Nav.Zone {
    private static final int BAR = 76, GAP = 14, SIDE = 42, BELOW = 20;
    /** A search that is quicker than this doesn't get to say that it's looking. */
    private static final int MOMENT = 400;

    private final App app = App.get;
    private final Songbook book = app.songbook;
    private final String place;
    private final Supplier<Nav.Item> left;

    private final Header header;
    private final TextView name, note;
    private final Btn translate, options, done, act;
    private final Nudge nudge;
    private final FrameLayout body;
    private final LyricsView view;
    private final Pill pill;
    private final LinearLayout footer;
    private final Badge badge;
    private Blank blank;
    /** The options or a question in place of the lines, and what had the highlight before that. */
    private View card;
    private Nav.Item before;
    private boolean reading, timing;
    /** The user just switched the translation on, so it may ask for the language that it needs. */
    private boolean asks;
    private long lookingSince;
    private Track song;
    private Runnable action;

    /**
     * @param place where it is, for the dump
     * @param left  what a move to the left from the lines lands on, or null for the first button above them
     */
    LyricsPane(Context ctx, String place, Supplier<Nav.Item> left) {
        super(ctx);
        this.place = place;
        this.left = left;
        setOrientation(VERTICAL);
        header = new Header(ctx);
        name = Ui.text(ctx, "", Type.MEDIUM, 28, Tone.SOFT);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER_VERTICAL);
        translate = new Btn(ctx, Btn.CARD, R.drawable.ic_translate, "Translate with Google", this::translate).text(29).edge();
        options = Btn.icon(ctx, Btn.CARD, R.drawable.ic_more, "Lyrics options", 40, this::options).edge();
        nudge = new Nudge(ctx, this::timed);
        done = new Btn(ctx, Btn.FILLED, R.drawable.ic_check, "Done", this::timed).text(29);
        for (View v : new View[]{name, translate, nudge, done, options}) header.addView(v);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        body = new FrameLayout(ctx);
        view = new LyricsView(ctx, this);
        body.addView(view, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        pill = new Pill(ctx);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = 16;
        body.addView(pill, p);
        LayoutParams b = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1);
        b.topMargin = BELOW;
        addView(body, b);

        footer = Ui.row(ctx);
        // The same with the badge, a note, or a button, so the lines above don't jump.
        footer.setMinimumHeight(72);
        badge = new Badge(ctx, book.credit());
        footer.addView(badge, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, SIDE, 0, 0, 0));
        note = Ui.text(ctx, "", Type.MEDIUM, 28, Tone.TEXT);
        note.setMaxLines(2);
        note.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams n = Ui.stretch(LayoutParams.WRAP_CONTENT);
        n.setMargins(SIDE, 0, 20, 0);
        footer.addView(note, n);
        act = new Btn(ctx, Btn.CARD, 0, "", () -> {
            if (action != null) action.run();
        }).text(28).edge();
        footer.addView(act, new LayoutParams(LayoutParams.WRAP_CONTENT, 72));
        addView(footer, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, BELOW, 0, 0));
        refresh();
    }

    /** Leaves room at the right of its first line for the buttons in the corner of Now Playing. */
    void corner(int px) {
        if (header.corner == px) return;
        header.corner = px;
        header.requestLayout();
    }

    // ---- while it's on the screen

    @Override
    public void onVisibilityAggregated(boolean on) {
        super.onVisibilityAggregated(on);
        // Not right here: it also changes which of its own views are visible.
        app.main.post(this::look);
    }

    private void look() {
        boolean on = isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
        if (on == reading) return;
        reading = on;
        if (on) {
            app.playback.add(this);
            book.reading(this, true);
            refresh();
            view.start();
        } else {
            view.stop();
            book.reading(this, false);
            app.playback.remove(this);
            close();
        }
    }

    @Override
    public void onLyrics() {
        refresh();
        view.playback();
    }

    @Override
    public void onPlayback() {
        view.playback();
    }

    @Override
    public String where() {
        return place + ": " + (view.getVisibility() == VISIBLE ? view.where() : "no lines");
    }

    // ---- what it shows

    private final Runnable refresh = this::refresh;

    private void refresh() {
        removeCallbacks(refresh);
        Nav nav = Pad.nav(this);
        boolean mine = mine(nav);
        Track now = book.track();
        if (song == null || now == null || !song.key().equals(now.key())) {
            close();
            timing = asks = false;
            lookingSince = 0;
        }
        song = now;
        SongLyrics l = book.lyrics();
        boolean lines = !book.verses().all.isEmpty();
        timing &= lines && book.verses().synced;

        // The end of the list only repeats what the first line above it can't say.
        view.show(book.verses(), book.extras(), l == null ? null : l.language, book.target(), lines && (book.useful() || l.match != null) ? source(l) : "");
        if (!lines) blank = Blank.swap(body, blank, nothing(l));
        Ui.show(view, lines && card == null);
        if (blank != null) Ui.show(blank, !lines && card == null);
        Ui.show(pill, view.getVisibility() == VISIBLE && !view.follows());

        Ui.show(nudge, timing);
        Ui.show(done, timing);
        nudge.refresh();
        translate.on(book.translates());
        translate.setStateDescription(book.translates() ? "On" : "Off");
        Ui.show(translate, !timing && book.useful());
        name.setText(lines ? from(l) : "");
        Ui.show(name, !timing && !book.useful());
        options.icon(card != null ? R.drawable.ic_close : R.drawable.ic_more, card != null ? "Close" : "Lyrics options");
        Ui.show(options, !timing && now != null);
        Ui.show(header, now != null);
        footer(l);
        if (asks && !book.missing().isEmpty()) {
            asks = false;
            if (!downloading(book.missing())) ask();
        } else if (!book.translating()) {
            asks = false;
        }

        // What had the highlight may be gone now, and what comes next may only be there after the search.
        if (mine) post(() -> {
            if (!isAttachedToWindow() || first() == null) return;
            if (!book.searching()) nav.offer(first());
            else if (nav.current() == null) nav.lend(first());
        });
    }

    private static String from(SongLyrics l) {
        return l.sourceName == null ? "" : "Lyrics from " + (l.source == SongLyrics.Source.TAGS ? "the song's file" : l.sourceName);
    }

    /** Where the lines are from, and what that calls the song: so the user can tell a wrong match. */
    private static String source(SongLyrics l) {
        LyricsMatch m = l.match;
        return Texts.join(from(l), m == null ? "" : m.title, m == null ? "" : m.artist);
    }

    /** What stands in the lines' place, or null for a moment while that's not clear yet. */
    private Blank nothing(SongLyrics l) {
        Context ctx = getContext();
        if (book.track() == null) return new Blank(ctx, R.drawable.ic_lyrics, "Nothing playing", "Start a song, and its lyrics show up here.");
        MusicException problem = book.failed() != null ? book.failed() : l == null ? null : l.problem;
        if (book.searching() || l == null && problem == null) {
            long at = SystemClock.uptimeMillis();
            if (lookingSince == 0) lookingSince = at;
            if (at - lookingSince >= MOMENT) return new Blank(ctx, R.drawable.ic_lyrics, "Looking for lyrics", null);
            postDelayed(refresh, MOMENT - (at - lookingSince));
            return null;
        }
        lookingSince = 0;
        if (l != null && l.state == SongLyrics.State.INSTRUMENTAL) {
            return new Blank(ctx, R.drawable.ic_song, "Instrumental", "Nobody sings in this one.").button(Btn.CARD, R.drawable.ic_search, "Find lyrics anyway", this::find);
        }
        if (l != null && l.chosen) {
            return new Blank(ctx, R.drawable.ic_lyrics, "No lyrics", "You said that this song has none.").button(Btn.CARD, R.drawable.ic_undo, "Look for them after all", book::undo);
        }
        if (problem != null) {
            return new Blank(ctx, R.drawable.ic_warning, "Couldn't find out", problem.getMessage()).button(Btn.FILLED, R.drawable.ic_refresh, "Try again", book::again)
                    .button(Btn.CARD, R.drawable.ic_search, "Search by hand", this::find);
        }
        if (!book.online()) {
            return new Blank(ctx, R.drawable.ic_lyrics, "No lyrics on this device", "Looking online is switched off. When it's on, LRCLIB learns which song it is.")
                    .button(Btn.FILLED, R.drawable.ic_search, "Look online", () -> book.online(true));
        }
        return new Blank(ctx, R.drawable.ic_lyrics, "No lyrics found", "They may be there under another name.").button(Btn.FILLED, R.drawable.ic_search, "Search by hand", this::find)
                .button(Btn.CARD, R.drawable.ic_refresh, "Look again", book::again);
    }

    /** One line about what's going on with what to do about it, and Google's badge under translated lines. */
    private void footer(SongLyrics l) {
        String text = "", label = null;
        action = null;
        List<LanguageModel> missing = book.missing();
        MusicException problem = null;
        for (LanguageModel m : missing) if (m.problem != null) problem = m.problem;
        if (timing) {
            text = "Or choose the line that is sung right now";
        } else if (book.translates() && downloading(missing)) {
            // Without a connection it only waits.
            text = problem != null ? problem.getMessage() : progress(missing);
            label = "Stop";
            action = () -> missing.forEach(book::cancel);
        } else if (book.translates() && (problem != null || book.untranslated() != null)) {
            text = (problem != null ? problem : book.untranslated()).getMessage();
            label = "Try again";
            action = missing.isEmpty() ? () -> book.translates(true) : () -> missing.forEach(book::download);
        } else if (book.translates() && !missing.isEmpty()) {
            text = names(missing) + (missing.size() == 1 ? " isn't" : " aren't") + " on this device yet";
            label = "Download";
            action = this::ask;
        } else if (book.translating()) {
            text = "Translating";
        } else if (l != null && l.state == SongLyrics.State.PLAIN) {
            if (book.searching()) {
                text = "Looking for synced lyrics";
            } else if (l.problem != null) {
                text = l.problem.getMessage();
                label = "Try again";
                action = book::again;
            }
        }
        boolean translated = card == null && book.translated();
        if (card != null) text = "";
        note.setText(text);
        if (label != null) act.set(0, label);
        Ui.show(note, !text.isEmpty());
        Ui.show(act, !text.isEmpty() && label != null);
        Ui.show(badge, translated);
        Ui.show(footer, translated || !text.isEmpty());
    }

    private static boolean downloading(List<LanguageModel> models) {
        for (LanguageModel m : models) if (m.state == LanguageModel.State.DOWNLOADING) return true;
        return false;
    }

    private static String names(List<LanguageModel> models) {
        return Texts.list(models.stream().map(m -> m.name).toArray(String[]::new));
    }

    static String progress(List<LanguageModel> models) {
        long done = 0, all = 0;
        for (LanguageModel m : models) {
            all += m.sizeBytes;
            if (m.state == LanguageModel.State.READY) done += m.sizeBytes;
            else if (m.doneBytes > 0) done += m.doneBytes;
        }
        return "Downloading " + names(models) + (done == 0 ? ", " + Texts.size(all) : ", " + Math.round(done / 1e6) + " of " + Texts.size(all));
    }

    // ---- what the user does

    @Override
    public void chosen(Verses.Verse v) {
        if (timing) book.now(v);
        else book.jump(v);
    }

    @Override
    public void following(boolean on) {
        Ui.show(pill, !on && view.getVisibility() == VISIBLE);
    }

    private void translate() {
        boolean on = !book.translates();
        asks = on;
        close();
        book.translates(on);
    }

    /** Y, the button, or a long press on the lines. */
    @Override
    public void options() {
        if (card != null) {
            close();
            refresh();
            return;
        }
        if (timing || song == null) return;
        SongLyrics l = book.lyrics();
        boolean lines = !book.verses().all.isEmpty();
        LinearLayout list = Ui.column(getContext());
        line(list, R.drawable.ic_search, lines ? "Find other lyrics" : "Search by hand", lines ? "When these belong to another song" : null, this::find);
        if (book.verses().synced) line(list, R.drawable.ic_clock, "Timing", Texts.moved(book.shift()), () -> {
            timing = true;
            close();
            refresh();
            focus(nudge);
        });
        if (!book.languages().isEmpty()) line(list, R.drawable.ic_translate, "Translate to", book.targetName(), () -> onDeck(LyricsPage::language));
        // What the user picked stays, whatever else there is.
        if (l != null && !l.chosen && (l.state != SongLyrics.State.SYNCED || l.problem != null)) line(list, R.drawable.ic_refresh, "Look again", lines ? "For synced lyrics" : null, () -> {
            close();
            book.again();
        });
        if (lines) line(list, R.drawable.ic_close, "This song has no lyrics", "Hides these until you undo it", () -> {
            Track t = song;
            close();
            book.none(t);
        });
        if (l != null && (l.chosen || book.shift() != 0)) line(list, R.drawable.ic_undo, "Undo your changes", "Goes back to what it finds by itself", () -> {
            close();
            book.undo();
        });
        open(list, (Line) list.getChildAt(0));
    }

    private void line(LinearLayout list, int icon, String title, String sub, Runnable r) {
        list.addView(new Line(getContext(), Line.PLAIN, icon, title, sub, r), new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    /** Before anything is downloaded, the user sees what it is, how large it is, and what Google learns. */
    private void ask() {
        List<LanguageModel> missing = book.missing();
        if (missing.isEmpty()) return;
        Context ctx = getContext();
        long size = 0;
        for (LanguageModel m : missing) size += m.sizeBytes;
        LinearLayout all = Ui.column(ctx), row = Ui.row(ctx);
        all.setGravity(Gravity.CENTER_VERTICAL);
        all.setPadding(SIDE, 10, SIDE, 20);
        all.addView(Ui.text(ctx, "Download " + names(missing) + "?", Type.BOLD, 38, Tone.TEXT));
        all.addView(Ui.body(ctx, cost(size), 29, Tone.SOFT), Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 12, 0, 24));
        Btn no = new Btn(ctx, Btn.CARD, 0, "Not now", () -> {
            close();
            refresh();
        }).text(30).edge();
        Btn yes = new Btn(ctx, Btn.FILLED, 0, "Download", () -> {
            missing.forEach(book::download);
            close();
            refresh();
        }).text(30);
        row.addView(no, Ui.stretch(84));
        LayoutParams p = Ui.stretch(84);
        p.leftMargin = 18;
        row.addView(yes, p);
        all.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        open(all, no);
    }

    /** What the user should know before a download for the translation. */
    static String cost(long size) {
        return "It's " + Texts.size(size) + ". Then Google's library translates on this device, also without a connection. The lyrics never leave it, "
                + "but from then on the library reports to Google how it's used. The settings say what that is.";
    }

    private void open(View content, Nav.Item first) {
        close();
        Nav nav = Pad.nav(this);
        before = nav == null ? null : nav.current();
        card = new Pane(getContext(), content);
        body.addView(card, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        refresh();
        focus(first);
    }

    /** Takes the options or the question away. */
    private void close() {
        if (card == null) return;
        Nav nav = Pad.nav(this);
        boolean mine = mine(nav);
        body.removeView(card);
        card = null;
        if (mine) focus(before != null && Nav.within((View) before, this) ? before : options);
        before = null;
    }

    private void timed() {
        timing = false;
        refresh();
        focus(view);
    }

    /** Gives it the highlight when the pane has that, also once it has its size. */
    private void focus(Nav.Item item) {
        Nav nav = Pad.nav(this);
        if (nav == null) return;
        post(() -> {
            if (((View) item).isShown() && (nav.current() == null || mine(nav))) nav.focus(item);
        });
    }

    /** Whether the highlight is somewhere in here. */
    private boolean mine(Nav nav) {
        return nav != null && nav.current() != null && Nav.within((View) nav.current(), this);
    }

    private void find() {
        onDeck(LyricsPage::match);
    }

    /** What needs a page of its own opens on the deck. */
    private void onDeck(Consumer<LyricsPage> page) {
        close();
        refresh();
        app.deck(d -> {
            page.accept(d.lyrics());
            Pad.below();
        });
    }

    /** B. False when there was nothing to close, and the lines follow the song. */
    boolean unwind() {
        if (card != null) {
            close();
            refresh();
            return true;
        }
        if (timing) {
            timed();
            return true;
        }
        return view.getVisibility() == VISIBLE && view.unwind();
    }

    /** What a move into it lands on, or null when there's nothing. */
    Nav.Item first() {
        if (card == null && timing) return nudge;
        if (view.getVisibility() == VISIBLE) return view;
        if (card == null && blank != null && blank.first() != null) return blank.first();
        return options.getVisibility() == VISIBLE && header.getVisibility() == VISIBLE ? options : null;
    }

    /** From below or from the side, the lines come before what is above them. */
    @Override
    public Nav.Item navIn(Nav.Item nearest, int dir) {
        return dir == Nav.DOWN || card != null ? null : first();
    }

    /** From the lines to the side: up and down go through them, so this is the way to what is around them. */
    @Override
    public Nav.Item navOut(Nav.Item from, int dir) {
        if (card != null) return null;
        if (from == act) return dir == Nav.UP ? options : null;
        if (from == view && dir == Nav.LEFT) {
            Nav.Item out = left == null ? null : left.get();
            return out != null ? out : timing ? nudge : translate.getVisibility() == VISIBLE ? translate : options;
        }
        if (from == view && dir == Nav.RIGHT) return timing ? done : act.isShown() ? act : options;
        // The buttons that stand in the lines' place have the options above them.
        if (blank == null || !Nav.within((View) from, blank) || dir != Nav.UP && dir != Nav.RIGHT) return null;
        Nav nav = Pad.nav(this);
        return nav == null || nav.nearest(from, dir, blank) != null ? null : options;
    }

    // ---- its parts

    /** The switch or the source on the left, and the options on the right. Where they don't fit, the switch gets a line of its own. */
    private final class Header extends ViewGroup {
        private int corner;

        Header(Context ctx) {
            super(ctx);
        }

        private boolean on(View v) {
            return v.getVisibility() != GONE;
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec), room = w - corner, side = on(options) ? BAR + GAP : 0;
            boolean two = on(translate) && SIDE + translate.natural(BAR) + side > room;
            size(options, BAR);
            size(translate, Math.min(w - SIDE, translate.natural(BAR)));
            size(done, done.natural(BAR));
            size(nudge, Math.min(460, room - SIDE - done.natural(BAR) - GAP));
            size(name, room - side - SIDE);
            setMeasuredDimension(w, two ? 2 * BAR + GAP : BAR);
        }

        private void size(View v, int w) {
            v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(BAR, MeasureSpec.EXACTLY));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            put(options, w - corner - BAR, 0);
            put(translate, SIDE, b - t - BAR);
            put(name, SIDE, 0);
            put(nudge, SIDE, 0);
            put(done, SIDE + nudge.getMeasuredWidth() + GAP, 0);
        }

        private void put(View v, int x, int y) {
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
        }
    }

    /** Leads back to the current line. The controller has B and A for that. */
    private final class Pill extends TextView {
        Pill(Context ctx) {
            super(ctx);
            Type.set(this, Type.MEDIUM, 28, Tone.TEXT);
            setText("Follow the song");
            setPadding(34, 18, 34, 18);
            setOnClickListener(v -> {
                Pad.touched(null);
                view.follow();
            });
        }

        @Override
        protected void onDraw(Canvas c) {
            Tone t = Ui.tone();
            Ui.round(c, 0, 0, getWidth(), getHeight(), getHeight() / 2f, t.high);
            Ui.outline(c, 0, 0, getWidth(), getHeight(), getHeight() / 2f, 3, t.outline);
            super.onDraw(c);
        }
    }

    /**
     * Google's badge for translated text. Its terms ask for it as it is, right at the text: so it has its own size and
     * color, and a dark plate that keeps it readable over any artwork.
     */
    private static final class Badge extends View {
        private static final Paint PAINT = new Paint(Paint.FILTER_BITMAP_FLAG);
        private static Bitmap image;
        private final RectF at = new RectF();

        Badge(Context ctx, String says) {
            super(ctx);
            setContentDescription(says);
            if (image != null) return;
            try (InputStream in = ctx.getAssets().open(LyricsTranslator.CREDIT_IMAGE)) {
                image = BitmapFactory.decodeStream(in);
            } catch (IOException e) {
                Log.w(App.TAG, "no badge for the translation");
            }
        }

        @Override
        protected void onMeasure(int w, int h) {
            float high = Ui.dp(this, 16), room = high / 2, wide = image == null ? 0 : high * image.getWidth() / image.getHeight();
            at.set(room, room, room + wide, room + high);
            setMeasuredDimension(Math.round(wide + 2 * room), Math.round(high + 2 * room));
        }

        @Override
        protected void onDraw(Canvas c) {
            if (image == null) return;
            Ui.round(c, 0, 0, getWidth(), getHeight(), getHeight() * 0.3f, Tone.INK);
            c.drawBitmap(image, null, at, PAINT);
        }
    }
}
