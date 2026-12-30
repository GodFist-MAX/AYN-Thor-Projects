package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import dev.thor.livewallpaper.Assignments.Target;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class AssignmentsTest {
    private final SharedPreferences prefs = RuntimeEnvironment.getApplication()
            .getSharedPreferences(Assignments.PREFS, Context.MODE_PRIVATE);

    /** The wallpaper service reads these, and so does an older version of this app. */
    @Test
    public void theStoredKeysAreTheOldOnes() {
        Assignments.put(prefs, Target.TOP, "a");
        Assignments.put(prefs, Target.BOTTOM, "b");
        Assignments.setLkdFps(prefs, 24);
        Assignments.setOtherFps(prefs, 60);
        assertEquals("a", prefs.getString("slot0", null));
        assertEquals("b", prefs.getString("slot4", null));
        assertEquals("", prefs.getString("span", null));
        assertEquals(24, prefs.getInt("fpsLkd", 0));
        assertEquals(60, prefs.getInt("fpsOther", 0));
        Assignments.put(prefs, Target.SPAN, "c");
        assertEquals("c", prefs.getString("span", null));
    }

    @Test
    public void nothingIsAssignedAtFirst() {
        Assignments.State state = Assignments.read(prefs);
        assertFalse(state.span());
        assertEquals("", state.idOn(Assignments.DISPLAY_TOP));
        assertEquals("", state.idOn(Assignments.DISPLAY_BOTTOM));
        assertEquals(16, state.lkdFps);
        assertEquals(30, state.otherFps);
    }

    @Test
    public void aSpanCoversBothScreensAndKeepsTheirOwn() {
        Assignments.put(prefs, Target.TOP, "a");
        Assignments.put(prefs, Target.BOTTOM, "b");
        Assignments.put(prefs, Target.SPAN, "c");
        Assignments.State state = Assignments.read(prefs);
        assertTrue(state.span());
        assertEquals("c", state.idOn(Assignments.DISPLAY_TOP));
        assertEquals("c", state.idOn(Assignments.DISPLAY_BOTTOM));
        Assignments.assign(prefs, Target.SPAN, "");
        state = Assignments.read(prefs);
        assertEquals("a", state.idOn(Assignments.DISPLAY_TOP));
        assertEquals("b", state.idOn(Assignments.DISPLAY_BOTTOM));
    }

    /** Otherwise the new wallpaper would stay hidden behind the span. */
    @Test
    public void puttingAWallpaperOnOneScreenTakesTheSpanDown() {
        Assignments.put(prefs, Target.BOTTOM, "b");
        Assignments.put(prefs, Target.SPAN, "c");
        Assignments.put(prefs, Target.TOP, "a");
        Assignments.State state = Assignments.read(prefs);
        assertFalse(state.span());
        assertEquals("a", state.idOn(Assignments.DISPLAY_TOP));
        assertEquals("b", state.idOn(Assignments.DISPLAY_BOTTOM));
    }
}
