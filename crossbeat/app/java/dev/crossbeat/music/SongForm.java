package dev.crossbeat.music;

import android.content.Context;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import dev.crossbeat.core.Category;
import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.List;

/** The fields for a video's song and what it shows, with songs from the device that fit what's typed so far. */
final class SongForm extends LinearLayout {
    private static final Category[] KINDS = {Category.SONG, Category.DANCE, Category.AI_DANCE, Category.OTHER};

    private final Nav nav;
    private final Field title, artist;
    private final Chips kinds;
    private final LinearLayout fits;
    private Category category = Category.UNKNOWN;
    private boolean filling;

    SongForm(Context ctx, Nav nav) {
        super(ctx);
        this.nav = nav;
        setOrientation(VERTICAL);
        title = new Field(ctx, "Title", "").action(EditorInfo.IME_ACTION_NEXT);
        artist = new Field(ctx, "Artist", "");
        // The artist and the songs that fit stay in view above the keyboard.
        title.changed(this::fit).next(artist).below(280);
        artist.changed(this::fit).below(166);
        addView(title, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
        addView(artist, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 0));
        fits = Ui.column(ctx);
        addView(fits, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 0));
        addView(Ui.text(ctx, "The video shows", Type.MEDIUM, 25, Tone.SOFT), Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 20, 0, 10));
        kinds = new Chips(ctx, 29, i -> {
            // A second tap takes the choice back.
            category = category == KINDS[i] ? Category.UNKNOWN : KINDS[i];
            kinds();
        });
        for (Category c : KINDS) kinds.add(0, Likes.name(c));
        addView(kinds);
    }

    /** What the keyboard's key on the last field does. */
    void last(int action, Runnable r) {
        artist.action(action).done(r);
    }

    Nav.Item first() {
        return title;
    }

    void fill(String t, String a, Category c) {
        filling = true;
        title.text(t);
        artist.text(a);
        filling = false;
        category = c;
        kinds();
        fits.removeAllViews();
    }

    private void kinds() {
        int at = -1;
        for (int i = 0; i < KINDS.length; i++) if (KINDS[i] == category) at = i;
        kinds.choose(at);
    }

    String title() {
        return title.text();
    }

    String artist() {
        return artist.text();
    }

    Category category() {
        return category;
    }

    /** Without a title there is no song to save. Says so, and goes there. */
    boolean ready() {
        if (!title().isEmpty()) return true;
        App.get.notice("Type the song's title first");
        nav.focus(title);
        return false;
    }

    /** Up to two songs on the device that begin like the typed words: picking one fills in both fields. */
    private void fit() {
        if (filling) return;
        String t = Texts.plain(title()), a = Texts.plain(artist()), typed = (t + " " + a).trim();
        List<Track> hits = new ArrayList<>();
        if (typed.length() > 1) {
            for (Track s : App.get.library.songs) {
                if (!Texts.words(Texts.plain(s.title), t) || !Texts.words(Texts.plain(s.artist), a)) continue;
                if (s.title.equals(title()) && s.artist.equals(artist())) {
                    hits.clear();
                    break;
                }
                hits.add(s);
                if (hits.size() == 2) break;
            }
        }
        fits.removeAllViews();
        for (Track s : hits) {
            Btn b = new Btn(getContext(), Btn.CARD, R.drawable.ic_song, s.title + " by " + s.artist, () -> {
                fill(s.title, s.artist, category);
                Field typing = Field.typing();
                if (typing != null) typing.stop();
                nav.focus(kinds.chip(0));
            }).text(27);
            fits.addView(b, Ui.line(LayoutParams.WRAP_CONTENT, 66, 0, 12, 0, 0));
        }
    }
}
