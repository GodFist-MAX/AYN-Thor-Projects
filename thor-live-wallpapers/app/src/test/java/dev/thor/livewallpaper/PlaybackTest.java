package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

import android.graphics.SurfaceTexture;
import android.opengl.EGLSurface;
import android.view.Surface;

import dev.thor.lkd.Fit;
import dev.thor.lkd.LkdRenderer;
import dev.thor.lkd.RgbFrames;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** A still on a surface that changes under it. It is drawn only once each time, so that once has to be right. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = {Gl.Windows.class, Gl.Pictures.class})
public class PlaybackTest {
    private final Surface surface = new Surface(new SurfaceTexture(0));
    private final Playback playback = new Playback();

    @Before
    public void playAStill() {
        Gl.reset();
        playback.play(new RgbFrames(4, 1, 1, new byte[12]), Fit.Scale.STRETCH, 1);
        playback.resume();
    }

    @After
    public void release() {
        playback.release();
    }

    /** With one screen, the picker's preview grows for a try-on and shrinks again. */
    @Test
    public void aNewSizeGetsANewWindow() throws InterruptedException {
        playback.attach(surface, 600, 300);
        EGLSurface small = Gl.drawn().window();
        playback.attach(surface, 600, 300);
        assertEquals("the same size keeps its window", small, Gl.drawn().window());
        playback.attach(surface, 1920, 1080);
        assertNotEquals("the old window still has a picture of the old size waiting", small, Gl.drawn().window());
    }

    /** Every try-on takes the bottom screen's surface away and brings it back. */
    @Test
    public void aSurfaceThatComesBackUsesTheSameTexture() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            playback.attach(surface, 1240, 1080);
            Gl.drawn();
            playback.detach();
        }
        assertEquals(1, Gl.TEXTURES.get());
    }

    /** The picker's preview moves the picture it has. It does not open it again. */
    @Test
    public void aNewScaleMovesThePicture() throws InterruptedException {
        playback.attach(surface, 1920, 1080);
        assertEquals("0.000 0.000 1.000 1.000", Gl.drawn().part());
        playback.place(Fit.Crop.FIT, Fit.Scale.CROP);
        assertEquals("0.278 0.000 0.722 1.000", Gl.drawn().part());
        playback.place(Fit.Crop.SPAN_BOTTOM, Fit.Scale.CROP);
        assertEquals("0.428 0.500 0.572 1.000", Gl.drawn().part());
    }

    /** What Crosswave gets from the library: a letterbox until it sets a scale. */
    @Test
    public void theRendererOnItsOwnDrawsAgainOnlyForAnotherScale() throws InterruptedException {
        LkdRenderer renderer = new LkdRenderer();
        renderer.setSource(new RgbFrames(4, 1, 1, new byte[12]), 1);
        renderer.attach(surface, 1920, 1080);
        renderer.resume();
        assertFalse(Gl.drawn().fillsTheWindow());
        renderer.setScale(Fit.Scale.CROP);
        assertEquals("0.278 0.000 0.722 1.000", Gl.drawn().part());
        renderer.setScale(Fit.Scale.CROP);
        assertNull(Gl.again());
        renderer.release();
    }
}
