package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.SurfaceView;
import android.view.View;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Demo;
import dev.thor.livewallpaper.Filmstrips;
import dev.thor.livewallpaper.Library;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = RealEllipsis.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayoutTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final Deck deck = new Deck(new Asked(), Demo.state("", "", ""));
    private final Filmstrips strips = new Filmstrips(() -> { });
    private final DeckView controls = new DeckView(context, deck, strips, true, () -> { });

    @After
    public void release() {
        strips.release();
    }

    /** A window can be laid out before it has a size. That once kept the app busy forever. */
    @Test(timeout = 20_000)
    public void aWindowWithoutASizeIsFine() {
        fill(12);
        StageView stage = new StageView(context, deck, strips, null);
        PickerLayout layout = new PickerLayout(context, deck, stage);
        layout.share(controls);
        for (int[] size : new int[][]{{0, 0}, {1, 1}, {1240, 0}, {0, 1080}, {1240, 1080}}) {
            layout.show();
            stage.show();
            controls.show();
            lay(layout, size[0], size[1]);
            controls.wanted();
            controls.tick(1);
            stage.tick(1);
            layout.draw(new Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)));
        }
    }

    /** Decoding and moving hundreds of tiles nobody sees would cost battery for nothing. */
    @Test
    public void onlyTilesOnScreenAreWanted() {
        fill(300);
        show();
        int atTheTop = controls.wanted().size();
        assertTrue("" + atTheTop, atTheTop >= 6 && atTheTop <= 15);
        assertEquals("the chosen one comes first", "clip000", controls.wanted().get(0).id);
        deck.focus("clip150");
        show();
        show();
        List<String> wanted = new ArrayList<>();
        for (Library.Item item : controls.wanted()) wanted.add(item.id);
        assertEquals("clip150", wanted.get(0));
        assertTrue(wanted.toString(), wanted.contains("clip149") && wanted.contains("clip151"));
        assertFalse(wanted.toString(), wanted.contains("clip000") || wanted.contains("clip299"));
        assertTrue(wanted.toString(), wanted.size() <= 18);
    }

    /** Part of a row under the screen cards, with its text cut through, looks like a mistake. */
    @Test
    public void twoRowsFillTheBottomScreenExactly() {
        fill(12);
        show();
        TileGrid grid = null;
        for (int i = 0; i < controls.getChildCount(); i++) {
            if (controls.getChildAt(i) instanceof TileGrid found) grid = found;
        }
        assertEquals(2 * TileView.HEIGHT + 3 * 20f, grid.getHeight(), 0f);
    }

    @Test
    public void nothingInTheDeckMovesBehindASheetOrDuringATryOn() {
        fill(3);
        assertTrue(controls.moves());
        deck.press(Deck.Key.START);
        assertFalse(controls.moves());
        deck.press(Deck.Key.B);
        deck.press(Deck.Key.Y);
        assertFalse(controls.moves());
    }

    /** A wide clip in a span is only along the edge where the screens meet. */
    @Test
    public void theTryOnButtonsLeaveASpanVisible() {
        fill(1);
        deck.aim(Target.SPAN);
        deck.press(Deck.Key.Y);
        DeckView shared = new DeckView(context, deck, strips, false, () -> { });
        assertEquals("one screen", 0, hidden(shared, 1920, Fit.Crop.SPAN_TOP));
        assertEquals("the bottom one of two", 0, hidden(controls, 1240, Fit.Crop.SPAN_BOTTOM));
    }

    /** How many rows of the picture are behind the buttons. */
    private int hidden(DeckView view, int width, Fit.Crop crop) {
        view.show();
        lay(view, width, 1080);
        RectF picture = new RectF();
        Brush.placed(256, 64, new RectF(0, 0, width, 1080), crop, picture);
        int rows = 0;
        int seen = 0;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child instanceof SurfaceView) continue;
            seen++;
            rows = Math.max(rows, (int) (Math.min(child.getBottom(), picture.bottom) - Math.max(child.getTop(), picture.top)));
        }
        assertEquals("the bar and its four buttons", 5, seen);
        return rows;
    }

    private void fill(int count) {
        List<Library.Item> items = new ArrayList<>();
        for (int i = 0; i < count; i++) items.add(Demo.item(String.format("clip%03d", i)));
        deck.update(items, Demo.state("", "", ""), Set.of());
    }

    private void show() {
        controls.show();
        lay(controls, 1240, 1080);
    }

    private static void lay(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }
}
