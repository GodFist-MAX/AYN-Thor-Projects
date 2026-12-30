package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Demo;
import dev.thor.livewallpaper.Library;
import dev.thor.livewallpaper.ui.Deck.Action;
import dev.thor.livewallpaper.ui.Deck.Key;
import dev.thor.livewallpaper.ui.Deck.Mode;
import dev.thor.livewallpaper.ui.Deck.Row;
import dev.thor.livewallpaper.ui.Deck.Zone;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class DeckTest {
    private static final int TOP = Assignments.DISPLAY_TOP;
    private static final int BOTTOM = Assignments.DISPLAY_BOTTOM;

    private final Asked asked = new Asked();

    /** Seven wallpapers, a to g, in rows of three. */
    private Deck deck(String top, String bottom, String span) {
        Deck deck = new Deck(asked, Demo.state("", "", ""));
        deck.update(items("a", "b", "c", "d", "e", "f", "g"), Demo.state(top, bottom, span), Set.of());
        return deck;
    }

    private static List<Library.Item> items(String... ids) {
        List<Library.Item> out = new ArrayList<>();
        for (String id : ids) out.add(Demo.item(id));
        return out;
    }

    private static void press(Deck deck, Key... keys) {
        for (Key key : keys) deck.press(key);
    }

    // D-pad

    @Test
    public void theDPadWalksTheLibrary() {
        Deck deck = deck("", "", "");
        assertEquals(Zone.GRID, deck.zone());
        assertEquals("a", deck.current().id);
        press(deck, Key.LEFT);
        assertEquals("a", deck.current().id);
        press(deck, Key.RIGHT, Key.DOWN);
        assertEquals("e", deck.current().id);
        press(deck, Key.RIGHT, Key.RIGHT);
        assertEquals("right at the end of a row goes on to the next", "g", deck.current().id);
        press(deck, Key.RIGHT);
        assertEquals("g", deck.current().id);
        press(deck, Key.UP);
        assertEquals("d", deck.current().id);
    }

    @Test
    public void aShortLastRowCanBeReachedFromEveryColumn() {
        Deck deck = deck("", "", "");
        press(deck, Key.RIGHT, Key.RIGHT, Key.DOWN, Key.DOWN);
        assertEquals("g", deck.current().id);
        assertEquals(Zone.GRID, deck.zone());
    }

    @Test
    public void theDPadReachesEveryPartOfTheDeck() {
        Deck deck = deck("", "", "");
        press(deck, Key.UP);
        assertEquals(Zone.SCREENS, deck.zone());
        press(deck, Key.UP);
        assertEquals(Zone.STATUS, deck.zone());
        press(deck, Key.UP, Key.LEFT, Key.RIGHT);
        assertEquals(Zone.STATUS, deck.zone());
        press(deck, Key.DOWN, Key.DOWN);
        assertEquals(Zone.GRID, deck.zone());
        press(deck, Key.DOWN, Key.DOWN, Key.DOWN);
        assertEquals(Zone.DOCK, deck.zone());
        assertEquals(Action.PUT, deck.dock());
        press(deck, Key.LEFT);
        assertEquals(Action.PUT, deck.dock());
        press(deck, Key.RIGHT, Key.RIGHT, Key.RIGHT, Key.RIGHT);
        assertEquals(Action.MENU, deck.dock());
        press(deck, Key.UP);
        assertEquals(Zone.GRID, deck.zone());
        assertEquals("the library remembers where it was", "g", deck.current().id);
    }

    @Test
    public void theDPadPicksAScreen() {
        Deck deck = deck("", "", "");
        press(deck, Key.UP, Key.RIGHT);
        assertEquals(Target.BOTTOM, deck.target());
        press(deck, Key.RIGHT, Key.RIGHT);
        assertEquals(Target.SPAN, deck.target());
        press(deck, Key.LEFT);
        assertEquals(Target.BOTTOM, deck.target());
        press(deck, Key.A);
        assertEquals(Zone.GRID, deck.zone());
        assertEquals("A only picks the screen here", List.of(), asked.take());
    }

    // Buttons

    @Test
    public void theShoulderButtonsGoAroundTheScreens() {
        Deck deck = deck("", "", "");
        press(deck, Key.R1);
        assertEquals(Target.BOTTOM, deck.target());
        press(deck, Key.R1, Key.R1);
        assertEquals(Target.TOP, deck.target());
        press(deck, Key.L1);
        assertEquals(Target.SPAN, deck.target());
        press(deck, Key.Y, Key.L1);
        assertEquals("also while trying one on", Target.BOTTOM, deck.target());
        assertEquals(Mode.TRY_ON, deck.mode());
        assertEquals(Zone.GRID, deck.zone());
    }

    @Test
    public void aPutsTheWallpaperOnTheChosenScreen() {
        Deck deck = deck("", "", "");
        press(deck, Key.RIGHT, Key.A);
        assertEquals(List.of("put b on TOP"), asked.take());
        press(deck, Key.R1, Key.A);
        assertEquals(List.of("put b on BOTTOM"), asked.take());
        press(deck, Key.R1, Key.A);
        assertEquals(List.of("put b on SPAN"), asked.take());
    }

    /** The dock shows an A on its first button only while that is what A does. */
    @Test
    public void aPutsOnlyFromTheLibraryAndFromItsButton() {
        Deck deck = deck("", "", "");
        assertTrue(deck.aPuts());
        press(deck, Key.UP);
        assertFalse("it chooses a screen", deck.aPuts());
        press(deck, Key.UP);
        assertFalse("it opens the wallpaper setting", deck.aPuts());
        press(deck, Key.B, Key.DOWN, Key.DOWN, Key.DOWN);
        assertTrue(deck.aPuts());
        press(deck, Key.A);
        assertEquals(List.of("put g on TOP"), asked.take());
        press(deck, Key.RIGHT);
        assertFalse("it presses the next button", deck.aPuts());
        assertFalse("it opens Import", new Deck(asked, Demo.state("", "", "")).aPuts());
    }

    @Test
    public void aSaysSoWhenItIsAlreadyThere() {
        Deck deck = deck("a", "", "");
        press(deck, Key.A);
        assertEquals(List.of("DONE: Already on Top"), asked.take());
    }

    /** The span covers the top screen, so its own wallpaper is not showing and can be put back. */
    @Test
    public void aTakesAScreenBackFromASpan() {
        Deck deck = deck("a", "", "b");
        deck.focus("a");
        press(deck, Key.A);
        assertEquals(List.of("put a on TOP"), asked.take());
    }

    @Test
    public void yTriesOnAndThenApplies() {
        Deck deck = deck("", "", "");
        press(deck, Key.Y);
        assertEquals(Mode.TRY_ON, deck.mode());
        assertEquals(List.of(), asked.take());
        press(deck, Key.RIGHT, Key.Y);
        assertEquals(Mode.BROWSE, deck.mode());
        assertEquals(List.of("put b on TOP"), asked.take());
        press(deck, Key.Y, Key.A);
        assertEquals(List.of("put b on TOP"), asked.take());
    }

    @Test
    public void bGoesBackOneStepAtATime() {
        Deck deck = deck("", "", "");
        press(deck, Key.Y, Key.B);
        assertEquals(Mode.BROWSE, deck.mode());
        press(deck, Key.UP, Key.UP, Key.B);
        assertEquals(Zone.GRID, deck.zone());
        assertEquals(List.of(), asked.take());
        press(deck, Key.B);
        assertEquals(List.of("leave"), asked.take());
    }

    @Test
    public void theLiveChipOpensAndroidsWallpaperSetting() {
        Deck deck = deck("", "", "");
        press(deck, Key.UP, Key.UP, Key.A);
        assertEquals(List.of("wallpaper setting"), asked.take());
    }

    // Sheets

    @Test
    public void xOpensAndClosesImport() {
        Deck deck = deck("", "", "");
        press(deck, Key.X);
        assertEquals(List.of(Row.FILE, Row.PICTURES, Row.LINK), deck.rows());
        press(deck, Key.R1, Key.START, Key.Y);
        assertEquals(Mode.IMPORT, deck.mode());
        assertEquals(Target.TOP, deck.target());
        press(deck, Key.X);
        assertEquals(Mode.BROWSE, deck.mode());
        press(deck, Key.X, Key.A, Key.X, Key.DOWN, Key.A);
        assertEquals(List.of("file", "pictures"), asked.take());
        assertEquals(Mode.BROWSE, deck.mode());
    }

    @Test
    public void theLinkFormCanBeCancelledFromTheOtherScreen() {
        Deck deck = deck("", "", "");
        press(deck, Key.X, Key.DOWN, Key.DOWN, Key.DOWN, Key.A);
        assertEquals(Mode.LINK, deck.mode());
        press(deck, Key.DOWN, Key.X, Key.Y);
        assertEquals(List.of("link"), asked.take());
        press(deck, Key.B);
        assertEquals(List.of("close link"), asked.take());
        assertEquals(Mode.BROWSE, deck.mode());
        press(deck, Key.X, Key.DOWN, Key.DOWN, Key.A);
        deck.linkClosed();
        assertEquals(Mode.BROWSE, deck.mode());
    }

    @Test
    public void theMenuOffersOnlyWhatApplies() {
        Deck deck = deck("", "b", "");
        press(deck, Key.START);
        assertEquals(List.of(Row.LIVE, Row.SCALE, Row.LKD_FPS, Row.OTHER_FPS, Row.DELETE), deck.rows());
        press(deck, Key.START, Key.R1, Key.START);
        assertEquals(List.of(Row.LIVE, Row.CLEAR, Row.SCALE, Row.LKD_FPS, Row.OTHER_FPS, Row.DELETE), deck.rows());
        press(deck, Key.DOWN, Key.A);
        assertEquals(List.of("clear BOTTOM"), asked.take());
    }

    /** Clearing the top screen under a span would change nothing you can see. */
    @Test
    public void clearTakesTheSpanDownFirst() {
        Deck deck = deck("a", "b", "c");
        press(deck, Key.START, Key.DOWN, Key.A);
        assertEquals(List.of("clear SPAN"), asked.take());
    }

    /** Holding a direction must not switch back and forth. */
    @Test
    public void leftStretchesRightCropsAndASwitches() {
        Deck deck = deck("", "", "");
        press(deck, Key.START, Key.DOWN, Key.LEFT);
        assertEquals("it stretches already", List.of(), asked.take());
        press(deck, Key.RIGHT, Key.A);
        assertEquals(List.of("scale CROP", "scale CROP"), asked.take());
        deck.update(deck.items(), Demo.state("", "", "", Fit.Scale.CROP), Set.of());
        press(deck, Key.RIGHT);
        assertEquals("and now it crops already", List.of(), asked.take());
        press(deck, Key.LEFT, Key.A);
        assertEquals(List.of("scale STRETCH", "scale STRETCH"), asked.take());
        assertEquals(Mode.MENU, deck.mode());
    }

    @Test
    public void leftAndRightChangeTheSpeed() {
        Deck deck = deck("", "", "");
        press(deck, Key.START, Key.DOWN, Key.DOWN, Key.RIGHT, Key.LEFT, Key.A);
        assertEquals(List.of("lkd 24", "lkd 12", "lkd 24"), asked.take());
        press(deck, Key.DOWN, Key.LEFT, Key.RIGHT);
        assertEquals("30 is the lowest", List.of("other 60"), asked.take());
        assertEquals(Mode.MENU, deck.mode());
    }

    @Test
    public void deletingAsksFirst() {
        Deck deck = deck("", "", "");
        press(deck, Key.START, Key.DOWN, Key.DOWN, Key.DOWN, Key.DOWN, Key.A);
        assertEquals(Mode.DELETE, deck.mode());
        press(deck, Key.A);
        assertEquals("the first choice is to keep it", Mode.MENU, deck.mode());
        assertEquals(Row.DELETE, deck.rows().get(deck.row()));
        assertEquals(List.of(), asked.take());
        press(deck, Key.A, Key.DOWN, Key.A);
        assertEquals(List.of("delete a"), asked.take());
        assertEquals(Mode.BROWSE, deck.mode());
    }

    // Empty library

    @Test
    public void anEmptyLibraryStartsAtImport() {
        Deck deck = new Deck(asked, Demo.state("", "", ""));
        assertNull(deck.current());
        assertEquals(Zone.DOCK, deck.zone());
        assertEquals(Action.IMPORT, deck.dock());
        press(deck, Key.Y);
        assertEquals(Mode.BROWSE, deck.mode());
        assertEquals(List.of("PROBLEM: Import a wallpaper first"), asked.take());
        press(deck, Key.UP);
        assertEquals("there is no library to stop at", Zone.SCREENS, deck.zone());
        press(deck, Key.B);
        assertEquals(Zone.DOCK, deck.zone());
        press(deck, Key.A);
        assertEquals(Mode.IMPORT, deck.mode());
        press(deck, Key.B, Key.START);
        assertFalse(deck.rows().contains(Row.DELETE));
    }

    @Test
    public void theFirstImportMovesTheCursorToTheLibrary() {
        Deck deck = new Deck(asked, Demo.state("", "", ""));
        deck.update(items("a"), Demo.state("", "", ""), Set.of());
        assertEquals(Zone.GRID, deck.zone());
        assertEquals("a", deck.current().id);
        deck.update(List.of(), Demo.state("", "", ""), Set.of());
        assertEquals(Zone.DOCK, deck.zone());
        assertEquals(Action.IMPORT, deck.dock());
    }

    @Test
    public void openingStartsAtTheWallpaperOnTheTopScreen() {
        assertEquals("d", deck("d", "b", "").current().id);
        assertEquals("e", deck("d", "b", "e").current().id);
        assertEquals("a", deck("gone", "", "").current().id);
    }

    @Test
    public void theCursorStaysOnItsWallpaperWhenTheLibraryChanges() {
        Deck deck = deck("", "", "");
        deck.focus("c");
        deck.update(items("0", "a", "b", "c", "d"), Demo.state("", "", ""), Set.of());
        assertEquals("c", deck.current().id);
        deck.update(items("0", "a"), Demo.state("", "", ""), Set.of());
        assertEquals("a", deck.current().id);
        deck.focus("gone");
        assertEquals("a", deck.current().id);
    }

    // Touch

    @Test
    public void aSecondTapTriesItOn() {
        Deck deck = deck("", "", "");
        deck.tapItem(4);
        assertEquals("e", deck.current().id);
        assertEquals(Mode.BROWSE, deck.mode());
        deck.tapItem(5);
        assertEquals(Mode.BROWSE, deck.mode());
        deck.tapItem(5);
        assertEquals(Mode.TRY_ON, deck.mode());
        deck.tapPreview();
        assertEquals(Mode.BROWSE, deck.mode());
    }

    @Test
    public void aButtonInBetweenStartsTheTapsOver() {
        Deck deck = deck("", "", "");
        deck.tapItem(4);
        press(deck, Key.R1);
        deck.tapItem(4);
        assertEquals(Mode.BROWSE, deck.mode());
    }

    @Test
    public void everythingCanBeTapped() {
        Deck deck = deck("", "", "");
        deck.tapTarget(Target.SPAN);
        assertEquals(Target.SPAN, deck.target());
        deck.tapDock(Action.PUT);
        assertEquals(List.of("put a on SPAN"), asked.take());
        deck.tapLive();
        assertEquals(List.of("wallpaper setting"), asked.take());
        deck.tapDock(Action.MENU);
        deck.tapStep(Row.LKD_FPS, 1);
        assertEquals(List.of("lkd 24"), asked.take());
        deck.tapRow(Row.DELETE);
        deck.tapRow(Row.CONFIRM_DELETE);
        assertEquals(List.of("delete a"), asked.take());
    }

    /** A sheet covers the deck. A touch that still reaches the deck must not do anything. */
    @Test
    public void theDeckIsOutOfReachUnderASheet() {
        Deck deck = deck("", "", "");
        press(deck, Key.START);
        deck.tapItem(3);
        deck.tapItem(3);
        deck.tapTarget(Target.SPAN);
        deck.tapDock(Action.PUT);
        deck.tapLive();
        deck.tapPreview();
        deck.tapRow(Row.FILE);
        assertEquals(Mode.MENU, deck.mode());
        assertEquals("a", deck.current().id);
        assertEquals(Target.TOP, deck.target());
        assertEquals(List.of(), asked.take());
    }

    // What is on the screens

    @Test
    public void eachScreenShowsItsOwnWallpaper() {
        Deck deck = deck("a", "b", "");
        assertEquals("a", deck.on(TOP).item().id);
        assertEquals("b", deck.on(BOTTOM).item().id);
        assertEquals(Fit.Crop.FIT, deck.on(BOTTOM).crop());
        assertEquals(List.of(Target.TOP), deck.placesOf(deck.items().get(0)));
        assertEquals(List.of(Target.BOTTOM), deck.placesOf(deck.items().get(1)));
        assertEquals(List.of(), deck.placesOf(deck.items().get(2)));
        assertEquals(List.of(Target.TOP, Target.BOTTOM), deck("c", "c", "").placesOf(deck.items().get(2)));
    }

    @Test
    public void aSpanShowsOnBothScreens() {
        Deck deck = deck("a", "b", "c");
        assertEquals("c", deck.on(TOP).item().id);
        assertEquals("c", deck.on(BOTTOM).item().id);
        assertEquals(Fit.Crop.SPAN_TOP, deck.on(TOP).crop());
        assertEquals(Fit.Crop.SPAN_BOTTOM, deck.on(BOTTOM).crop());
        assertEquals(List.of(Target.SPAN), deck.placesOf(deck.items().get(2)));
        assertEquals("the span covers it", List.of(), deck.placesOf(deck.items().get(0)));
    }

    /** What you try on is what you get when you apply it. */
    @Test
    public void aTryOnShowsBothScreensAsTheyWouldBe() {
        Deck deck = deck("a", "b", "c");
        deck.focus("d");
        deck.aim(Target.TOP);
        assertEquals("d", deck.tryOn(TOP).item().id);
        assertEquals("b", deck.tryOn(BOTTOM).item().id);
        assertEquals(Fit.Crop.FIT, deck.tryOn(TOP).crop());
        deck.aim(Target.SPAN);
        assertEquals("d", deck.tryOn(BOTTOM).item().id);
        assertEquals(Fit.Crop.SPAN_BOTTOM, deck.tryOn(BOTTOM).crop());
        assertEquals("nothing changed yet", "c", deck.on(TOP).item().id);
    }

    @Test
    public void everyScreenShowsTheScaleThatIsSet() {
        for (Fit.Scale scale : new Fit.Scale[]{Fit.Scale.STRETCH, Fit.Scale.CROP}) {
            Deck deck = new Deck(asked, Demo.state("", "", ""));
            deck.update(items("a", "b"), Demo.state("a", "b", "", scale), Set.of());
            for (int display : new int[]{TOP, BOTTOM}) {
                assertEquals(scale, deck.on(display).scale());
                assertEquals("also while trying one on", scale, deck.tryOn(display).scale());
            }
        }
    }

    @Test
    public void aMissingFileIsAnEmptyScreen() {
        Deck deck = deck("gone", "", "");
        assertNull(deck.on(TOP).item());
        assertNull(deck.on(BOTTOM).item());
    }

    @Test
    public void liveFollowsTheDisplaysAndroidDrawsOn() {
        Deck deck = deck("a", "", "");
        assertFalse(deck.live());
        deck.update(deck.items(), Demo.state("a", "", ""), Set.of(TOP));
        assertTrue(deck.live());
        assertTrue(deck.playsOn(TOP));
        assertFalse(deck.playsOn(BOTTOM));
        assertTrue(deck.playsOn(Target.TOP));
        assertFalse(deck.playsOn(Target.BOTTOM));
        assertFalse("a span needs both", deck.playsOn(Target.SPAN));
        deck.update(deck.items(), Demo.state("a", "", ""), Set.of(TOP, BOTTOM));
        for (Target target : Target.values()) assertTrue(deck.playsOn(target));
    }
}
