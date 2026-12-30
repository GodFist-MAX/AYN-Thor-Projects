package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Application;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import dev.thor.livewallpaper.ui.DeckView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowActivity;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.util.function.BooleanSupplier;

/** The picker as a whole, driven by buttons, on the Thor's two screens and on one. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PickerActivityTest {
    private static final int A = KeyEvent.KEYCODE_BUTTON_A;
    private static final int B = KeyEvent.KEYCODE_BUTTON_B;
    private static final int X = KeyEvent.KEYCODE_BUTTON_X;
    private static final int Y = KeyEvent.KEYCODE_BUTTON_Y;
    private static final int L1 = KeyEvent.KEYCODE_BUTTON_L1;
    private static final int R1 = KeyEvent.KEYCODE_BUTTON_R1;
    private static final int START = KeyEvent.KEYCODE_BUTTON_START;
    private static final int UP = KeyEvent.KEYCODE_DPAD_UP;
    private static final int DOWN = KeyEvent.KEYCODE_DPAD_DOWN;
    private static final int RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT;
    private static final String LAUNCH_DISPLAY = "android.activity.launchDisplayId"; // hidden in ActivityOptions

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private final Application app = RuntimeEnvironment.getApplication();
    private ActivityController<PickerActivity> picker;
    private ActivityController<DeckActivity> deck;
    private Bundle deckOptions;
    /** How Android treats the second window. */
    private boolean opensDecks = true;
    private boolean ignoresTheDisplay;

    @Before
    public void theThor() {
        Screens.top();
        Screens.addBottom();
    }

    @After
    public void close() {
        if (!picker.get().isDestroyed()) picker.pause().stop().destroy();
        if (deck != null) deck.pause().stop().destroy();
    }

    // Screens

    @Test
    public void theDeckOpensOnTheBottomScreen() {
        open();
        assertNotNull(bottomDeck());
        assertEquals(Assignments.DISPLAY_BOTTOM, deck.get().getDisplay().getDisplayId());
        assertEquals(1240, bottomDeck().getWidth());
        assertEquals(1080, bottomDeck().getHeight());
        assertNull("the top screen is all preview", topDeck());
    }

    @Test
    public void oneScreenHoldsEverything() {
        Screens.removeBottom();
        open();
        assertNull(bottomDeck());
        assertNotNull(topDeck());
        assertTrue(says("No wallpapers yet. Import one."));
    }

    @Test
    public void theDeckMovesWhenTheBottomScreenGoesAwayAndComesBack() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        press(RIGHT, R1);
        Screens.removeBottom();
        settle();
        assertNull(bottomDeck());
        assertNotNull(topDeck());
        assertTrue("the cursor stays", says("Preview: two, 64×16 · 3 frames · 16 fps"));
        assertTrue("and so does the target", says("Bottom, chosen: Empty"));
        Screens.addBottom();
        settle();
        assertNotNull(bottomDeck());
        assertNull(topDeck());
        assertTrue(says("Bottom, chosen: Empty"));
    }

    @Test
    public void theTopScreenTakesTheDeckIfTheBottomOneDoesNotOpen() {
        opensDecks = false;
        open();
        assertNull("it gets a moment", topDeck());
        settle(Duration.ofSeconds(4));
        assertNotNull(topDeck());
        opensDecks = true;
        settle();
        assertNotNull("better late than never", bottomDeck());
        assertNull(topDeck());
    }

    /** Android puts a window on the top screen when it cannot use the one it was asked for. */
    @Test
    public void aDeckOnTheWrongScreenGivesWay() {
        ignoresTheDisplay = true;
        open();
        assertNull(bottomDeck());
        settle(Duration.ofSeconds(4));
        assertNotNull(topDeck());
        press(X);
        assertTrue("and it works there", says("File. One .lkd, GIF, picture, MP4 or WebM"));
    }

    @Test
    public void openedFromTheBottomScreenThePickerMovesUp() {
        openOnTheBottomScreen();
        ShadowActivity.IntentForResult asked = shadowOf(picker.get()).getNextStartedActivityForResult();
        assertEquals(PickerActivity.class.getName(), className(asked.intent));
        assertEquals(Display.DEFAULT_DISPLAY, asked.options.getInt(LAUNCH_DISPLAY, -1));
    }

    /** Up there nobody would see that the picker is open. */
    @Test
    public void aDarkTopScreenLeavesThePickerOnTheBottomOne() {
        Screens.turnTop(false);
        openOnTheBottomScreen();
        assertNull(shadowOf(picker.get()).peekNextStartedActivityForResult());
        assertNotNull(topDeck());
        press(X);
        assertTrue(says("File. One .lkd, GIF, picture, MP4 or WebM"));
        Screens.turnTop(true);
        settle();
        assertNotNull("and now it moves", shadowOf(picker.get()).peekNextStartedActivityForResult());
    }

    /** Android restarts the picker when the wallpaper changes the system colors. */
    @Test
    public void aRestartKeepsTheCursorAndTheTarget() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        press(RIGHT, L1);
        picker.recreate();
        settle();
        assertNotNull(bottomDeck());
        assertTrue(says("Preview: two, 64×16 · 3 frames · 16 fps"));
        assertTrue(says("Span, chosen: Off"));
    }

    /** Closing the deck and opening another would show the home screen in between. */
    @Test
    public void aRestartKeepsTheWindowOnTheBottomScreen() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        DeckActivity window = deck.get();
        PickerActivity before = picker.get();
        picker.recreate();
        assertNotSame(before, picker.get());
        assertFalse(window.isFinishing());
        settle();
        assertSame(window, deck.get());
        press(RIGHT, A);
        assertFalse("the new picker answers its buttons", stored("slot0").isEmpty());
        assertTrue(says("Top, chosen: two"));
        press(B);
        assertNull("and closes it", bottomDeck());
    }

    /** Android restarts the window on the bottom screen as well. */
    @Test
    public void theDeckCanRestartOnItsOwn() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        press(RIGHT);
        deck.pause().stop().destroy();
        startDeck();
        settle(Duration.ofSeconds(4));
        assertNotNull(bottomDeck());
        assertNull(topDeck());
        press(A);
        assertTrue(says("Top, chosen: two"));
    }

    /** No timer, no decoding and no second window while the picker is not on screen. */
    @Test
    public void nothingRunsInTheBackground() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        settle(Duration.ofSeconds(3));
        assertTrue("it moves while it is open", nextTimer() > 0);
        picker.pause().stop();
        settle(Duration.ofSeconds(30));
        assertNull(bottomDeck());
        assertEquals(0, nextTimer());
        picker.get().onDisplayChanged(Assignments.DISPLAY_BOTTOM);
        settle();
        assertNull("a late event opens nothing", bottomDeck());
        picker.restart().start().resume();
        settle();
        assertNotNull(bottomDeck());
    }

    /** Sleep is not leaving. The bottom screen would wake up with the home screen on it. */
    @Test
    public void bothScreensSleepAndWakeTogether() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        press(RIGHT);
        DeckActivity window = deck.get();
        power(false);
        picker.pause().stop();
        deck.pause().stop();
        settle(Duration.ofSeconds(30));
        assertFalse(window.isFinishing());
        assertEquals("nothing runs in the dark", 0, nextTimer());
        power(true);
        deck.restart().start().resume();
        picker.restart().start().resume();
        settle(Duration.ofSeconds(4));
        assertSame(window, deck.get());
        assertNotNull(bottomDeck());
        assertNull(topDeck());
        assertTrue("it moves again", nextTimer() > 0);
        press(A);
        assertTrue(says("Top, chosen: two"));
    }

    @Test
    public void theBottomScreenMayWakeUpLater() {
        open();
        DeckActivity window = deck.get();
        power(false);
        Screens.turnBottom(false);
        picker.pause().stop();
        deck.pause().stop();
        power(true);
        picker.restart().start().resume();
        settle(Duration.ofSeconds(1));
        assertFalse(window.isFinishing());
        assertNull(topDeck());
        Screens.turnBottom(true);
        deck.restart().start().resume();
        settle(Duration.ofSeconds(4));
        assertSame(window, deck.get());
        assertNotNull(bottomDeck());
        assertNull(topDeck());
    }

    @Test
    public void aBottomScreenThatStaysDarkLosesTheDeck() {
        open();
        Screens.turnBottom(false);
        settle();
        assertNull("somebody turned it off", bottomDeck());
        assertNotNull(topDeck());
        Screens.turnBottom(true);
        settle();
        assertNotNull(bottomDeck());
        assertNull(topDeck());

        power(false);
        Screens.turnBottom(false);
        picker.pause().stop();
        deck.pause().stop();
        power(true);
        picker.restart().start().resume();
        settle(Duration.ofSeconds(4));
        assertNull("it did not wake up with the other one", bottomDeck());
        assertNotNull(topDeck());
    }

    /** Nothing would answer its buttons. */
    @Test
    public void aDeckThatIsUpWithoutThePickerCloses() {
        open();
        power(false);
        picker.pause().stop();
        settle(Duration.ofSeconds(4));
        assertNull("only the top screen went dark", bottomDeck());
        power(true);
        picker.restart().start().resume();
        settle();
        assertNotNull(bottomDeck());

        power(false);
        picker.pause().stop();
        deck.pause().stop();
        power(true);
        deck.restart().start().resume();
        settle(Duration.ofSeconds(4));
        assertNull("something else is on the top screen now", bottomDeck());
    }

    @Test
    public void aPickerThatEndsInTheDarkTakesTheDeckAlong() {
        open();
        power(false);
        picker.pause().stop();
        deck.pause().stop();
        picker.destroy();
        assertTrue(deck.get().isFinishing());
    }

    /** Android may need the memory. */
    @Test
    public void aDeckThatEndsInTheDarkOpensAgain() {
        open();
        power(false);
        picker.pause().stop();
        deck.pause().stop().destroy();
        deck = null;
        settle(Duration.ofSeconds(4));
        assertNull(topDeck());
        power(true);
        picker.restart().start().resume();
        settle();
        assertNotNull(bottomDeck());
        assertNull(topDeck());
    }

    @Test
    public void aDeckThatOpensAfterThePickerLeftClosesAgain() {
        opensDecks = false;
        open();
        press(B);
        assertTrue(picker.get().isFinishing());
        opensDecks = true;
        settle();
        assertNull(bottomDeck());
    }

    // Leaving

    /** Android can take seconds to stop an activity. Neither screen may wait for that. */
    @Test
    public void bClosesBothScreensAtOnce() throws Exception {
        add("one.lkd");
        open();
        press(B);
        assertTrue(picker.get().isFinishing());
        assertNull(bottomDeck());
        press(A);
        assertEquals("a late button does nothing", "", stored("slot0"));
    }

    @Test
    public void homeOnTheTopScreenClosesTheDeck() throws Exception {
        add("one.lkd");
        open();
        picker.userLeaving().pause();
        settle();
        assertNull(bottomDeck());
        assertEquals(0, nextTimer());
        // Back before Android got around to stopping it.
        picker.resume();
        settle();
        assertNotNull(bottomDeck());
        press(A);
        assertFalse(stored("slot0").isEmpty());
    }

    /** Android sends Home to the screen that was touched last. There it would only uncover what is under the deck. */
    @Test
    public void homeOnTheBottomScreenLeavesThePicker() throws Exception {
        add("one.lkd");
        open();
        deck.userLeaving();
        settle();
        assertNull(bottomDeck());
        assertEquals(0, nextTimer());
        assertFalse("it can come back", picker.get().isFinishing());
        picker.pause().stop().restart().start().resume();
        settle();
        assertNotNull(bottomDeck());
    }

    // The library

    @Test
    public void aFileFromStorageGoesOnTheBottomScreen() throws Exception {
        File file = folder.newFile("night_drive.lkd");
        Files.write(file.toPath(), Demo.lkd(64, 16, 3, Demo.plain(0x2040FF)));
        open();
        press(X, A);
        Intent asked = shadowOf(picker.get()).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.getAction());
        answer(asked, new Intent().setData(Uri.fromFile(file)));
        until(() -> says("Added night drive"));
        assertEquals("", stored("slot4"));

        press(R1, A);
        String id = Library.list(app).get(0).id;
        assertEquals(id, stored("slot4"));
        assertEquals("", stored("slot0"));
        assertTrue(says("Saved for Bottom"));
        assertTrue(says("Bottom, chosen: night drive"));

        press(R1, A);
        assertEquals(id, stored("span"));
        press(L1, L1, A);
        assertEquals("one screen takes the span down", "", stored("span"));
        assertEquals(id, stored("slot0"));
    }

    @Test
    public void aFileThatCannotBeUsedIsExplained() throws Exception {
        File file = folder.newFile("notes.txt");
        Files.write(file.toPath(), new byte[]{'h', 'e', 'l', 'l', 'o', ' ', 'y', 'o', 'u', ' ', 't', 'h', 'e', 'r', 'e'});
        open();
        press(X, A);
        answer(shadowOf(picker.get()).getNextStartedActivityForResult().intent, new Intent().setData(Uri.fromFile(file)));
        until(() -> says("That file is not an .lkd, gif, picture, or video"));
        settle(Duration.ofSeconds(20));
        assertTrue("the message goes away again", says("THOR LIVE WALLPAPERS"));
        assertEquals(0, Library.list(app).size());
    }

    @Test
    public void onlyHttpsLinksAreImported() {
        open();
        press(X, DOWN, DOWN, A);
        Intent asked = shadowOf(picker.get()).getNextStartedActivityForResult().intent;
        assertEquals(LinkActivity.class.getName(), asked.getComponent().getClassName());
        assertTrue("the deck stays up beside the form", (asked.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
        answer(asked, new Intent().putExtra(LinkActivity.LINK, "http://example.com/wave.lkd"));
        until(() -> says("Use an https link"));
    }

    @Test
    public void aDeletedWallpaperComesOffTheScreens() throws Exception {
        add("one.lkd", "two.lkd");
        open();
        press(A);
        assertEquals(Library.list(app).get(0).id, stored("slot0"));
        press(START, UP, DOWN, DOWN, DOWN, DOWN, DOWN, A, DOWN, A);
        assertTrue(says("Deleted one"));
        assertEquals("", stored("slot0"));
        assertEquals(1, Library.list(app).size());
        assertTrue(says("Top, chosen: Empty"));
    }

    // Buttons

    @Test
    public void theMenuChangesTheScale() throws Exception {
        add("one.lkd");
        open();
        press(START, DOWN);
        assertTrue(says("Scale. Shows all of the picture. Stretch to fill"));
        press(RIGHT);
        assertTrue(says("Scale. Keeps its shape, trims edges. Crop/zoom to fill"));
        assertEquals("crop", stored("scale"));
        press(A);
        assertTrue(says("Scale. Shows all of the picture. Stretch to fill"));
        assertEquals("stretch", stored("scale"));
    }

    /** There are two scales, so a tap anywhere on that row switches. A speed goes the way of the arrow. */
    @Test
    public void theMenuWorksByTouch() throws Exception {
        add("one.lkd");
        open();
        press(START);
        for (float across : new float[]{0.05f, 0.5f, 0.6f, 0.93f}) {
            tap("Scale. Shows all of the picture. Stretch to fill", across);
            assertEquals("at " + across, "crop", stored("scale"));
            tap("Scale. Keeps its shape, trims edges. Crop/zoom to fill", across);
            assertEquals("at " + across, "stretch", stored("scale"));
        }
        tap(".lkd speed. 16 unless you change it. 16 fps", 0.7f);
        tap(".lkd speed. 16 unless you change it. 12 fps", 0.93f);
        tap(".lkd speed. 16 unless you change it. 16 fps", 0.05f);
        assertTrue(says(".lkd speed. 16 unless you change it. 24 fps"));
    }

    @Test
    public void tryingOnFillsBothScreensUntilB() throws Exception {
        add("one.lkd");
        open();
        press(Y);
        assertEquals(View.VISIBLE, bottomDeck().surface().getVisibility());
        press(B);
        assertEquals(View.GONE, bottomDeck().surface().getVisibility());
        assertFalse(picker.get().isFinishing());
        press(B);
        assertTrue(picker.get().isFinishing());
    }

    @Test
    public void theLiveChipOpensAndroidsPreviewOfThisWallpaper() {
        open();
        press(UP, UP, A);
        Intent asked = shadowOf(picker.get()).getNextStartedActivity();
        assertEquals(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER, asked.getAction());
    }

    private void open() {
        picker = Robolectric.buildActivity(PickerActivity.class).setup();
        settle();
    }

    private void openOnTheBottomScreen() {
        Bundle there = ActivityOptions.makeBasic().setLaunchDisplayId(Assignments.DISPLAY_BOTTOM).toBundle();
        picker = Robolectric.buildActivity(PickerActivity.class, null, there).setup();
        settle();
    }

    private void power(boolean on) {
        shadowOf(app.getSystemService(PowerManager.class)).turnScreenOn(on);
    }

    /** Presses buttons, on the top and the bottom screen in turn. It must not matter which has the focus. */
    private void press(int... buttons) {
        boolean lower = false;
        for (int button : buttons) {
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                KeyEvent event = new KeyEvent(action, button);
                if (lower && bottomDeck() != null) deck.get().dispatchKeyEvent(event);
                else picker.get().dispatchKeyEvent(event);
            }
            lower = !lower;
            settle();
        }
    }

    /** Touches the bottom screen where a view says this, this far across the view. */
    private void tap(String text, float across) {
        View view = find(deck.get().getWindow().getDecorView(), text);
        assertNotNull(text, view);
        int[] corner = new int[2];
        view.getLocationInWindow(corner);
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(now, now, action,
                    corner[0] + across * view.getWidth(), corner[1] + view.getHeight() / 2f, 0);
            deck.get().dispatchTouchEvent(event);
            event.recycle();
        }
        settle();
    }

    private void answer(Intent asked, Intent data) {
        shadowOf(picker.get()).receiveResult(asked, Activity.RESULT_OK, data);
    }

    private void add(String... names) throws Exception {
        for (String name : names) {
            File file = folder.newFile(name);
            Files.write(file.toPath(), Demo.lkd(64, 16, 3, (x, y, frame) -> 0x103050 * (frame + 1)));
            Library.importUri(app, Uri.fromFile(file), name);
        }
    }

    private String stored(String key) {
        return app.getSharedPreferences(Assignments.PREFS, Context.MODE_PRIVATE).getString(key, "");
    }

    /** The deck on the bottom screen, or null. */
    private DeckView bottomDeck() {
        return deck == null ? null : (DeckView) find(deck.get().getWindow().getDecorView(), null);
    }

    /** The deck in the picker's own window, or null. */
    private DeckView topDeck() {
        return (DeckView) find(picker.get().getWindow().getDecorView(), null);
    }

    /** True if something on either screen says this to a screen reader, which is what it shows. */
    private boolean says(String text) {
        return find(picker.get().getWindow().getDecorView(), text) != null
                || deck != null && find(deck.get().getWindow().getDecorView(), text) != null;
    }

    private static long nextTimer() {
        return shadowOf(Looper.getMainLooper()).getNextScheduledTaskTime().toMillis();
    }

    /** @param text a description to look for, or null for the deck itself */
    private static View find(View view, String text) {
        if (text == null ? view instanceof DeckView : view.isShown() && text.contentEquals(description(view))) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static CharSequence description(View view) {
        return view.getContentDescription() == null ? "" : view.getContentDescription();
    }

    private void settle() {
        settle(Duration.ofMillis(200));
    }

    /** Lets time pass, and does what Android does with the second window: open it, or take it away. */
    private void settle(Duration time) {
        shadowOf(Looper.getMainLooper()).idleFor(time);
        if (deck != null && deck.get().isFinishing()) {
            deck.pause().stop().destroy();
            deck = null;
        }
        ShadowActivity asked = shadowOf(picker.get());
        ShadowActivity.IntentForResult next = asked.peekNextStartedActivityForResult();
        if (!opensDecks || next == null || !DeckActivity.class.getName().equals(className(next.intent))) return;
        asked.getNextStartedActivityForResult();
        if (deck == null) {
            deckOptions = next.options;
            if (ignoresTheDisplay) deckOptions.putInt(LAUNCH_DISPLAY, Display.DEFAULT_DISPLAY);
            startDeck();
        } else {
            deck.pause().newIntent(next.intent).resume();
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void startDeck() {
        deck = Robolectric.buildActivity(DeckActivity.class, null, deckOptions).create();
        if (deck.get().isFinishing()) {
            deck.destroy();
            deck = null;
        } else {
            deck.start().postCreate(null).resume().visible();
        }
    }

    private static String className(Intent intent) {
        return intent.getComponent() == null ? "" : intent.getComponent().getClassName();
    }

    /** Imports run on their own thread. */
    private static void until(BooleanSupplier done) {
        for (int i = 0; i < 500; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            if (done.getAsBoolean()) return;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("it did not happen");
    }
}
