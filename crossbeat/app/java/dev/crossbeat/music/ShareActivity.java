package dev.crossbeat.music;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;

import dev.crossbeat.core.TikTokItem;

/** The card over TikTok after the user shared a video to CrossBeat: it's saved, and can get its song right away. */
public final class ShareActivity extends Screen implements Host, Pad.Target {
    private FrameLayout layer;
    private Nav nav;
    private Notices notices;
    private SongForm form;
    private TikTokItem item;
    private boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        layer = new FrameLayout(this);
        nav = new Nav(layer);
        notices = new Notices(this);
        root.addView(layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        p.topMargin = 40;
        root.addView(notices, p);
        show(root);
        Intent i = getIntent();
        CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT), subject = i.getCharSequenceExtra(Intent.EXTRA_SUBJECT);
        App app = App.get;
        app.load(() -> app.tiktok.addShared(text == null ? "" : text.toString(), subject == null ? null : subject.toString()), (added, e) -> {
            app.tiktokChanged();
            if (isFinishing() || isDestroyed()) return;
            if (e != null) {
                new Sheet(this, "Nothing to add", e.getMessage() + "\n\nIn TikTok, tap Share on a video, and pick CrossBeat.")
                        .buttons("Close", "Open CrossBeat", this::openApp, true).closed(this::finish).open();
            } else {
                ask(added);
            }
        });
    }

    private void ask(TikTokItem i) {
        item = i;
        form = new SongForm(this, nav);
        form.fill(i.title, i.artist, i.category());
        form.last(EditorInfo.IME_ACTION_DONE, this::save);
        String said = i.caption.isEmpty() ? Likes.hashtags(i) : i.caption;
        new Sheet(this, i.isIdentified() ? "It's in your likes" : "Added. Which song is it?", said.isEmpty() ? Likes.title(i) : said)
                .add(form, form.first()).buttons(i.isIdentified() ? "Close" : "Later", "Save", this::save, false).closed(this::finish).open();
    }

    private void save() {
        if (busy || !form.ready()) return;
        busy = true;
        App app = App.get;
        String title = form.title(), artist = form.artist();
        app.load(() -> {
            app.tiktok.setSong(item.key, title, artist);
            if (form.category() != item.category()) app.tiktok.setCategory(item.key, form.category());
            return true;
        }, (ok, e) -> {
            busy = false;
            if (e != null) {
                app.notice(e.getMessage());
                return;
            }
            app.tiktokChanged();
            Sheet.back(this);
        });
    }

    private void openApp() {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    @Override
    protected void onStart() {
        super.onStart();
        Pad.target(this);
    }

    @Override
    protected void onStop() {
        Pad.release(this);
        super.onStop();
    }

    @Override
    Notices notices() {
        return notices;
    }

    @Override
    public ViewGroup layer() {
        return layer;
    }

    @Override
    public Nav nav() {
        return nav;
    }

    @Override
    public Screen screen() {
        return this;
    }

    @Override
    public void button(int button) {
        if (button == Pad.PLAY) App.get.playback.toggle();
    }

    @Override
    public boolean back() {
        if (!Sheet.back(this)) finish();
        return true;
    }
}
