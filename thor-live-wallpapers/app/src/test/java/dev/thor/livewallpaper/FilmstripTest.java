package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowMediaMetadataRetriever;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.io.IOException;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FilmstripTest {
    private static final int[] FRAMES = {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF};
    private static final long SECOND = 1_000_000_000L;

    @Test
    public void aSmallClipKeepsItsSizeAndEveryFrame() {
        assertEquals(new Filmstrip.Plan(256, 64, 1, 24), Filmstrip.plan(256, 64, 24));
    }

    @Test
    public void anyClipFitsTheBudget() {
        for (int[] clip : new int[][]{{1920, 1080, 5}, {1920, 1080, 512}, {256, 64, 512}, {1240, 1080, 90}, {1, 1920, 512}, {1920, 1, 512}}) {
            Filmstrip.Plan plan = Filmstrip.plan(clip[0], clip[1], clip[2]);
            String what = clip[0] + "×" + clip[1] + "×" + clip[2] + ": " + plan;
            assertTrue(what, plan.width() >= 1 && plan.width() <= Filmstrip.MAX_WIDTH);
            assertTrue(what, plan.height() >= 1 && plan.height() <= Filmstrip.MAX_HEIGHT);
            assertTrue(what, plan.width() * plan.height() * 4 * plan.count() <= Filmstrip.MAX_BYTES);
            assertTrue(what, plan.count() >= 1 && (plan.count() - 1) * plan.every() < clip[2]);
        }
    }

    @Test
    public void itPlaysTheFramesOfARealLkd() throws IOException {
        Filmstrip strip = Demo.strip(30, 10, 4, (x, y, frame) -> FRAMES[frame]);
        assertTrue(strip.moves());
        assertEquals(4, strip.count());
        for (int i = 0; i < 9; i++) {
            int seen = strip.frame(i * SECOND / 16 + SECOND / 32, 16).getPixel(15, 5);
            assertEquals("frame " + i, 0xFF000000 | FRAMES[i % 4], seen);
        }
    }

    /** A clip too long for the budget loses frames, not speed. */
    @Test
    public void aThinnedClipTakesAsLongAsTheClip() throws IOException {
        int frames = 200;
        Filmstrip strip = Demo.strip(256, 64, frames, Demo.plain(0x123456));
        assertTrue(strip.count() < frames);
        long loop = frames * SECOND / 16;
        long step = Filmstrip.plan(256, 64, frames).every() * SECOND / 16;
        assertEquals(strip.count() / 2, strip.index(loop / 2, 16), 1);
        assertEquals(strip.count() - 1, strip.index(loop - 1, 16));
        assertEquals("it starts over within one step", 0, strip.index(loop + step, 16));
    }

    @Test
    public void oneFrameDoesNotMove() throws IOException {
        Filmstrip strip = Demo.strip(16, 16, 1, Demo.plain(0xFFFFFF));
        assertFalse(strip.moves());
        assertEquals(0, strip.index(99 * SECOND, 30));
    }

    @Test
    public void aVideoShowsItsFirstSecondsInRealTime() throws IOException {
        Filmstrip strip = Filmstrip.load(video("long", 60_000));
        assertEquals(Filmstrip.VIDEO_STILLS, strip.count());
        for (int i = 0; i < strip.count(); i++) {
            long shown = (i * Filmstrip.VIDEO_STEP_MS + 10) * 1_000_000L;
            assertEquals("still " + i, 0xFF000010 + i, strip.frame(shown, 30).getPixel(0, 0));
        }
        assertEquals(3, Filmstrip.load(video("short", 600)).count());
        assertFalse(Filmstrip.load(video("no length", 0)).moves());
    }

    /** Every moment has its own color, as in a real video. */
    private static Library.Item video(String id, int lengthMs) {
        Library.Item item = new Library.Item(id, Library.Kind.VIDEO, id + ".mp4", new File("nowhere", id), 640, 360, 0, 0);
        DataSource file = DataSource.toDataSource(item.media().getAbsolutePath());
        ShadowMediaMetadataRetriever.addMetadata(file, MediaMetadataRetriever.METADATA_KEY_DURATION, Integer.toString(lengthMs));
        for (int i = 0; i * Filmstrip.VIDEO_STEP_MS <= lengthMs; i++) {
            Bitmap still = Bitmap.createBitmap(384, 216, Bitmap.Config.ARGB_8888);
            still.eraseColor(0xFF000010 + i);
            ShadowMediaMetadataRetriever.addScaledFrame(file, i * Filmstrip.VIDEO_STEP_MS * 1000L, 384, 216, still);
        }
        return item;
    }

    @Test
    public void theMeterAndTheLightFollowThePicture() throws IOException {
        Filmstrip strip = Demo.strip(96, 24, 2, (x, y, frame) -> (x < 48) == (frame == 0) ? 0xFFFFFF : 0);
        float[] levels = strip.levels(0, 16);
        assertEquals(Filmstrip.BANDS, levels.length);
        assertEquals(1f, levels[0], 0.01f);
        assertEquals(0f, levels[Filmstrip.BANDS - 1], 0.01f);
        assertEquals(1f, strip.levels(SECOND / 16, 16)[Filmstrip.BANDS - 1], 0.01f);
        assertEquals(0xFFFFFFFF, strip.glow(0, 16).getPixel(0, 0));
        assertEquals(0xFF000000, strip.glow(0, 16).getPixel(strip.glow(0, 16).getWidth() - 1, 0));
    }
}
