package dev.crossbeat.music;

import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Point;
import android.os.Bundle;
import android.os.PowerManager;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.io.FileDescriptor;
import java.io.PrintWriter;

/**
 * The app's entry. With two displays it shows Now Playing on the top one and opens the deck on the bottom one. On a
 * single display it is the deck, with Now Playing next to it where there's room and in full over it when asked.
 */
public final class MainActivity extends Screen implements Deck.Now {
    /** Enough room for the deck as wide as on the Thor's bottom screen, and Now Playing beside it. */
    private static final int WIDE = 1800, DECK = 1240;

    private NowView now;
    private Deck deck;
    private Notices overNow;
    private Point built;
    private boolean two, started, full;
    /** It stopped because the device went to sleep, so the bottom screen is as the user left it. */
    private boolean asleep;
    /** Where the panel goes back to from the full view, or null when there is none. */
    private ViewGroup.LayoutParams side;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
        if (two) belowMe();
    }

    /** Opened again from the launcher: everything comes back, on the screens where it belongs. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (two) belowMe();
    }

    /** Opens the deck below, and moves up first when the app was started on the bottom screen. */
    private void belowMe() {
        Display d = getDisplay();
        if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY) Screens.start(this, MainActivity.class, Display.DEFAULT_DISPLAY);
        Screens.openDeck(this);
    }

    private void build() {
        Point size = size();
        boolean spread = Screens.two(this);
        if (size.equals(built) && spread == two) return;
        boolean was = started;
        if (was) leaveView();
        built = size;
        two = spread;
        full = false;
        FrameLayout root = new FrameLayout(this);
        FrameLayout.LayoutParams all = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (two) {
            deck = null;
            now = new NowView(this, NowView.TOP, App.get.playback::toggle, () -> Screens.openDeck(this));
            root.addView(now, all);
        } else {
            int side = size.x >= WIDE ? size.x - DECK : 0;
            now = new NowView(this, side > 0 ? NowView.SIDE : NowView.FULL, this::open, this::close);
            deck = new Deck(this, size.x - side, size.y, this);
            root.addView(deck, Ui.at(0, 0, size.x - side, size.y));
            if (side > 0) root.addView(now, Ui.at(size.x - side, 0, side, size.y));
            else root.addView(now, all);
            Ui.show(now, side > 0);
            overNow = new Notices(this);
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            p.topMargin = 40;
            root.addView(overNow, p);
        }
        show(root);
        if (was) enterView();
    }

    // ---- Now Playing in full, on one display

    @Override
    public void open() {
        if (full || two) return;
        full = true;
        side = now.getVisibility() == View.VISIBLE ? now.getLayoutParams() : null;
        now.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        now.mode(NowView.FULL);
        Ui.show(now, true);
        now.post(() -> {
            if (full) deck.nav().push(now, now.first());
        });
    }

    @Override
    public boolean close() {
        if (!full) return false;
        full = false;
        deck.nav().pop(now);
        if (side != null) {
            now.setLayoutParams(side);
            now.mode(NowView.SIDE);
        } else {
            // YouTube only plays where the user can see it.
            App.get.playback.videoHidden();
            Ui.show(now, false);
        }
        return true;
    }

    @Override
    public boolean back() {
        return full && now.unwind();
    }

    @Override
    public boolean beside() {
        return !two && built.x >= WIDE;
    }

    @Override
    Notices notices() {
        return two ? null : full ? overNow : deck.notices();
    }

    // ---- while it's visible

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        build();
        enterView();
        if (two && !asleep && !App.get.visible(DeckActivity.class)) Screens.openDeck(this);
        asleep = false;
    }

    @Override
    protected void onStop() {
        asleep = !getSystemService(PowerManager.class).isInteractive();
        leaveView();
        started = false;
        super.onStop();
    }

    private void enterView() {
        now.start();
        if (deck != null) deck.start();
        else Pad.above(top);
        App.get.playback.screen(now.video());
        others();
    }

    private void leaveView() {
        App.get.playback.screen(null);
        now.stop();
        if (deck != null) deck.stop();
        else Pad.above(null);
    }

    @Override
    void others() {
        if (two) now.alone(!App.get.visible(DeckActivity.class));
    }

    @Override
    void displays() {
        boolean was = two;
        build();
        if (two && !was) belowMe();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    /** The top screen's own buttons, for the controller. */
    private final Pad.Target top = new Pad.Target() {
        private NowView of;
        private Nav nav;

        @Override
        public Nav nav() {
            if (of != now) {
                of = now;
                nav = new Nav(now);
            }
            return nav;
        }

        @Override
        public void button(int b) {
            Playback p = App.get.playback;
            switch (b) {
                case Pad.PLAY: p.toggle(); break;
                case Pad.SONG_BACK: p.previous(); break;
                case Pad.SONG_NEXT: p.next(); break;
                default: Screens.openDeck(MainActivity.this);
            }
        }

        @Override
        public boolean back() {
            return now.unwind();
        }
    };

    /** For {@code adb shell dumpsys activity dev.crossbeat.music}. */
    @Override
    public void dump(String prefix, FileDescriptor fd, PrintWriter out, String[] args) {
        App.get.playback.dump(out);
        App.get.songbook.dump(out);
    }
}
