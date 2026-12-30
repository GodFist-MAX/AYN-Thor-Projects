package dev.crossbeat.music;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.View;
import android.widget.LinearLayout;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.LanguageModel;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.YouTube;

import java.util.ArrayList;
import java.util.List;

/** Settings, what is set up, and what each part does without it. */
final class SettingsPage extends Tab implements Songbook.Listener {
    private final LinearLayout list;
    /** The page is only built again when something on it is different, so the highlight keeps its place. */
    private String built = "";

    SettingsPage(Deck deck) {
        super(deck);
        list = Ui.column(getContext());
        root(new Pane(getContext(), list));
    }

    /** Each may have changed outside the app: an approval taken back, or a saved key that couldn't be read before. */
    @Override
    void opened() {
        app.youtubeChanged();
        app.extensionsChanged();
        app.songbook.look();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        app.songbook.add(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        app.songbook.remove(this);
    }

    @Override
    public void onLyrics() {
        if (visible() && root().getVisibility() == VISIBLE) refresh();
    }

    @Override
    void refresh() {
        String now = state();
        if (now.equals(built)) return;
        built = now;
        int at = -1;
        Nav.Item was = deck.nav().current();
        for (int i = 0; i < list.getChildCount(); i++) if (list.getChildAt(i) == was) at = i;
        list.removeAllViews();
        fill();
        if (at < 0) return;
        View next = list.getChildAt(Math.min(at, list.getChildCount() - 1));
        if (next instanceof Line) list.post(() -> deck.nav().focus((Line) next));
    }

    private String state() {
        StringBuilder b = new StringBuilder();
        YouTube.Status y = app.youtubeStatus;
        b.append(app.library.state).append(app.library.songs.size()).append('/').append(app.library.hidden).append(app.prefs.everything())
                .append(app.prefs.twoScreens()).append(Screens.second(getContext()) != null).append(notifications()).append(app.tiktokAll)
                .append('/').append(app.tiktokWaiting);
        if (y != null) b.append(y.state).append(y.keyHint).append(y.account).append(y.searchesLeft);
        for (Extension e : app.extensionList) b.append(e.packageName).append(e.state);
        b.append(app.songbook.online()).append(app.songbook.target()).append(app.songbook.languages().size()).append(here());
        return b.toString();
    }

    private void head(String s) {
        list.addView(new Head(getContext(), s), Ui.line(LayoutParams.MATCH_PARENT, 34, 26, list.getChildCount() == 0 ? 6 : 30, 0, 8));
    }

    private Line line(int kind, int icon, String title, String sub, Runnable r) {
        Line l = new Line(getContext(), kind, icon, title, sub, r);
        list.addView(l, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return l;
    }

    private void fill() {
        head("Music on this device");
        boolean allowed = Library.allowed(getContext());
        if (!allowed) {
            line(Line.OPENS, R.drawable.ic_lock, "Allow access to your music", "Android asks before CrossBeat may read the songs on this device.",
                    () -> deck.screen().ask(Manifest.permission.READ_MEDIA_AUDIO)).warn(true);
        } else {
            line(Line.PLAIN, R.drawable.ic_refresh, "Look for new music", Texts.join(Texts.count(app.library.songs.size(), "song", "songs"),
                    Texts.count(app.library.albums.size(), "album", "albums"), Texts.count(app.library.artists.size(), "artist", "artists")), () -> {
                app.library.load();
                app.notice("Looking for new music");
            });
            boolean all = app.prefs.everything();
            line(Line.SWITCH, R.drawable.ic_song, "Short clips and game sounds", all ? "Shown with your songs" : app.library.hidden == 0 ? "None on this device"
                    : Texts.count(app.library.hidden, "file is", "files are") + " left out", () -> {
                app.prefs.everything(!all);
                app.library.load();
                refresh();
            }).on(all);
        }
        if (!notifications()) line(Line.OPENS, R.drawable.ic_info, "Show the player in notifications",
                "Without it the music still plays in the background, and you stop it here.", () -> deck.screen().ask(Manifest.permission.POST_NOTIFICATIONS));

        if (Screens.second(getContext()) != null) {
            head("Screens");
            boolean two = app.prefs.twoScreens();
            line(Line.SWITCH, R.drawable.ic_screens, "Use both screens", two ? "Now Playing on top, everything else down here"
                    : "Everything is on one screen", () -> {
                app.prefs.twoScreens(!two);
                app.screensChanged();
            }).on(two);
        }

        head("TikTok");
        line(Line.OPENS, R.drawable.ic_import, "Import your likes", app.tiktokAll == 0 ? "From the file TikTok gives you" : Texts.join(Texts.count(app.tiktokAll, "video", "videos"),
                app.tiktokWaiting == 0 ? "all have their song" : Texts.count(app.tiktokWaiting, "waits for a song", "wait for a song")), () -> deck.open(Deck.TIKTOK));
        if (app.tiktokAll > 0) line(Line.PLAIN, R.drawable.ic_trash, "Delete everything from TikTok", "The videos and the songs you named, on this device only", this::askDelete);

        youtube();
        extensions();
        lyrics();

        head("About");
        line(Line.OPENS, R.drawable.ic_info, "Buttons", "What the controller does", () -> open(new Buttons(this)));
        line(Line.PLAIN, R.drawable.ic_lock, "Your data stays here", "CrossBeat has no account, no ads, and no server. It only goes online for YouTube, "
                + "for lyrics and their translation, and for what a paired extension offers.", null);
        line(Line.PLAIN, 0, "CrossBeat " + version(), "Text is set in Inter, under the SIL Open Font License.", null);
    }

    private void youtube() {
        head("YouTube");
        YouTube.Status y = app.youtubeStatus;
        if (!app.youtubeReady()) {
            line(Line.OPENS, R.drawable.ic_key, "Set up YouTube", "Not set up. Songs that aren't on this device open in YouTube Music or YouTube.",
                    () -> open(new YouTubeSetup(this)));
            return;
        }
        line(Line.OPENS, R.drawable.ic_key, "API key", "Ends in " + y.keyHint + ". " + y.searchesLeft + " of 100 searches left today.", () -> open(new YouTubeSetup(this)));
        if (y.account != null && y.state == YouTube.State.READY) {
            line(Line.PLAIN, R.drawable.ic_artist, "Sign out", y.account, () -> run(() -> app.youtube.signOut(), "Signed out"));
        } else {
            line(Line.OPENS, R.drawable.ic_artist, y.state == YouTube.State.SIGN_IN_AGAIN ? "Sign in again" : "Sign in with Google",
                    "For your playlists and liked videos. CrossBeat can only read them.", () -> deck.screen().pickAccount());
        }
        line(Line.PLAIN, R.drawable.ic_trash, "Remove the YouTube setup", "Deletes the key, signs out, and forgets every result",
                () -> new Sheet(deck, "Remove the YouTube setup?", "The key and everything from YouTube are deleted from this device.")
                        .question("Keep it", "Remove", () -> run(() -> app.youtube.clearConfiguration(), "Removed")).open());
    }

    private void extensions() {
        head("Extensions");
        if (app.extensionList.isEmpty()) {
            line(Line.PLAIN, R.drawable.ic_extension, "None installed", "CrossBeat works fully without one. An extension is a separate app that adds playlists and songs, "
                    + "or names the songs in videos. A tap looks for new ones.", () -> {
                app.extensionsChanged();
                app.notice("Looking for extensions");
            });
            return;
        }
        List<Extension> all = new ArrayList<>(app.extensionList);
        for (Extension e : all) line(Line.OPENS, R.drawable.ic_extension, e.label, ExtensionSheet.state(e), () -> ExtensionSheet.open(deck, e))
                .warn(e.state == Extension.State.CHANGED || e.state == Extension.State.WAITING);
    }

    private void lyrics() {
        Songbook book = app.songbook;
        head("Lyrics");
        line(Line.SWITCH, R.drawable.ic_search, "Look for lyrics online", book.online() ? "At LRCLIB, which learns the title, artist, and length of your songs"
                : "Only those that are on this device or come from an extension", () -> book.online(!book.online())).on(book.online());
        if (book.languages().isEmpty()) return;
        line(Line.OPENS, R.drawable.ic_translate, "Translate to", book.targetName(), () -> open(new LanguageLevel(this)));
        line(Line.OPENS, R.drawable.ic_import, "Languages on this device", here(), () -> open(new ModelsLevel(this)));
        line(Line.OPENS, R.drawable.ic_info, "About the translation", "Who translates, and what they learn", () -> open(new Notice(this)));
    }

    /** Which languages were downloaded, and what they take. */
    private String here() {
        List<LanguageModel> all = app.songbook.models();
        if (all == null) return "";
        List<String> names = new ArrayList<>();
        long size = 0;
        for (LanguageModel m : all) {
            if (m.state != LanguageModel.State.READY) continue;
            names.add(m.name);
            size += m.sizeBytes;
        }
        if (names.isEmpty()) return "Only English, which comes with the app";
        return Texts.join(names.size() > 3 ? names.size() + " besides English" : Texts.list(names.toArray(new String[0])), ModelsLevel.space(size));
    }

    private interface Work {
        void run() throws MusicException;
    }

    private void run(Work w, String done) {
        app.load(() -> {
            w.run();
            return true;
        }, (ok, e) -> {
            app.notice(e != null ? e.getMessage() : done);
            app.youtubeChanged();
        });
    }

    private void askDelete() {
        new Sheet(deck, "Delete everything from TikTok?", Texts.count(app.tiktokAll, "video", "videos") + " and the songs you gave them go away. TikTok itself isn't touched.")
                .question("Keep them", "Delete", () -> app.load(() -> {
                    app.tiktok.clear();
                    return true;
                }, (ok, e) -> {
                    app.notice(e != null ? e.getMessage() : "Deleted");
                    app.tiktokChanged();
                })).open();
    }

    private boolean notifications() {
        return getContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private String version() {
        try {
            return getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** A heading in the artwork's color, which changes with the song. */
    private static final class Head extends View {
        private final String text;

        Head(Context ctx, String text) {
            super(ctx);
            this.text = text;
            setContentDescription(text);
            setAccessibilityHeading(true);
        }

        @Override
        protected void onDraw(Canvas c) {
            TextPaint p = Type.paint(Type.BOLD, 28, Ui.tone().accent);
            c.drawText(text, 0, (getHeight() - p.ascent() - p.descent()) / 2, p);
        }
    }

    /** What the makers of the translation want everyone to know. */
    private static final class Notice extends Level {
        Notice(Tab tab) {
            super(tab, "About the translation", "");
            LinearLayout l = Ui.column(getContext());
            for (String s : app.songbook.notice().split("\n+")) {
                int at = s.indexOf("https://");
                if (at < 0) l.addView(new Line(getContext(), Line.PLAIN, 0, "", s, null));
                else l.addView(new Line(getContext(), Line.OPENS, 0, "", s, () -> Links.open(tab.deck.screen(), s.substring(at).trim())));
            }
            content(new Pane(getContext(), l));
        }
    }

    /** What each button of the controller does. */
    private static final class Buttons extends Level {
        Buttons(Tab tab) {
            super(tab, "Buttons", "On either screen");
            LinearLayout l = Ui.column(getContext());
            String[][] all = {{"D-pad, left stick", "Move the highlight"}, {"Right stick", "Run through a list"}, {"A", "Choose"}, {"B", "Back"},
                    {"X", "Play or pause"}, {"Y", "More about the highlighted song, or about the lyrics"}, {"L1, R1", "Tab to the left or right"},
                    {"L2, R2", "Previous or next song"}, {"Select", "Jump between the page, the queue, and the controls"},
                    {"Start", "Now Playing, or the current song in the queue"}};
            for (String[] b : all) l.addView(new Line(getContext(), Line.PLAIN, 0, b[0], b[1], null));
            content(new Pane(getContext(), l));
        }

        @Override
        Nav.Item first() {
            return (Line) ((LinearLayout) ((Pane) content()).getChildAt(0)).getChildAt(0);
        }
    }
}
