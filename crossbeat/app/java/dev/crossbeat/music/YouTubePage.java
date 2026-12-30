package dev.crossbeat.music;

import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.Playlist;
import dev.crossbeat.core.Track;
import dev.crossbeat.core.YouTube;
import dev.crossbeat.core.YouTubeVideo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** YouTube with the user's own key: a search, the user's playlists, and the videos they liked. */
final class YouTubePage extends Tab {
    private static final int RESULTS = 0, PLAYLISTS = 1, LIKED = 2;

    private final LinearLayout root;
    private final View setup;
    private final Field field;
    private final Chips chips;
    private final FrameLayout body;
    private final TextView left;
    private final Results results = new Results();
    private final Grid found;
    private Remote playlists, liked;
    private Blank blank;
    private List<YouTubeVideo> videos = Collections.emptyList();
    private String asked = "";
    private boolean searching;
    private MusicException error;
    private int part = PLAYLISTS;
    /** Whose playlists are on screen, to load them again for another account. */
    private String account;

    YouTubePage(Deck deck) {
        super(deck);
        setup = missing();
        root = Ui.column(getContext());
        field = new Field(getContext(), "", "Search YouTube for a song").action(EditorInfo.IME_ACTION_SEARCH).done(() -> search(this.field().text()));
        root.addView(field, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 14));
        chips = new Chips(getContext(), 29, this::part).add(0, "Results").add(0, "Playlists").add(0, "Liked videos");
        root.addView(chips, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 12));
        body = new FrameLayout(getContext());
        root.addView(body, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        found = new Grid(getContext(), 1, Songs.HEIGHT, 0, results);
        body.addView(found);
        LinearLayout foot = Ui.row(getContext());
        left = Ui.text(getContext(), "", Type.REGULAR, 24, Tone.SOFT);
        foot.addView(left, Ui.stretch(LayoutParams.WRAP_CONTENT));
        links(foot);
        root.addView(foot, Ui.line(LayoutParams.MATCH_PARENT, 60, 6, 8, 0, 0));
        root(setup);
    }

    private Field field() {
        return field;
    }

    /** Google asks for these wherever an app offers YouTube. */
    private void links(LinearLayout to) {
        String[][] all = {{"Terms", YouTube.TERMS_URL}, {"Privacy", YouTube.PRIVACY_URL}, {"Access", YouTube.PERMISSIONS_URL}};
        for (String[] l : all) {
            Btn b = new Btn(getContext(), Btn.BARE, 0, l[0], () -> Links.open(deck.screen(), l[1])).text(24);
            to.addView(b, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, 56));
        }
    }

    /** What works without setup, and what the setup adds. */
    private View missing() {
        LinearLayout l = Ui.column(getContext());
        l.addView(new Blank(getContext(), R.drawable.ic_video, "YouTube isn't set up",
                "With your own free Google key, CrossBeat finds official videos and shows your playlists and liked videos. "
                        + "Without it, songs open in YouTube Music or YouTube, and everything else works.")
                .button(Btn.FILLED, R.drawable.ic_key, "Set it up", () -> open(new YouTubeSetup(this)))
                .button(Btn.CARD, R.drawable.ic_open, "Open YouTube Music", () -> Links.open(deck.screen(), "https://music.youtube.com/")));
        LinearLayout foot = Ui.row(getContext());
        foot.setGravity(Gravity.CENTER);
        links(foot);
        l.addView(foot, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 72));
        return new Pane(getContext(), l);
    }

    @Override
    void refresh() {
        if (!app.youtubeReady()) {
            if (root() != setup) root(setup);
            return;
        }
        if (root() != root) root(root);
        YouTube.Status s = app.youtubeStatus;
        left.setText(s.searchesLeft == 1 ? "1 search left today" : s.searchesLeft + " searches left today");
        String now = s.state == YouTube.State.READY ? s.account : null;
        if (now == null ? account != null : !now.equals(account)) {
            account = now;
            if (playlists != null) body.removeView(playlists);
            if (liked != null) body.removeView(liked);
            playlists = liked = null;
        }
        Ui.show(chips.chip(RESULTS), !asked.isEmpty());
        part(part);
    }

    private void part(int p) {
        part = p == RESULTS && asked.isEmpty() ? PLAYLISTS : p;
        chips.choose(part);
        if (blank != null) body.removeView(blank);
        blank = null;
        boolean in = account != null;
        if (part == RESULTS) results();
        else if (!in) {
            boolean again = app.youtubeStatus.state == YouTube.State.SIGN_IN_AGAIN;
            say(new Blank(getContext(), R.drawable.ic_lock, again ? "Google asks you to sign in again" : "Sign in to see them",
                    "CrossBeat asks to read your YouTube playlists and liked videos. It can't change anything.")
                    .button(Btn.FILLED, 0, "Sign in with Google", () -> deck.screen().pickAccount()));
        } else if (part == PLAYLISTS && playlists == null) {
            playlists = add(new Remote(deck, "YouTube", "You have no playlists on YouTube.", app.youtube::playlists, this::playlist));
        } else if (part == LIKED && liked == null) {
            liked = add(new Remote(deck, "Liked on YouTube", "You haven't liked a video on YouTube.", app.youtube::liked, x -> {}));
        }
        Ui.show(found, part == RESULTS && blank == null);
        if (playlists != null) Ui.show(playlists, part == PLAYLISTS && in);
        if (liked != null) Ui.show(liked, part == LIKED && in);
    }

    private Remote add(Remote r) {
        body.addView(r, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        return r.load();
    }

    private void say(Blank b) {
        blank = b;
        body.addView(b, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private void playlist(Playlist p) {
        open(Remote.level(this, p.title, "YouTube playlist", new Remote(deck, p.title, "This playlist has no videos that can play.",
                token -> app.youtube.playlist(p.id, token), x -> {})));
    }

    // ---- the search

    void search(String query) {
        if (!app.youtubeReady() || query.isEmpty()) {
            if (app.youtubeReady()) deck.nav().focus(field);
            return;
        }
        home();
        field.text(query);
        if (searching) return;
        searching = true;
        asked = query;
        error = null;
        videos = Collections.emptyList();
        found.refresh();
        part = RESULTS;
        refresh();
        app.load(() -> app.youtube.search(query), (l, e) -> {
            searching = false;
            error = e;
            videos = l != null ? l : Collections.emptyList();
            found.refresh();
            app.youtubeChanged();
            if (visible() && part == RESULTS && !videos.isEmpty() && !deck.nav().modal()) post(() -> deck.nav().focus(found));
        });
    }

    private void results() {
        if (searching) say(new Blank(getContext(), R.drawable.ic_search, "Searching YouTube", null));
        else if (error != null) {
            say(new Blank(getContext(), R.drawable.ic_warning, "That didn't work", error.getMessage())
                    .button(Btn.CARD, R.drawable.ic_open, "Search in YouTube Music", () -> Links.open(deck.screen(), Track.wanted(asked, ""), true)));
        } else if (videos.isEmpty()) say(new Blank(getContext(), R.drawable.ic_search, "No videos", "YouTube has nothing for “" + asked + "”."));
    }

    @Override
    void playback() {
        super.playback();
        found.rebind();
        if (playlists != null) playlists.grid.rebind();
        if (liked != null) liked.grid.rebind();
    }

    /** YouTube's results in YouTube's order. */
    private final class Results implements Grid.Source {
        @Override
        public int count() {
            return videos.size();
        }

        @Override
        public View cell(View old, int position) {
            Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
            YouTubeVideo v = videos.get(position);
            Track now = app.playback.current();
            r.setTag(v);
            r.text(v.track.title, v.embeddable ? v.channel : Texts.join(v.channel, "Opens in YouTube"), v.track.durationMs > 0 ? Texts.time(v.track.durationMs) : "");
            r.tag(v.official ? R.drawable.ic_check : 0, v.official ? "Official" : null);
            r.art(app.art.small(v.track, b -> {
                if (r.getTag() == v) r.art(b, 0);
            }), R.drawable.ic_video).state(now != null && now.key().equals(v.track.key()), !app.playback.playing(), false);
            r.use(new Row.Use() {
                @Override
                public void click() {
                    Results.this.click(position);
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
            YouTubeVideo v = videos.get(position);
            if (!v.embeddable) {
                Links.open(deck.screen(), v.track, false);
                return;
            }
            List<Track> all = new ArrayList<>();
            int at = 0;
            for (YouTubeVideo x : videos) {
                if (x == v) at = all.size();
                if (x.embeddable) all.add(x.track);
            }
            app.playback.play(all, at, "YouTube");
        }

        @Override
        public boolean options(int position) {
            SongSheet.open(deck, videos.get(position).track, null);
            return true;
        }
    }
}
