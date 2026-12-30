package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.SurfaceTexture;
import android.media.MediaFormat;
import android.view.Surface;

import dev.thor.lkd.Fit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaExtractor;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.time.Duration;

/**
 * Where a wide video goes. The decoder is a stand-in that has one frame.
 *
 * <p>A SurfaceTexture counts v from the bottom of the picture. So the top edge of the screen has the
 * larger v, or the video would be upside down.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = {Gl.Windows.class, Gl.Pictures.class})
public class VideoRendererTest {
    /** The clock only moves when a test moves it. */
    private static final Duration NEXT_FRAME = Duration.ofMillis(40);
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private final Surface surface = new Surface(new SurfaceTexture(0));
    private final VideoRenderer video = new VideoRenderer();
    private File file;

    @Before
    public void makeAVideo() throws Exception {
        file = folder.newFile("wide.mp4");
        ShadowMediaExtractor.addTrack(DataSource.toDataSource(file.getAbsolutePath()),
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 256, 64), new byte[16]);
        Gl.reset();
        video.resume();
    }

    @After
    public void release() {
        video.release();
        surface.release();
    }

    @Test
    public void aVideoFillsTheScreenTheRightWayUp() throws InterruptedException {
        assertEquals("0.000 1.000 1.000 0.000", part(Fit.Crop.FIT, Fit.Scale.STRETCH));
        assertEquals("0.278 1.000 0.722 0.000", part(Fit.Crop.FIT, Fit.Scale.CROP));
    }

    @Test
    public void theTopScreenHasTheUpperHalfOfASpan() throws InterruptedException {
        assertEquals("0.000 1.000 1.000 0.500", part(Fit.Crop.SPAN_TOP, Fit.Scale.STRETCH));
        assertEquals("0.177 0.500 0.823 0.000", part(Fit.Crop.SPAN_BOTTOM, Fit.Scale.STRETCH));
        assertEquals("0.389 1.000 0.611 0.500", part(Fit.Crop.SPAN_TOP, Fit.Scale.CROP));
        assertEquals("0.428 0.500 0.572 0.000", part(Fit.Crop.SPAN_BOTTOM, Fit.Scale.CROP));
    }

    /** Starts the video, in place of one that may be playing, and returns the part of it on the screen. */
    private String part(Fit.Crop crop, Fit.Scale scale) throws InterruptedException {
        video.setCrop(crop);
        video.setScale(scale);
        video.attach(surface, crop == Fit.Crop.SPAN_BOTTOM ? 1240 : 1920, 1080);
        video.setFile(file, 30);
        ShadowSystemClock.advanceBy(NEXT_FRAME);
        Gl.Drawn drawn = Gl.drawn();
        assertTrue(crop + " " + scale + " leaves bars", drawn.fillsTheWindow());
        return drawn.part();
    }
}
