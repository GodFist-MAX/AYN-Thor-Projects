package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FilmstripsTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private int told;
    private final Filmstrips strips = new Filmstrips(() -> told++);

    @After
    public void release() {
        strips.release();
    }

    @Test
    public void onlyWhatIsWantedIsDecoded() throws Exception {
        List<Library.Item> clips = clips(4, 32, 16, 2);
        assertNull(strips.get(clips.get(0)));
        strips.want(clips.subList(0, 2));
        until(() -> told == 2);
        assertNotNull(strips.get(clips.get(0)));
        assertNotNull(strips.get(clips.get(1)));
        assertNull(strips.get(clips.get(2)));
        assertNull(strips.get(clips.get(3)));
        strips.want(clips.subList(0, 2));
        until(() -> true);
        assertEquals("nothing is decoded twice", 2, told);
    }

    @Test
    public void aBrokenFileIsMarkedAndTheNextOneStillLoads() throws Exception {
        List<Library.Item> clips = clips(2, 32, 16, 2);
        Files.write(clips.get(0).media().toPath(), new byte[]{'z', 'L', 'K', 'D', 1, 2, 3});
        strips.want(clips);
        until(() -> told == 2);
        assertTrue(strips.broken(clips.get(0)));
        assertNull(strips.get(clips.get(0)));
        assertFalse(strips.broken(clips.get(1)));
        assertNotNull(strips.get(clips.get(1)));
    }

    @Test
    public void clipsDoNotWaitForVideos() {
        Library.Item clip = Demo.item("clip");
        Library.Item other = Demo.item("other");
        Library.Item video = new Library.Item("video", Library.Kind.VIDEO, "video.mp4", new File("nowhere"), 640, 360, 0, 0);
        assertEquals(List.of(clip, other, video), Filmstrips.videosLast(List.of(video, clip, other)));
        assertEquals("otherwise the order stays", List.of(other, clip), Filmstrips.videosLast(List.of(other, clip)));
    }

    /** A long library must not fill the memory. What is on screen always stays. */
    @Test
    public void oldStripsMakeRoom() throws Exception {
        List<Library.Item> clips = clips(20, Filmstrip.MAX_WIDTH, Filmstrip.MAX_HEIGHT, 18);
        for (int i = 0; i < clips.size(); i += 2) {
            int done = i + 2;
            strips.want(clips.subList(i, done));
            until(() -> told == done);
            assertNotNull(strips.get(clips.get(i)));
            assertNotNull(strips.get(clips.get(i + 1)));
        }
        long bytes = 0;
        for (Library.Item clip : clips) bytes += strips.get(clip) == null ? 0 : strips.get(clip).bytes;
        assertTrue(bytes + " bytes", bytes > 80 << 20 && bytes <= 96 << 20);
        assertNull("the oldest went first", strips.get(clips.get(0)));
    }

    @Test
    public void nothingIsKeptOrStartedAfterRelease() throws Exception {
        List<Library.Item> clips = clips(2, 32, 16, 2);
        strips.want(clips.subList(0, 1));
        until(() -> told == 1);
        strips.release();
        assertNull(strips.get(clips.get(0)));
        strips.want(clips);
        until(() -> true);
        assertNull(strips.get(clips.get(1)));
    }

    private List<Library.Item> clips(int count, int width, int height, int frames) throws Exception {
        List<Library.Item> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int color = 0x101010 * (i % 15);
            out.add(Demo.clip(folder.getRoot(), "clip" + i, width, height, frames, Demo.plain(color)));
        }
        return out;
    }

    /** Lets the background thread work and the main thread hear about it. */
    private static void until(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 1000; i++) {
            Thread.sleep(i < 2 ? 20 : 10);
            shadowOf(Looper.getMainLooper()).idle();
            if (i > 1 && done.getAsBoolean()) return;
        }
        throw new AssertionError("the strips did not load");
    }
}
