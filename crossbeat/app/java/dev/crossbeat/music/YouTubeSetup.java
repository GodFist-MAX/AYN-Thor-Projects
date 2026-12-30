package dev.crossbeat.music;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.YouTube;

import java.io.IOException;
import java.io.InputStream;

/** Takes the user through getting a key from Google, and saves it. */
final class YouTubeSetup extends Level {
    private final Field key, client;
    private final Btn save;

    YouTubeSetup(Tab tab) {
        super(tab, "Set up YouTube", "Your own key, kept encrypted on this device");
        LinearLayout all = Ui.column(getContext());
        YouTube.Status s = app.youtubeStatus;
        String[] steps = {"On a computer, open console.cloud.google.com/auth/overview/personal with the Google account whose playlists you want to see. "
                + "Make a new project just for CrossBeat: Google asks for one per app.",
                "Choose Android as the application type there, and enter these two lines.",
                "In the same project, turn on the YouTube Data API v3. Then make an API key under Credentials, and limit it to that API and to the two lines above.",
                "Enter the key here, or put it in a JSON file as CrossBeat's README shows and choose that."};
        for (int i = 0; i < 2; i++) all.addView(new Step(getContext(), i + 1, steps[i]));
        String name = s == null ? getContext().getPackageName() : s.packageName, sha1 = s == null ? "" : s.sha1;
        all.addView(copy("Package name", name));
        all.addView(copy("SHA-1 of the key that signed this app", sha1.isEmpty() ? "Not known yet" : sha1));
        for (int i = 2; i < 4; i++) all.addView(new Step(getContext(), i + 1, steps[i]));

        String saved = s != null && s.keyHint != null ? "Saved, ends in " + s.keyHint : "AIza…";
        key = new Field(getContext(), "API key", saved).literal();
        client = new Field(getContext(), "Android OAuth client ID, for your own reference", "Optional").literal();
        if (s != null && s.clientId != null) client.text(s.clientId);
        all.addView(key, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 12, 0, 14));
        all.addView(client, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 24));
        LinearLayout row = Ui.row(getContext());
        row.addView(new Btn(getContext(), Btn.CARD, R.drawable.ic_folder, "Choose a file", () -> tab.deck.screen().pickYouTubeFile()).text(30), Ui.stretch(84));
        save = new Btn(getContext(), Btn.FILLED, R.drawable.ic_check, "Save", this::save).text(30);
        LinearLayout.LayoutParams p = Ui.stretch(84);
        p.leftMargin = 16;
        row.addView(save, p);
        all.addView(row, Ui.line(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0, 0, 30));
        key.next(client).below(160);
        client.action(EditorInfo.IME_ACTION_DONE).done(() -> tab.deck.nav().focus(save));
        content(new Pane(getContext(), all));
    }

    /** A value to enter at Google. A tap copies it. */
    private Line copy(String name, String value) {
        return new Line(getContext(), Line.PLAIN, R.drawable.ic_copy, name, value, () -> {
            getContext().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(name, value));
            app.notice("Copied");
        });
    }

    @Override
    Nav.Item first() {
        return key;
    }

    private void save() {
        String k = key.text(), c = client.text();
        boolean had = app.youtubeReady();
        if (k.isEmpty() && !had) {
            app.notice("Enter the API key first");
            tab.deck.nav().focus(key);
            return;
        }
        app.load(() -> {
            app.youtube.configure(k, c);
            return app.youtube.status();
        }, (s, e) -> {
            done(app, s, e);
            if (e == null && isAttachedToWindow()) tab.back();
        });
    }

    /** Saves the settings from a file the user picked. */
    static void read(App app, Uri file) {
        app.load(() -> {
            try (InputStream in = app.getContentResolver().openInputStream(file)) {
                if (in == null) throw new IOException("no stream");
                app.youtube.configure(in);
                return app.youtube.status();
            } catch (IOException | SecurityException e) {
                throw new MusicException(MusicException.STORAGE, "Couldn't open that file");
            }
        }, (s, e) -> done(app, s, e));
    }

    private static void done(App app, YouTube.Status s, MusicException e) {
        app.notice(e != null ? e.getMessage() : s.state == YouTube.State.NOT_CONFIGURED ? "The client ID is saved. The API key is still missing."
                : "YouTube is set up");
        app.youtubeChanged();
    }
}
