package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.view.Surface;

import dev.thor.lkd.RgbFrames;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowEGL14;
import org.robolectric.shadows.ShadowGLES20;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** A still on a surface that changes under it. It is drawn only once each time, so that once has to be right. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = {PlaybackTest.Windows.class, PlaybackTest.Textures.class})
public class PlaybackTest {
    private final Surface surface = new Surface(new SurfaceTexture(0));
    private final Playback playback = new Playback();

    @Before
    public void playAStill() {
        Windows.DRAWN.clear();
        Textures.MADE.set(0);
        playback.play(RgbFrames.black(), 1);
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
        EGLSurface small = drawnTo();
        playback.attach(surface, 600, 300);
        assertEquals("the same size keeps its window", small, drawnTo());
        playback.attach(surface, 1920, 1080);
        assertNotEquals("the old window still has a picture of the old size waiting", small, drawnTo());
    }

    /** Every try-on takes the bottom screen's surface away and brings it back. */
    @Test
    public void aSurfaceThatComesBackUsesTheSameTexture() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            playback.attach(surface, 1240, 1080);
            drawnTo();
            playback.detach();
        }
        assertEquals(1, Textures.MADE.get());
    }

    /** Waits for the next picture and says which window it went to. */
    private static EGLSurface drawnTo() throws InterruptedException {
        EGLSurface window = Windows.DRAWN.poll(10, TimeUnit.SECONDS);
        assertNotNull("nothing was drawn", window);
        return window;
    }

    /** Tells windows apart, which Robolectric's own version does not. */
    @Implements(EGL14.class)
    public static class Windows extends ShadowEGL14 {
        static final BlockingQueue<EGLSurface> DRAWN = new LinkedBlockingQueue<>();
        private static final AtomicInteger MADE = new AtomicInteger();

        @Implementation
        protected static EGLSurface eglCreateWindowSurface(EGLDisplay display, EGLConfig config, Object surface, int[] attributes, int offset) {
            return ReflectionHelpers.callConstructor(EGLSurface.class, ClassParameter.from(long.class, (long) MADE.incrementAndGet()));
        }

        @Implementation
        protected static boolean eglSwapBuffers(EGLDisplay display, EGLSurface window) {
            return DRAWN.add(window);
        }
    }

    /** Counts textures. */
    @Implements(GLES20.class)
    public static class Textures extends ShadowGLES20 {
        static final AtomicInteger MADE = new AtomicInteger();

        @Implementation
        protected static void glGenTextures(int count, int[] names, int offset) {
            MADE.addAndGet(count);
            ShadowGLES20.glGenTextures(count, names, offset);
        }
    }
}
