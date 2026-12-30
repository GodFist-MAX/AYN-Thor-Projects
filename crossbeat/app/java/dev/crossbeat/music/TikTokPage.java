package dev.crossbeat.music;

import android.graphics.Canvas;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.Category;
import dev.crossbeat.core.Extension;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.Radio;
import dev.crossbeat.core.TikTokImport;
import dev.crossbeat.core.TikTokItem;
import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The imported TikTok likes: the videos that wait for a title and artist, and the ones that have them. */
final class TikTokPage extends Tab implements Grid.Source {
    private static final int WAITING = 0, NAMED = 1, PAGE = 300;

    private final LinearLayout root;
    private final Chips chips;
    private final Btn ask;
    private final Grid grid;
    private final FrameLayout body;
    private final View intro;
    private final Working working;
    private Blank blank;
    private List<TikTokItem> items = Collections.emptyList();
    private int part = WAITING, wanted = PAGE;
    private boolean loading, stale;

    TikTokPage(Deck deck) {
        super(deck);
        root = Ui.column(getContext());
        LinearLayout bar = Ui.row(getContext());
        chips = new Chips(getContext(), p -> {
            part = p;
            wanted = PAGE;
            items = Collections.emptyList();
            refresh();
        }).add(0, "Waiting").add(0, "Named").choose(WAITING);
        bar.addView(chips, Ui.stretch(LayoutParams.WRAP_CONTENT));
        bar.addView(new Btn(getContext(), Btn.CARD, R.drawable.ic_import, "Import", () -> deck.screen().pickExport()).text(29),
                new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 72));
        root.addView(bar, Ui.line(LayoutParams.MATCH_PARENT, 72, 0, 0, 0, 16));
        ask = new Btn(getContext(), Btn.CARD, R.drawable.ic_extension, "", this::askExtension).text(29);
        root.addView(ask, Ui.line(LayoutParams.MATCH_PARENT, 72, 0, 0, 0, 16));
        body = new FrameLayout(getContext());
        root.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        body.addView(grid);
        intro = intro();
        working = new Working();
        root(root);
    }

    @Override
    Nav.Item first() {
        return chips.chip(chips.chosen());
    }

    /** What the import is and how to get the file. */
    private View intro() {
        LinearLayout l = Ui.column(getContext());
        l.addView(new Blank(getContext(), R.drawable.ic_heart, "Bring in your TikTok likes",
                "TikTok gives you a file with the videos you liked. CrossBeat keeps the likes and favorites from it on this device and leaves out everything else.")
                .button(Btn.FILLED, R.drawable.ic_import, "Choose the file", () -> deck.screen().pickExport()));
        String[] steps = {"In TikTok, open Settings and privacy, then Account, then Download your data.",
                "Pick JSON as the file format and request it. TikTok tells you when it's ready.",
                "Download it to this device and choose it here. The ZIP or the JSON file inside both work."};
        for (int i = 0; i < steps.length; i++) l.addView(new Step(getContext(), i + 1, steps[i]));
        TextView more = Ui.body(getContext(), "You can also share a single video from TikTok to CrossBeat.", 28, Tone.SOFT);
        l.addView(more, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 84, 14, 24, 24));
        return new Pane(getContext(), l);
    }

    @Override
    void refresh() {
        Importer in = app.importer;
        if (in.running() || app.identifier.running()) {
            show(working);
            working.update();
            return;
        }
        if (in.result() != null || in.error() != null) report();
        if (app.tiktokAll == 0) {
            show(intro);
            return;
        }
        show(root);
        chips.chip(WAITING).count(app.tiktokWaiting);
        chips.chip(NAMED).count(app.tiktokAll - app.tiktokWaiting);
        chips.choose(part);
        List<Extension> paired = app.paired();
        // A long name would push the rest of the sentence out of the button.
        boolean one = paired.size() == 1 && paired.get(0).label.length() <= 20;
        ask.set(R.drawable.ic_extension, "Let " + (one ? paired.get(0).label : "an extension") + " name their songs");
        Ui.show(ask, part == WAITING && app.tiktokWaiting > 0 && !paired.isEmpty());
        load();
    }

    private void show(View v) {
        if (root() != v) root(v);
    }

    private void load() {
        if (loading) {
            stale = true;
            return;
        }
        loading = true;
        stale = false;
        boolean named = part == NAMED;
        int max = wanted;
        app.load(() -> app.tiktok.items(i -> i.isIdentified() == named, 0, max), (l, e) -> {
            loading = false;
            if (stale) {
                load();
                return;
            }
            items = l != null ? l : new ArrayList<>();
            grid.refresh();
            blank = Blank.swap(body, blank, !items.isEmpty() ? null : e != null ? new Blank(getContext(), R.drawable.ic_warning, "That didn't work", e.getMessage())
                    : named ? new Blank(getContext(), R.drawable.ic_edit, "No songs named yet", "Give a video its title and artist, and it joins your radio.")
                    : new Blank(getContext(), R.drawable.ic_check, "Every video has its song", "They all play in your radio.")
                    .button(Btn.FILLED, R.drawable.ic_radio, "Open the radio", () -> deck.open(Deck.RADIO)));
            Ui.show(grid, blank == null);
        });
    }

    /** What the import that just ended brought. */
    private void report() {
        TikTokImport.Result r = app.importer.result();
        MusicException e = app.importer.error();
        app.importer.seen();
        if (e != null) {
            new Sheet(deck, "Nothing was imported", e.getMessage()).buttons("Close", "Choose another file", () -> {
                Sheet.back(deck);
                deck.screen().pickExport();
            }, false).open();
            return;
        }
        part = WAITING;
        wanted = PAGE;
        String in = Texts.list(r.liked > 0 ? Texts.count(r.liked, "liked video", "liked videos") : "", r.favorites > 0 ? Texts.count(r.favorites, "favorite", "favorites") : "",
                r.sounds > 0 ? Texts.count(r.sounds, "sound", "sounds") : "");
        String text = "The file has " + in + ".\n" + (r.added == 0 ? "Everything was here already." : r.known == 0 ? "All of them are new."
                : Texts.count(r.added, "is new, ", "are new, ") + Texts.count(r.known, "was here already.", "were here already."))
                + (r.skipped > 0 ? "\n" + Texts.count(r.skipped, "entry has", "entries have") + " no link that works, or you removed them before." : "");
        boolean some = r.added > 0 || app.tiktokWaiting > 0;
        new Sheet(deck, "Your likes are in", text).buttons(some ? "Later" : "Close", some ? "Name their songs" : "Open the radio", () -> {
            Sheet.back(deck);
            if (some) review(0);
            else deck.open(Deck.RADIO);
        }, false).open();
    }

    private void askExtension() {
        List<Extension> paired = app.paired();
        String gets = " gets the links of the videos that wait for a song, one by one.";
        if (paired.size() == 1) {
            Extension e = paired.get(0);
            new Sheet(deck, "Let " + e.label + " name the songs?", "The extension" + gets).buttons("Not now", "Go ahead", () -> {
                Sheet.back(deck);
                app.identifier.start(e);
            }, false).open();
            return;
        }
        Sheet s = new Sheet(deck, "Who should name the songs?", "The one you choose" + gets);
        for (Extension e : paired) s.choice(R.drawable.ic_extension, e.label, e.packageName, () -> app.identifier.start(e));
        s.open();
    }

    // ---- the list

    @Override
    public int count() {
        return items.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        TikTokItem i = items.get(position);
        Category c = i.category();
        r.text(Likes.title(i), Likes.sub(i), Likes.end(i)).art(null, Likes.icon(i)).tag(Likes.icon(c), Likes.name(c));
        r.use(new Row.Use() {
            @Override
            public void click() {
                TikTokPage.this.click(position);
            }

            @Override
            public Runnable more() {
                return () -> options(position);
            }
        });
        return r;
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        TikTokItem i = items.get(position);
        if (i.isIdentified()) open(new Review(this, i));
        else review(position);
    }

    /** Goes through the videos that wait for a song, beginning with this one. */
    private void review(int position) {
        open(new Review(this, position));
    }

    @Override
    public boolean options(int position) {
        TikTokItem i = items.get(position);
        Sheet s = new Sheet(deck, Likes.title(i), i.isIdentified() ? Texts.join(i.artist, Likes.when(i)) : Likes.sub(i));
        s.choice(R.drawable.ic_edit, i.isIdentified() ? "Correct its song" : "Name its song", null, () -> click(position));
        if (i.isIdentified()) {
            s.choice(R.drawable.ic_play, "Play it", null, () -> with(i, t -> app.playback.play(Collections.singletonList(t), 0, "TikTok likes")));
            s.choice(R.drawable.ic_queue, "Play next", null, () -> with(i, app.playback::playNext));
        }
        s.choice(R.drawable.ic_open, "Watch it in TikTok", null, () -> Links.open(deck.screen(), i.link.url()));
        s.choice(R.drawable.ic_trash, "Remove it", "A new import doesn't bring it back.", () -> remove(this, i));
        s.open();
        return true;
    }

    private interface Use {
        void track(Track t);
    }

    /** The song's file when the device has it, else the song to look up. */
    private void with(TikTokItem i, Use use) {
        List<Track> library = app.library.songs;
        app.load(() -> Radio.tracks(Radio.songs(Collections.singletonList(i), System.currentTimeMillis()), library), (l, e) -> {
            if (l != null && !l.isEmpty()) use.track(l.get(0));
        });
    }

    static void remove(Tab tab, TikTokItem i) {
        tab.app.load(() -> {
            tab.app.tiktok.remove(i.key);
            return true;
        }, (ok, e) -> {
            tab.app.notice(e != null ? e.getMessage() : "Removed");
            tab.app.tiktokChanged();
        });
    }

    @Override
    public void end() {
        if (items.size() < wanted) return;
        wanted += PAGE;
        load();
    }

    /** How far an import is, or an extension that names songs. */
    private final class Working extends LinearLayout {
        private final TextView head, text;
        private final View bar;

        Working() {
            super(TikTokPage.this.getContext());
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            head = Ui.text(getContext(), "", Type.BOLD, 40, Tone.TEXT);
            text = Ui.text(getContext(), "", Type.REGULAR, 30, Tone.SOFT);
            bar = new View(getContext()) {
                @Override
                protected void onDraw(Canvas c) {
                    Tone t = Ui.tone();
                    float w = getWidth(), h = getHeight();
                    Ui.round(c, 0, 0, w, h, h / 2, t.card);
                    Ui.outline(c, 0, 0, w, h, h / 2, 2, t.outline);
                    Identifier id = app.identifier;
                    if (id.running() && id.total() > 0) {
                        Ui.round(c, 4, 4, 4 + Math.max(h - 8, (w - 8) * id.asked() / id.total()), h - 4, h / 2, t.accent);
                    } else {
                        // How large the file is isn't known, so it only shows that something moves.
                        float at = (SystemClock.uptimeMillis() % 1600) / 1600f, part = w * 0.3f, x = (w + part) * at - part;
                        Ui.round(c, Math.max(4, x), 4, Math.max(8, Math.min(w - 4, x + part)), h - 4, h / 2, t.accent);
                    }
                    if (isShown() && Ui.moves()) postInvalidateOnAnimation();
                }
            };
            addView(head, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
            addView(text, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 34));
            addView(bar, new LayoutParams(480, 22));
            addView(new Btn(getContext(), Btn.CARD, 0, "Stop", () -> {
                app.importer.stop();
                app.identifier.stop();
            }).text(31), Ui.line(LayoutParams.WRAP_CONTENT, 84, 0, 40, 0, 0));
        }

        void update() {
            Importer in = app.importer;
            Identifier id = app.identifier;
            head.setText(in.running() ? "Reading your file" : "Asking " + id.label());
            bar.invalidate();
            text.setText(in.running() ? String.format("%s read, %,d videos and sounds found", Formatter.formatShortFileSize(getContext(), in.bytes()), in.found())
                    : String.format("%,d of %,d videos", id.asked(), id.total()));
            if (isShown()) postDelayed(this::again, 250);
        }

        private void again() {
            if (isShown() && (app.importer.running() || app.identifier.running())) update();
        }
    }
}
