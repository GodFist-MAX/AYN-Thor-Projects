package dev.thor.livewallpaper;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.Display;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.ui.Deck;
import dev.thor.livewallpaper.ui.DeckView;
import dev.thor.livewallpaper.ui.Keys;
import dev.thor.livewallpaper.ui.Oel;
import dev.thor.livewallpaper.ui.PickerLayout;
import dev.thor.livewallpaper.ui.StageView;
import dev.thor.livewallpaper.ui.Ticker;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Imports wallpapers and puts them on the Thor's screens.
 *
 * <p>This window is the top screen, with the large live preview. The library and the buttons are a
 * {@link DeckActivity} on the bottom screen. With one screen both share this window.
 */
public class PickerActivity extends Activity
        implements Deck.Host, DeckActivity.Owner, Ticker.Scene, DisplayManager.DisplayListener {
    private static final String TAG = "ThorWallpaper";
    private static final String CHOSEN = "chosen";
    private static final String TARGET = "target";
    private static final int REQ_FILE = 1;
    private static final int REQ_IMAGES = 2;
    private static final int REQ_LINK = 3;
    /** Holding a direction passes wallpapers without opening each of them. */
    private static final int SETTLE_MS = 140;
    private static final int NOTICE_MS = 6_000;
    /** A problem stays up longer, in case you were looking at the other screen. */
    private static final int PROBLEM_MS = 14_000;
    /** The other screen follows much sooner than this, or not at all. */
    private static final int FOLLOW_MS = 3_000;

    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "thor-import");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable playNow = this::play;
    private final Runnable rearrange = this::screensChanged;
    private final Runnable shareInstead = this::share;
    private final Runnable closeAlone = this::closeAlone;
    private final Runnable awake = () -> {
        waking = false;
        screensChanged();
    };
    private final Runnable hush = () -> say("", Deck.Tone.QUIET);

    private SharedPreferences prefs;
    private PowerManager power;
    private DisplayManager displays;
    private Deck deck;
    private Keys keys;
    private Filmstrips strips;
    private Ticker ticker;
    private IdleClip idle;
    private PickerLayout layout;
    private StageView stage;
    private Preview topPreview;
    /** The deck, wherever it is. There is none while the bottom screen is opening. */
    private DeckView controls;
    private DeckActivity bottom;
    private Preview bottomPreview;
    /** The display the deck was sent to, also before it is there. */
    private int bottomOn = Display.INVALID_DISPLAY;
    private Deck.Mode played = Deck.Mode.BROWSE;
    private String chosenBefore = "";
    private int importing;
    private boolean started;
    /** This screen just came on again, and the bottom one with the deck may still be dark. */
    private boolean waking;
    /** The display this window was on when {@link #arrange} last ran. */
    private int arrangedOn = Display.INVALID_DISPLAY;
    private boolean askedForTop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(Assignments.PREFS, MODE_PRIVATE);
        power = getSystemService(PowerManager.class);
        displays = getSystemService(DisplayManager.class);
        deck = new Deck(this, Assignments.read(prefs));
        keys = new Keys(this::press);
        strips = new Filmstrips(this::showPictures);
        ticker = new Ticker(this);
        idle = new IdleClip(256, 64, 96);
        stage = new StageView(this, deck, strips, Filmstrip.of(new IdleClip(64, 16, 96)));
        topPreview = new Preview(stage.surface());
        layout = new PickerLayout(this, deck, stage);
        setContentView(layout);
        layout.getViewTreeObserver().addOnPreDrawListener(this::followWindow);
        FullScreen.fill(getWindow(), Oel.VOID);
        if (savedInstanceState != null) {
            chosenBefore = savedInstanceState.getString(CHOSEN, "");
            deck.aim(Assignments.Target.valueOf(savedInstanceState.getString(TARGET, Assignments.Target.TOP.name())));
        }
    }

    /** Setting the wallpaper changes the system colors, and Android restarts the activity for that. */
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(TARGET, deck.target().name());
        if (deck.current() != null) out.putString(CHOSEN, deck.current().id);
    }

    @Override
    protected void onStart() {
        super.onStart();
        begin();
    }

    @Override
    protected void onResume() {
        super.onResume();
        begin();
        screensChanged();
    }

    /** Home, or another app. Android can take seconds to stop this activity after that. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        rest();
    }

    /** Sleep is not leaving. Without the deck, the bottom screen would wake up with the home screen on it. */
    @Override
    protected void onStop() {
        super.onStop();
        if (power.isInteractive()) {
            rest();
        } else {
            pause();
            main.postDelayed(closeAlone, FOLLOW_MS);
        }
    }

    private void begin() {
        if (started) return;
        started = true;
        displays.registerDisplayListener(this, main);
        ThorWallpaperService.watch(this::refresh);
        waking = bottom != null;
        if (waking) main.postDelayed(awake, FOLLOW_MS);
        else bottomOn = Display.INVALID_DISPLAY;
        arrange();
        refresh();
        if (!chosenBefore.isEmpty()) {
            deck.focus(chosenBefore);
            chosenBefore = "";
            changed();
        }
        topPreview.resume();
        if (bottomPreview != null) bottomPreview.resume();
        ticker.resume();
    }

    /** Closes the bottom screen and stops everything that runs. */
    private void rest() {
        closeBottom();
        pause();
        askedForTop = false;
    }

    private void pause() {
        if (!started) return;
        started = false;
        main.removeCallbacks(shareInstead);
        main.removeCallbacks(awake);
        displays.unregisterDisplayListener(this);
        ThorWallpaperService.watch(null);
        ticker.pause();
        strips.want(List.of());
        topPreview.pause();
        if (bottomPreview != null) bottomPreview.pause();
    }

    @Override
    protected void onDestroy() {
        closeBottom();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        topPreview.release();
        strips.release();
        super.onDestroy();
    }

    // Screens

    /**
     * The preview belongs on the top screen, but an app cannot open a second window on display 0. So
     * when the app is opened from the bottom screen, this window moves up. It asks once per start. If
     * it is put back down after that, it stays there and everything shares the one screen. It also
     * stays while the top screen is off.
     */
    private void moveToTop() {
        int here = displayId();
        if (askedForTop || here == Display.INVALID_DISPLAY || here == Display.DEFAULT_DISPLAY) return;
        if (displays.getDisplay(Display.DEFAULT_DISPLAY).getState() == Display.STATE_OFF) return;
        askedForTop = true;
        Intent same = Intent.makeMainActivity(getComponentName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        try {
            startActivity(same, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
        } catch (RuntimeException e) {
            Log.w(TAG, "could not move to the top screen: " + e.getMessage());
        }
    }

    /**
     * Android can move a running window to the other screen, and every lifecycle callback may still
     * see the old one. A moved window is always drawn again, so this looks right before that.
     */
    private boolean followWindow() {
        if (started && displayId() != arrangedOn) {
            main.removeCallbacks(rearrange);
            main.post(rearrange);
        }
        return true;
    }

    private int displayId() {
        Display here = getDisplay();
        return here == null ? Display.INVALID_DISPLAY : here.getDisplayId();
    }

    /** Puts the deck on the bottom screen, or in this window if there is no second screen to use. */
    private void arrange() {
        arrangedOn = displayId();
        Display second = bottomScreen();
        if (second == null) {
            closeBottom();
            share();
            return;
        }
        if (second.getDisplayId() == bottomOn) return;
        closeBottom();
        bottomOn = second.getDisplayId();
        try {
            DeckActivity.open(this, this, bottomOn);
            main.postDelayed(shareInstead, FOLLOW_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not use display " + bottomOn + ": " + e.getMessage());
            share();
        }
    }

    /** Has the deck in this window. */
    private void share() {
        if (controls != null) return;
        controls = new DeckView(this, deck, strips, false, this::scrolled);
        layout.share(controls);
        changed();
    }

    @Override
    public View deckOpened(DeckActivity window) {
        main.removeCallbacks(shareInstead);
        if (bottom != null) dropBottom();
        bottom = window;
        controls = new DeckView(window, deck, strips, true, this::scrolled);
        bottomPreview = new Preview(controls.surface());
        if (started) bottomPreview.resume();
        layout.share(null);
        changed();
        return controls;
    }

    @Override
    public void deckClosed(DeckActivity window) {
        if (bottom != window) return;
        dropBottom();
        if (started) main.postDelayed(shareInstead, FOLLOW_MS);
    }

    @Override
    public void deckUp() {
        if (!started) main.postDelayed(closeAlone, FOLLOW_MS);
    }

    /** Without the picker nothing answers the deck's buttons. */
    private void closeAlone() {
        if (!started && bottom != null && bottom.isUp()) closeBottom();
    }

    /** Home on the bottom screen leaves the picker, which is one app on two screens. */
    @Override
    public void deckLeft() {
        if (moveTaskToBack(true)) rest();
    }

    private void closeBottom() {
        main.removeCallbacks(shareInstead);
        DeckActivity.cancel(this);
        bottomOn = Display.INVALID_DISPLAY;
        if (bottom == null) return;
        // When Android restarts the picker, the next one takes this window over. Closing it would
        // show the home screen for a moment.
        if (!isChangingConfigurations()) bottom.finish();
        dropBottom();
    }

    private void dropBottom() {
        bottomPreview.release();
        bottomPreview = null;
        bottom = null;
        controls = null;
    }

    private Display bottomScreen() {
        if (arrangedOn != Display.DEFAULT_DISPLAY) return null;
        Display found = null;
        for (Display display : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            // Both screens sleep and wake together, but not at exactly the same moment.
            boolean asleep = display.getDisplayId() == bottomOn && (waking || !power.isInteractive());
            boolean usable = display.isValid() && (asleep || display.getState() != Display.STATE_OFF)
                    && display.getDisplayId() != Display.DEFAULT_DISPLAY
                    && (display.getFlags() & Display.FLAG_PRIVATE) == 0;
            if (!usable) continue;
            if (display.getDisplayId() == Assignments.DISPLAY_BOTTOM) return display;
            if (found == null) found = display;
        }
        return found;
    }

    @Override
    public void onDisplayAdded(int displayId) {
        screensChanged();
    }

    @Override
    public void onDisplayRemoved(int displayId) {
        screensChanged();
    }

    @Override
    public void onDisplayChanged(int displayId) {
        screensChanged();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        screensChanged();
    }

    private void screensChanged() {
        if (!started) return;
        moveToTop();
        arrange();
        changed();
    }

    // Input

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return keys.handle(event) || super.dispatchKeyEvent(event);
    }

    @Override
    public boolean deckKey(KeyEvent event) {
        return keys.handle(event);
    }

    /** A button that comes in while the picker is closing was meant for what comes next. */
    private void press(Deck.Key key) {
        if (started) deck.press(key);
    }

    // Drawing

    @Override
    public void changed() {
        if (!started) return;
        layout.show();
        stage.show();
        if (controls != null) {
            controls.show();
            strips.want(controls.wanted());
        }
        main.removeCallbacks(playNow);
        if (deck.mode() == played) main.postDelayed(playNow, SETTLE_MS);
        else play();
        ticker.wake();
    }

    private void showPictures() {
        stage.show();
        if (controls != null) controls.showPictures();
        ticker.wake();
    }

    private void scrolled() {
        if (controls == null) return;
        strips.want(controls.wanted());
        ticker.wake();
    }

    @Override
    public boolean moves() {
        return stage.moves() || controls != null && controls.moves();
    }

    @Override
    public void onTick(long elapsedNs) {
        stage.tick(elapsedNs);
        if (controls != null) controls.tick(elapsedNs);
    }

    /** Starts what the full-size previews should show. Asking again for the same picture does nothing. */
    private void play() {
        played = deck.mode();
        Library.Item current = deck.current();
        if (deck.mode() == Deck.Mode.TRY_ON) {
            boolean lower = bottom == null && deck.target() == Assignments.Target.BOTTOM;
            play(topPreview, deck.tryOn(lower ? Assignments.DISPLAY_BOTTOM : Assignments.DISPLAY_TOP));
            if (bottomPreview != null) play(bottomPreview, deck.tryOn(Assignments.DISPLAY_BOTTOM));
        } else if (current == null) {
            topPreview.show(idle, deck.assigned().scale, 16);
        } else {
            play(topPreview, new Deck.Show(current, Fit.Crop.FIT, deck.assigned().scale));
        }
    }

    private void play(Preview preview, Deck.Show show) {
        boolean lkd = show.item() != null && show.item().kind == Library.Kind.LKD;
        preview.show(show, lkd ? deck.assigned().lkdFps : deck.assigned().otherFps);
    }

    private void refresh() {
        deck.update(Library.list(this), Assignments.read(prefs), ThorWallpaperService.displays());
        changed();
    }

    @Override
    public void say(String text, Deck.Tone tone) {
        main.removeCallbacks(hush);
        deck.say(text, tone);
        changed();
        if (!text.isEmpty() && tone != Deck.Tone.BUSY) main.postDelayed(hush, tone == Deck.Tone.PROBLEM ? PROBLEM_MS : NOTICE_MS);
    }

    // What the deck asks for

    @Override
    public void put(Assignments.Target target, Library.Item item) {
        Assignments.put(prefs, target, item.id);
        layout.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        refresh();
        String where = target == Assignments.Target.SPAN ? "both screens" : Deck.nameOf(target);
        say((deck.playsOn(target) ? "Now on " : "Saved for ") + where, Deck.Tone.DONE);
    }

    @Override
    public void clear(Assignments.Target target) {
        Assignments.assign(prefs, target, "");
        refresh();
        say(Deck.nameOf(target) + " cleared", Deck.Tone.DONE);
    }

    @Override
    public void delete(Library.Item item) {
        Assignments.State state = Assignments.read(prefs);
        if (item.id.equals(state.topId)) Assignments.assign(prefs, Assignments.Target.TOP, "");
        if (item.id.equals(state.bottomId)) Assignments.assign(prefs, Assignments.Target.BOTTOM, "");
        if (item.id.equals(state.spanId)) Assignments.assign(prefs, Assignments.Target.SPAN, "");
        Library.delete(this, item.id);
        refresh();
        say("Deleted " + item.name, Deck.Tone.DONE);
    }

    @Override
    public void setScale(Fit.Scale scale) {
        Assignments.setScale(prefs, scale);
        refresh();
    }

    @Override
    public void setLkdFps(int fps) {
        Assignments.setLkdFps(prefs, fps);
        refresh();
    }

    @Override
    public void setOtherFps(int fps) {
        Assignments.setOtherFps(prefs, fps);
        refresh();
    }

    @Override
    public void openFile() {
        pick(REQ_FILE, "*/*", false);
    }

    @Override
    public void openPictures() {
        pick(REQ_IMAGES, "image/*", true);
    }

    /** The form belongs to the picker, so opening it is not leaving. The deck stays up beside it. */
    @Override
    public void openLink() {
        startActivityForResult(new Intent(this, LinkActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION), REQ_LINK);
    }

    @Override
    public void closeLink() {
        finishActivity(REQ_LINK);
    }

    @Override
    public void openWallpaperSetting() {
        try {
            Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, ThorWallpaperService.class));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (Exception again) {
                say("Could not open the wallpaper chooser", Deck.Tone.PROBLEM);
            }
        }
    }

    @Override
    public void leave() {
        finish();
        rest();
    }

    // Import

    private void pick(int request, String type, boolean multiple) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(type);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (multiple) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, request);
        } catch (Exception e) {
            say("Could not open storage", Deck.Tone.PROBLEM);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_LINK) deck.linkClosed();
        if (result != RESULT_OK || data == null) {
            changed();
            return;
        }
        if (request == REQ_FILE && data.getData() != null) {
            Uri uri = data.getData();
            keep(uri, data);
            String name = queryName(uri);
            importWith(() -> Library.importUri(this, uri, name));
        } else if (request == REQ_IMAGES) {
            List<Uri> uris = urisOf(data);
            for (Uri uri : uris) keep(uri, data);
            importWith(() -> importPictures(uris));
        } else if (request == REQ_LINK) {
            String link = data.getStringExtra(LinkActivity.LINK);
            importWith(() -> Library.importUrl(this, link));
        }
    }

    private void importWith(Callable<Library.Item> work) {
        importing++;
        say("Importing", Deck.Tone.BUSY);
        io.execute(() -> {
            try {
                Library.Item item = work.call();
                runOnUiThread(() -> imported(item, "Added " + item.name, Deck.Tone.DONE));
            } catch (Exception e) {
                String text = e.getMessage();
                runOnUiThread(() -> imported(null, text == null || text.isEmpty() ? "Could not import that" : sentence(text), Deck.Tone.PROBLEM));
            }
        });
    }

    private void imported(Library.Item item, String text, Deck.Tone tone) {
        if (isDestroyed()) return;
        importing--;
        refresh();
        if (item != null) deck.focus(item.id);
        if (importing > 0 && item != null) changed();
        else say(text, tone);
    }

    private Library.Item importPictures(List<Uri> uris) throws Exception {
        List<Library.NamedStream> streams = new ArrayList<>();
        try {
            for (Uri uri : uris) {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new IllegalStateException("empty picture");
                streams.add(new Library.NamedStream(queryName(uri), in));
            }
            return Library.importImages(this, streams);
        } catch (Exception e) {
            for (Library.NamedStream stream : streams) {
                try {
                    stream.stream.close();
                } catch (Exception ignored) {
                    // already closed or failed
                }
            }
            throw e;
        }
    }

    private void keep(Uri uri, Intent data) {
        if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) return;
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // some providers only grant a temporary read
        }
    }

    private List<Uri> urisOf(Intent data) {
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
        return uris;
    }

    private String queryName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) {
            // fall through to the path
        }
        return uri.getLastPathSegment();
    }

    private static String sentence(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
