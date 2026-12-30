package dev.crossbeat.music;

/** Which item the d-pad picks. The numbers are left, top, right, and bottom. */
final class NavTest extends Test {
    private static final int[] PLAY = {840, 910, 970, 1040}, NEXT = {1000, 940, 1070, 1010}, SEEK = {150, 850, 1090, 890},
            TAB = {270, 20, 400, 84}, CHIP = {28, 112, 172, 184};

    private static long far(int[] from, int[] to, int dir) {
        return Nav.distance(from[0], from[1], from[2], from[3], to[0], to[1], to[2], to[3], dir, false);
    }

    /** The same for an item outside of the tab with the highlight. */
    private static long out(int[] from, int[] to, int dir) {
        return Nav.distance(from[0], from[1], from[2], from[3], to[0], to[1], to[2], to[3], dir, true);
    }

    private static final long NEVER = Long.MAX_VALUE;

    void onlyWhatIsOnThatSide() {
        yes(far(PLAY, NEXT, Nav.RIGHT) < NEVER);
        eq(NEVER, far(PLAY, NEXT, Nav.LEFT));
        eq(NEVER, far(NEXT, PLAY, Nav.RIGHT));
        yes(far(PLAY, SEEK, Nav.UP) < NEVER);
        eq(NEVER, far(PLAY, SEEK, Nav.DOWN));
        // Beside each other: neither is above the other.
        int[] left = {0, 0, 100, 80}, right = {120, 0, 220, 80};
        eq(NEVER, far(left, right, Nav.UP));
        eq(NEVER, far(left, right, Nav.DOWN));
    }

    void theCloserOneWins() {
        int[] near = {100, 200, 300, 260}, farther = {100, 300, 300, 360}, from = {100, 100, 300, 160};
        yes(far(from, near, Nav.DOWN) < far(from, farther, Nav.DOWN));
    }

    void leftAndRightStayNearTheLine() {
        int[] repeat = {1100, 930, 1188, 1018}, search = {1136, 14, 1212, 90};
        eq(NEVER, far(repeat, search, Nav.RIGHT));
        yes(far(repeat, search, Nav.UP) < NEVER);
        // A row in the queue, and a button in the page beside it that's a little higher.
        int[] row = {772, 700, 1196, 792}, button = {160, 517, 600, 601};
        yes(far(row, button, Nav.LEFT) < NEVER);
    }

    void whatIsAboveIsNotToTheSide() {
        int[] clear = {1071, 137, 1192, 203}, search = {1136, 14, 1212, 90}, list = {772, 224, 1196, 792}, line = {28, 160, 732, 286};
        eq(NEVER, far(clear, search, Nav.RIGHT));
        eq(NEVER, far(clear, list, Nav.LEFT));
        yes(far(clear, line, Nav.LEFT) < NEVER);
        yes(far(clear, list, Nav.DOWN) < NEVER);
        // A taller button in the same row isn't above its neighbor.
        eq(NEVER, far(new int[]{628, 930, 716, 1018}, new int[]{844, 900, 972, 1028}, Nav.UP));
    }

    void straightOnBeatsSideways() {
        // Down from a tab: the page under it, and not a button next to it that begins a little higher.
        int[] page = {28, 200, 700, 800}, aside = {900, 120, 1000, 180};
        yes(far(TAB, page, Nav.DOWN) < far(TAB, aside, Nav.DOWN));
    }

    void downGoesThroughTheWholeTabFirst() {
        // The first start: Songs, the button that lets the app see the music, and the bar under the tab.
        int[] songs = {28, 114, 168, 182}, allow = {306, 609, 454, 693}, bar = {34, 844, 1206, 908};
        yes(far(songs, bar, Nav.DOWN) < far(songs, allow, Nav.DOWN));
        yes(far(songs, allow, Nav.DOWN) < out(songs, bar, Nav.DOWN));
        // Nothing else is under the button, so the bar is next, and up from there leads back.
        yes(out(allow, bar, Nav.DOWN) < NEVER);
        yes(far(bar, allow, Nav.UP) < NEVER);
        // What is above is never under it, and only down cares about the tab.
        eq(NEVER, out(allow, songs, Nav.DOWN));
        eq(far(allow, TAB, Nav.UP), out(allow, TAB, Nav.UP));
    }

    void overlappingItemsStillCount() {
        // A round button that reaches a little into the bar above it.
        int[] bar = {150, 850, 1090, 922};
        yes(far(PLAY, bar, Nav.UP) < NEVER);
        eq(NEVER, far(PLAY, bar, Nav.DOWN));
    }

    private static long apart(int[] a, int[] b) {
        return Nav.apart(a[0], a[1], a[2], a[3], b[0], b[1], b[2], b[3]);
    }

    void aLostHighlightStaysNearItsPlace() {
        // The same button in a new text, and one that moved down a little.
        eq(0L, apart(CHIP, CHIP));
        int[] button = {200, 500, 560, 584}, lower = {200, 540, 560, 624}, under = {130, 610, 630, 694}, search = {1136, 14, 1212, 90};
        yes(apart(button, lower) < apart(button, under));
        yes(apart(button, under) < apart(button, CHIP));
        yes(apart(button, CHIP) < apart(button, search));
        // A wide row right under it is nearer than a small button farther away, though its middle isn't.
        int[] row = {560, 600, 2000, 690}, small = {200, 800, 300, 860};
        yes(apart(button, row) < apart(button, small));
    }

    void somethingInTheWayOnlyCountsFromTheMiddle() {
        // The chip is wider than the tab above it and stands more to the left, and can still be reached.
        yes(far(TAB, CHIP, Nav.DOWN) < NEVER);
        yes(far(CHIP, TAB, Nav.UP) < NEVER);
    }
}
