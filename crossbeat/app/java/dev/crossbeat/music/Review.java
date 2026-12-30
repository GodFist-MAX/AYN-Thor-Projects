package dev.crossbeat.music;

import android.text.TextUtils;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.TikTokItem;
import dev.crossbeat.core.TikTokLink;

import java.util.List;

/** Gives a video its title and artist, or corrects them. It moves on to the next video that waits for a song. */
final class Review extends Level {
    private final SongForm form;
    private final TextView what, said;
    private final Btn save;
    /** The place in the waiting videos, or -1 to correct a single one. */
    private int place;
    private TikTokItem item;
    private boolean busy;

    Review(Tab tab, int place) {
        this(tab, null, place);
        load();
    }

    Review(Tab tab, TikTokItem item) {
        this(tab, item, -1);
        show(item);
    }

    private Review(Tab tab, TikTokItem item, int place) {
        super(tab, place < 0 ? "Correct the song" : "Which song is it?", null);
        this.place = place;
        icon(Btn.CARD, R.drawable.ic_trash, "Remove this video", this::remove);
        LinearLayout all = Ui.column(getContext());

        LinearLayout about = Ui.row(getContext()), names = Ui.column(getContext());
        what = Ui.text(getContext(), "", Type.MEDIUM, 31, Tone.TEXT);
        said = Ui.body(getContext(), "", 27, Tone.SOFT);
        said.setMaxLines(2);
        said.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(what);
        names.addView(said, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 6, 0, 0));
        about.addView(names, Ui.stretch(LayoutParams.WRAP_CONTENT));
        about.addView(new Btn(getContext(), Btn.CARD, R.drawable.ic_open, "Watch it", () -> {
            if (this.item != null) Links.open(tab.deck.screen(), this.item.link.url());
        }).text(29), Ui.line(LayoutParams.WRAP_CONTENT, 76, 18, 0, 0, 0));
        all.addView(about, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 6, 0, 0, 20));

        form = new SongForm(getContext(), tab.deck.nav());
        all.addView(form, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout row = Ui.row(getContext());
        save = new Btn(getContext(), Btn.FILLED, R.drawable.ic_check, "Save", this::save).text(31);
        if (place >= 0) row.addView(new Btn(getContext(), Btn.CARD, R.drawable.ic_skip, "Skip", this::skip).text(31), Ui.stretch(84));
        LayoutParams p = Ui.stretch(84);
        p.weight = 2;
        p.leftMargin = place >= 0 ? 16 : 0;
        row.addView(save, p);
        all.addView(row, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 24, 0, 30));
        form.last(EditorInfo.IME_ACTION_DONE, () -> tab.deck.nav().focus(save));
        content(new Pane(getContext(), all));
    }

    @Override
    Nav.Item first() {
        return form.first();
    }

    private void load() {
        busy = true;
        int at = place;
        app.load(() -> {
            List<TikTokItem> l = app.tiktok.items(i -> !i.isIdentified(), at, 1);
            // Past the last one: begin again with those that were skipped.
            if (l.isEmpty() && at > 0) l = app.tiktok.items(i -> !i.isIdentified(), 0, 1);
            return l.isEmpty() ? null : l.get(0);
        }, (i, e) -> {
            busy = false;
            if (e != null) app.notice(e.getMessage());
            if (!isAttachedToWindow()) return;
            if (i == null) tab.back();
            else show(i);
        });
    }

    private void show(TikTokItem i) {
        item = i;
        what.setText(i.isIdentified() ? nameOf(i) : Likes.title(i));
        String text = i.caption.isEmpty() ? Likes.hashtags(i) : i.caption;
        said.setText(!text.isEmpty() ? text : i.link.kind == TikTokLink.Kind.SOUND ? "Open the sound to see its name."
                : "Only its link is known.");
        form.fill(i.title, i.artist, i.category());
        refresh();
        if (isAttachedToWindow() && tab.visible() && !tab.deck.nav().modal()) tab.deck.nav().focus(form.first());
    }

    private static String nameOf(TikTokItem i) {
        return Texts.join(i.link.author != null ? "Video by @" + i.link.author : i.link.kind == TikTokLink.Kind.SOUND ? "Sound" : "Video", Likes.when(i));
    }

    private void skip() {
        if (busy) return;
        place++;
        if (place >= app.tiktokWaiting) place = 0;
        load();
    }

    private void save() {
        if (busy || item == null || !form.ready()) return;
        busy = true;
        TikTokItem i = item;
        String title = form.title(), artist = form.artist();
        app.load(() -> {
            app.tiktok.setSong(i.key, title, artist);
            if (form.category() != i.category()) app.tiktok.setCategory(i.key, form.category());
            return true;
        }, (ok, e) -> {
            busy = false;
            if (e != null) {
                app.notice(e.getMessage());
                return;
            }
            app.notice("Saved");
            app.tiktokChanged();
            if (!isAttachedToWindow()) return;
            if (place < 0) tab.back();
            else load();
        });
    }

    private void remove() {
        TikTokItem i = item;
        if (busy || i == null) return;
        new Sheet(tab.deck, "Remove this video?", "It goes away from CrossBeat, not from TikTok. A new import doesn't bring it back.")
                .question("Keep it", "Remove", () -> {
                    busy = true;
                    app.load(() -> {
                        app.tiktok.remove(i.key);
                        return true;
                    }, (ok, e) -> {
                        busy = false;
                        app.notice(e != null ? e.getMessage() : "Removed");
                        app.tiktokChanged();
                        if (!isAttachedToWindow()) return;
                        if (place < 0) tab.back();
                        else load();
                    });
                }).open();
    }

    /** Only the count: the form keeps what the user typed. */
    @Override
    void refresh() {
        int waiting = app.tiktokWaiting;
        sub(place < 0 ? "" : waiting > 1 ? String.format("%,d videos wait for a title and artist", waiting) : "The last one");
    }
}
