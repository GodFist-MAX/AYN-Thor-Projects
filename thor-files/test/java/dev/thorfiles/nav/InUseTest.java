package dev.thorfiles.nav;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

/** The tool bar lies below the lower pane, and has to do something with the files that are marked in the upper one. */
public final class InUseTest {
    private static final String UPPER = "upper", LOWER = "lower", AROUND = null;
    private static final boolean TOUCH = false, RING = true;

    private String now = UPPER;

    private void focus(String in, boolean ring) {
        now = InUse.after(now, in, ring);
    }

    @Test
    public void aTouchOnTheToolBarIsForTheUpperPane() {
        // The touch brings the lower display into use. What had the focus there is still the list of the lower pane.
        focus(LOWER, TOUCH);
        Check.same(UPPER, now, "the finger is down");
        focus(AROUND, TOUCH);
        Check.same(UPPER, now, "the button has the focus");
        // A button that can't be used doesn't take the focus.
        focus(LOWER, TOUCH);
        Check.same(UPPER, now, "the next touch");
    }

    @Test
    public void theRingInTheToolBarIsForTheUpperPane() {
        focus(UPPER, RING);
        focus(AROUND, RING);
        Check.same(UPPER, now, "L3 leads to the bar");
    }

    @Test
    public void theRingTakesItsPaneIntoUse() {
        focus(AROUND, RING);
        focus(LOWER, RING);
        Check.same(LOWER, now, "up, from the bar into the lower pane");
        focus(AROUND, RING);
        Check.same(LOWER, now, "back in the bar");
        focus(UPPER, TOUCH);
        Check.same(LOWER, now, "a touch beside the upper pane");
    }
}
