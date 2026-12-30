package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Demo;
import dev.thor.livewallpaper.Filmstrips;
import dev.thor.livewallpaper.Library;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Text and icons have at least 4.5:1 contrast with what is behind them, whatever is playing. The
 * clips here have the picker's own colors, which is the worst a clip can do, and in both scales
 * they fill the whole screen behind the readouts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = RealEllipsis.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReadabilityTest {
    private static final int[] COLORS = {Oel.INK, Oel.CYAN, Oel.AMBER, Oel.ROSE, Oel.SOFT, Oel.PLATE, 0xFF808080, 0xFF000000};
    private static final String[] NAMES = {"White Noise", "cyan_wave", "A clip with a name that is much too long for one line",
            "ローズ", "Soft & Slow", "plate", "Gray 50%", "Night"};
    /** Wide, upright and square. No screen has one of these shapes. */
    private static final int[][] SHAPES = {{256, 64}, {54, 96}, {96, 96}};
    private static final Fit.Scale[] SCALES = {Fit.Scale.STRETCH, Fit.Scale.CROP};

    private static final LinkView.Host NOTHING = new LinkView.Host() {
        @Override
        public void send() {
        }

        @Override
        public void paste() {
        }

        @Override
        public void cancel() {
        }
    };

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private final Context context = RuntimeEnvironment.getApplication();
    private final List<Library.Item> clips = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private Filmstrips strips;
    private double lowest = 21;
    private int checked;

    @Before
    public void decodeTheClips() throws Exception {
        for (int i = 0; i < COLORS.length; i++) {
            int[] shape = SHAPES[i % SHAPES.length];
            clips.add(Demo.clip(folder.getRoot(), NAMES[i], shape[0], shape[1], 2, Demo.plain(COLORS[i])));
        }
        strips = new Filmstrips(() -> { });
        strips.want(clips);
        for (int i = 0; i < 500 && clips.stream().anyMatch(clip -> strips.get(clip) == null); i++) Thread.sleep(10);
        for (Library.Item clip : clips) assertTrue(clip.id, strips.get(clip) != null);
    }

    @After
    public void release() {
        strips.release();
    }

    @Test
    public void browsingOnTwoScreens() {
        for (Fit.Scale scale : SCALES) {
            for (int i = 0; i < clips.size(); i++) {
                for (Deck.Zone zone : Deck.Zone.values()) {
                    Screens screens = twoScreens(i, "", scale, Set.of(0, 4));
                    move(screens.deck, zone);
                    screens.read();
                }
            }
        }
        done(2 * 8 * 4 * 40);
    }

    @Test
    public void browsingASpan() {
        for (Fit.Scale scale : SCALES) {
            for (int i = 0; i < clips.size(); i++) {
                Screens screens = twoScreens(i, clips.get(i).id, scale, Set.of(0));
                screens.deck.aim(Target.values()[i % 3]);
                screens.read();
            }
        }
        done(2 * 8 * 40);
    }

    @Test
    public void sheetsAndMessages() {
        for (int i = 0; i < clips.size(); i++) {
            Fit.Scale scale = SCALES[i / 2 % 2];
            for (Deck.Key sheet : new Deck.Key[]{Deck.Key.X, Deck.Key.START}) {
                Screens screens = twoScreens(i, "", scale, i % 2 == 0 ? Set.of() : Set.of(0));
                screens.deck.press(sheet);
                for (int row = 0; row < screens.deck.rows().size(); row++) {
                    screens.deck.tapStep(screens.deck.rows().get(row), 0);
                    screens.read();
                }
                screens.deck.tapRow(sheet == Deck.Key.X ? Deck.Row.LINK : Deck.Row.DELETE);
                screens.read();
            }
            for (Deck.Tone tone : Deck.Tone.values()) {
                Screens screens = twoScreens(i, "", scale, Set.of());
                screens.deck.say("That file is not an .lkd, gif, picture, or video", tone);
                screens.read();
            }
        }
        done(8 * 10 * 40);
    }

    @Test
    public void tryingOn() {
        for (Fit.Scale scale : SCALES) {
            for (int i = 0; i < clips.size(); i++) {
                for (Target target : Target.values()) {
                    Screens screens = twoScreens(i, "", scale, Set.of(0, 4));
                    screens.deck.aim(target);
                    screens.deck.press(Deck.Key.Y);
                    screens.read();
                    assertTrue(screens.lastTexts.contains("Back"));
                }
            }
        }
        done(2 * 8 * 3 * 9);
    }

    @Test
    public void oneScreen() {
        for (int[] size : new int[][]{{1920, 1080}, {1240, 1080}}) {
            for (Fit.Scale scale : SCALES) {
                for (int i = 0; i < clips.size(); i++) {
                    Screens screens = new Screens(i, "", scale, Set.of(0), size[0], size[1]);
                    screens.read();
                    screens.deck.press(Deck.Key.START);
                    screens.read();
                    screens.deck.press(Deck.Key.B);
                    screens.deck.press(Deck.Key.Y);
                    screens.read();
                }
            }
        }
        done(2 * 2 * 8 * 3 * 10);
    }

    @Test
    public void anEmptyLibrary() {
        clips.clear();
        twoScreens(-1, "", Fit.Scale.STRETCH, Set.of()).read();
        new Screens(-1, "", Fit.Scale.STRETCH, Set.of(), 1920, 1080).read();
        new Screens(-1, "", Fit.Scale.STRETCH, Set.of(), 1240, 1080).read();
        done(3 * 15);
    }

    @Test
    public void linkForm() {
        for (int color : COLORS) {
            for (String typed : new String[]{"", "https://example.com/wave.lkd"}) {
                LinkView view = new LinkView(context, NOTHING);
                view.field().setText(typed);
                lay(view, 1920, 1080);
                ReadingCanvas canvas = new ReadingCanvas(1920, 1080, color);
                view.draw(canvas);
                assertTrue(canvas.texts.toString(), canvas.texts.contains(typed.isEmpty() ? "https://" : typed));
                take(canvas, "link form over " + Integer.toHexString(color));
            }
        }
        done(8 * 2 * 8);
    }

    /** The check itself has to notice bad text, or passing it means nothing. */
    @Test
    public void badContrastIsNoticed() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(40);
        paint.setColor(Oel.INK);
        ReadingCanvas onWhite = new ReadingCanvas(300, 80, Oel.SOFT);
        onWhite.drawText("Hello", 20, 55, paint);
        assertEquals(onWhite.problems.toString(), 1, onWhite.problems.size());

        ReadingCanvas onDark = new ReadingCanvas(300, 80, Oel.PLATE);
        onDark.drawText("Hello", 20, 55, paint);
        assertTrue(onDark.problems.isEmpty());

        // A plate that stops halfway through the word.
        ReadingCanvas half = new ReadingCanvas(300, 80, Oel.PLATE);
        Paint light = new Paint();
        light.setColor(Oel.SOFT);
        half.drawRect(60, 0, 300, 80, light);
        half.drawText("Hello", 20, 55, paint);
        assertEquals(half.problems.toString(), 1, half.problems.size());
    }

    private Screens twoScreens(int chosen, String span, Fit.Scale scale, Set<Integer> playing) {
        return new Screens(chosen, span, scale, playing, 0, 0);
    }

    private static void move(Deck deck, Deck.Zone zone) {
        deck.aim(Target.values()[zone.ordinal() % 3]);
        for (int i = 0; i < 9 && deck.zone() != zone; i++) deck.press(zone == Deck.Zone.DOCK ? Deck.Key.DOWN : Deck.Key.UP);
        assertEquals(zone, deck.zone());
    }

    private void take(ReadingCanvas canvas, String where) {
        for (String problem : canvas.problems) problems.add(where + ": " + problem);
        lowest = Math.min(lowest, canvas.lowest);
        checked += canvas.checked;
        canvas.picture.recycle();
    }

    /** @param least fewer checks than this mean the views did not draw what the test meant to look at */
    private void done(int least) {
        assertTrue(problems.size() + " problems:\n" + String.join("\n", problems), problems.isEmpty());
        assertTrue("only " + checked + " checks", checked >= least);
        assertTrue(lowest >= Contrast.SHAPE);
        assertFalse(lowest > 20);
    }

    private static void lay(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    /** The picker's windows, laid out at their real size but without an activity. */
    private final class Screens {
        final Deck deck;
        List<String> lastTexts = List.of();
        private final StageView stage;
        private final DeckView controls;
        private final PickerLayout layout;
        private final int width;
        private final int height;
        private final View stageClip;
        private final View deckClip;
        private final String name;

        /** @param width of the only screen, or 0 for the Thor's two */
        Screens(int chosen, String span, Fit.Scale scale, Set<Integer> playing, int width, int height) {
            boolean two = width == 0;
            this.width = two ? 1920 : width;
            this.height = two ? 1080 : height;
            deck = new Deck(new Asked(), Demo.state("", "", ""));
            stage = new StageView(context, deck, strips, null);
            controls = new DeckView(context, deck, strips, two, () -> { });
            layout = new PickerLayout(context, deck, stage);
            layout.share(two ? null : controls);
            stageClip = standIn(stage);
            deckClip = standIn(controls);
            name = chosen < 0 ? "empty" : NAMES[chosen];
            if (chosen < 0) {
                deck.update(List.of(), Demo.state("", "", "", scale), playing);
            } else {
                deck.update(clips, Demo.state(clips.get(chosen).id, clips.get((chosen + 1) % clips.size()).id, span, scale), playing);
                deck.focus(clips.get(chosen).id);
            }
        }

        /** The clip itself is on a surface that only exists on a real screen. */
        private View standIn(ViewGroup parent) {
            View view = new View(context);
            parent.addView(view, 1);
            return view;
        }

        void read() {
            boolean two = controls.getParent() == null;
            for (int pass = 0; pass < 2; pass++) {
                layout.show();
                stage.show();
                controls.show();
                lay(layout, width, height);
                if (two) lay(controls, 1240, 1080);
            }
            String where = name + ", " + deck.assigned().scale + ", " + deck.mode() + ", " + deck.zone() + ", " + deck.target();
            boolean trying = deck.mode() == Deck.Mode.TRY_ON;
            follow(stageClip, stage.surface(), where, trying ? deck.tryOn(Assignments.DISPLAY_TOP)
                    : new Deck.Show(deck.current(), Fit.Crop.FIT, deck.assigned().scale));
            follow(deckClip, controls.surface(), where, deck.tryOn(Assignments.DISPLAY_BOTTOM));
            deckClip.setVisibility(controls.surface().getVisibility());
            stage.tick(2_000_000_000L);
            controls.tick(2_000_000_000L);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            ReadingCanvas top = new ReadingCanvas(width, height, Oel.VOID);
            layout.draw(top);
            lastTexts = new ArrayList<>(top.texts);
            take(top, where + (two ? ", top" : ", " + width + "×" + height));
            if (!two) return;
            ReadingCanvas bottom = new ReadingCanvas(1240, 1080, Oel.VOID);
            controls.draw(bottom);
            lastTexts.addAll(bottom.texts);
            take(bottom, where + ", bottom");
        }

        /** Colors the surface like the clip that is on it, after checking that the clip covers all of it. */
        private void follow(View clip, View surface, String where, Deck.Show show) {
            Library.Item item = show.item();
            RectF screen = new RectF(surface.getLeft(), surface.getTop(), surface.getRight(), surface.getBottom());
            RectF picture = new RectF(screen);
            if (item != null) Brush.placed(item.width, item.height, screen, show.crop(), show.scale(), picture);
            assertTrue(where + " leaves bars: " + picture + " on " + screen, picture.contains(screen));
            clip.setBackgroundColor(item == null ? 0xFF000000 : COLORS[clips.indexOf(item)]);
            clip.layout(surface.getLeft(), surface.getTop(), surface.getRight(), surface.getBottom());
        }
    }
}
