package dev.crossbeat.music;

import android.text.TextUtils;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.Category;
import dev.crossbeat.core.Radio;
import dev.crossbeat.core.Song;
import dev.crossbeat.core.TikTokItem;
import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A queue made from the songs in the user's TikTok likes. */
final class RadioPage extends Tab {
    private static final int LENGTH = 50;

    /** One draw: the songs in their order, and what plays for each. */
    static final class Mix {
        final List<Song> songs;
        final List<Track> tracks;
        final int known, here;

        Mix(List<Song> songs, List<Track> tracks, int known) {
            this.songs = songs;
            this.tracks = tracks;
            this.known = known;
            int n = 0;
            for (Track t : tracks) if (t.playableUri() != null) n++;
            here = n;
        }
    }

    private final Songs list;
    private final TextView text;
    private final LinearLayout head;
    private final Btn start;
    private final FrameLayout body;
    private Blank blank;
    private Mix mix;
    private boolean mixing;
    /** What the mix was made from, to notice when that changes. */
    private int madeFrom = -1;
    private List<Track> madeWith;

    RadioPage(Deck deck) {
        super(deck);
        LinearLayout root = Ui.column(getContext());
        head = Ui.row(getContext());
        LinearLayout names = Ui.column(getContext());
        names.addView(Ui.text(getContext(), "Your radio", Type.BOLD, 40, Tone.TEXT));
        text = Ui.text(getContext(), "", Type.REGULAR, 27, Tone.SOFT);
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(text, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 5, 0, 0));
        head.addView(names, Ui.stretch(LayoutParams.WRAP_CONTENT));
        head.addView(Btn.icon(getContext(), Btn.CARD, R.drawable.ic_refresh, "New mix", 38, () -> make(false)), Ui.line(76, 76, 12, 0, 0, 0));
        start = new Btn(getContext(), Btn.FILLED, R.drawable.ic_play, "Start", this::start).text(29);
        head.addView(start, Ui.line(LayoutParams.WRAP_CONTENT, 76, 12, 0, 0, 0));
        root.addView(head, Ui.line(LayoutParams.MATCH_PARENT, 92, 0, 0, 0, 12));
        body = new FrameLayout(getContext());
        root.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        list = new Songs(deck, "Your radio") {
            @Override
            void describe(Row r, int position, Track t) {
                Song s = mix.songs.get(position);
                boolean dance = s.category == Category.DANCE || s.category == Category.AI_DANCE;
                r.text(t.title, t.artist, Likes.brief(s, System.currentTimeMillis()));
                r.tag(dance ? Likes.icon(s.category) : 0, dance ? Likes.name(s.category) : null);
            }

            @Override
            public void click(int position) {
                app.playback.playInOrder(mix.tracks, position, true, "your radio");
            }

            @Override
            public boolean options(int position) {
                SongSheet.open(deck, mix.tracks.get(position), Likes.why(mix.songs.get(position), System.currentTimeMillis()), null);
                return true;
            }
        };
        body.addView(list.grid);
        root(root);
    }

    @Override
    Nav.Item first() {
        return start;
    }

    @Override
    void refresh() {
        int known = app.tiktokAll - app.tiktokWaiting;
        if (outdated()) make(true);
        boolean empty = known == 0;
        Ui.show(head, !empty);
        Ui.show(list.grid, !empty);
        if (blank != null) body.removeView(blank);
        blank = null;
        if (!empty) return;
        blank = app.tiktokAll == 0
                ? new Blank(getContext(), R.drawable.ic_radio, "A radio from your TikTok likes",
                "Bring in the videos you liked and name their songs. The radio plays what you like often and lately, and dances a little more.")
                .button(Btn.FILLED, R.drawable.ic_import, "Bring in your likes", () -> deck.open(Deck.TIKTOK))
                : new Blank(getContext(), R.drawable.ic_radio, "Name a song to start the radio",
                Texts.count(app.tiktokWaiting, "video is", "videos are") + " waiting for a title and artist.")
                .button(Btn.FILLED, R.drawable.ic_edit, "Name their songs", () -> deck.open(Deck.TIKTOK));
        if (!app.library.songs.isEmpty()) blank.button(Btn.CARD, R.drawable.ic_shuffle, "Shuffle your library", () -> app.playback.shuffle(app.library.songs, "All songs"));
        body.addView(blank, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private boolean outdated() {
        return madeFrom != app.tiktokEdits || madeWith != app.library.songs;
    }

    /** @param quiet when the app asks for it and not the user */
    private void make(boolean quiet) {
        if (mixing) return;
        mixing = true;
        madeFrom = app.tiktokEdits;
        madeWith = app.library.songs;
        List<Track> library = madeWith;
        app.load(() -> draw(app, library), (m, e) -> {
            mixing = false;
            if (m == null) {
                app.notice(e.getMessage());
                return;
            }
            mix = m;
            int away = m.tracks.size() - m.here;
            text.setText(Texts.join(Texts.count(m.known, "song", "songs") + (away == 0 ? " you like" : ""),
                    away == 0 ? "" : away + (app.youtubeReady() ? " from YouTube" : " only on YouTube")));
            list.set(m.tracks);
            if (!quiet) app.notice("Mixed again");
            if (outdated()) make(true);
        });
    }

    static Mix draw(App app, List<Track> library) {
        List<TikTokItem> known = app.tiktok.items(TikTokItem::isIdentified, 0, Integer.MAX_VALUE);
        List<Song> songs = Radio.songs(known, System.currentTimeMillis());
        List<Song> order = Radio.order(songs, app.history.songs(), LENGTH, new Random());
        return new Mix(order, Radio.tracks(order, library), songs.size());
    }

    private void start() {
        if (mix == null || mix.tracks.isEmpty()) return;
        // Starts with a song that can play right here, if there is one.
        List<Track> t = new ArrayList<>(mix.tracks);
        int first = 0;
        while (first < t.size() && !app.playback.here(t.get(first))) first++;
        app.playback.playInOrder(t, first == t.size() ? 0 : first, false, "your radio");
    }

    @Override
    void playback() {
        super.playback();
        list.grid.rebind();
    }
}
