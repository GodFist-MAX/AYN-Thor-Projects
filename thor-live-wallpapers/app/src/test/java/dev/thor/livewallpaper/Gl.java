package dev.thor.livewallpaper;

import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Looper;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowEGL14;
import org.robolectric.shadows.ShadowGLES20;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.nio.Buffer;
import java.nio.FloatBuffer;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Writes down what the renderer draws, in place of a GPU. A test names both shadows in its {@code @Config}. */
public final class Gl {
    static final AtomicInteger TEXTURES = new AtomicInteger();
    private static final BlockingQueue<Drawn> DRAWN = new LinkedBlockingQueue<>();
    /** Every renderer has a thread of its own. */
    private static final ThreadLocal<float[]> CORNERS = ThreadLocal.withInitial(() -> new float[16]);

    /** One picture that went to a window: where its quad was, and the part of the frame that is in it. */
    record Drawn(EGLSurface window, float left, float bottom, float right, float top, float u0, float v0, float u1, float v1) {
        boolean fillsTheWindow() {
            return left == -1f && bottom == -1f && right == 1f && top == 1f && u0 >= 0f && v0 >= 0f && u1 <= 1f && v1 <= 1f;
        }

        /** Left, top, right and bottom, from 0 to 1. */
        String part() {
            return String.format(Locale.ROOT, "%.3f %.3f %.3f %.3f", u0, v0, u1, v1);
        }
    }

    private Gl() {
    }

    static void reset() {
        DRAWN.clear();
        TEXTURES.set(0);
    }

    /** Waits until something is drawn and nothing follows it, and returns the last picture. */
    static Drawn drawn() throws InterruptedException {
        Drawn last = null;
        for (int i = 0; i < 500 && last == null; i++) last = next();
        assertNotNull("nothing was drawn", last);
        Drawn later = again();
        return later == null ? last : later;
    }

    /** The last picture drawn until it is quiet, or null. */
    static Drawn again() throws InterruptedException {
        Drawn last = null;
        for (int quiet = 0; quiet < 10; quiet++) {
            Drawn next = next();
            if (next == null) continue;
            last = next;
            quiet = 0;
        }
        return last;
    }

    private static Drawn next() throws InterruptedException {
        shadowOf(Looper.getMainLooper()).idle();
        return DRAWN.poll(20, TimeUnit.MILLISECONDS);
    }

    /** Tells windows apart, which Robolectric's own version does not. */
    @Implements(EGL14.class)
    public static class Windows extends ShadowEGL14 {
        private static final AtomicInteger MADE = new AtomicInteger();

        @Implementation
        protected static EGLSurface eglCreateWindowSurface(EGLDisplay display, EGLConfig config, Object surface, int[] attributes, int offset) {
            return ReflectionHelpers.callConstructor(EGLSurface.class, ClassParameter.from(long.class, (long) MADE.incrementAndGet()));
        }

        @Implementation
        protected static boolean eglSwapBuffers(EGLDisplay display, EGLSurface window) {
            float[] c = CORNERS.get();
            return DRAWN.add(new Drawn(window, c[0], c[1], c[4], c[9], c[2], c[11], c[6], c[3]));
        }
    }

    /** Counts textures and keeps the quad. */
    @Implements(GLES20.class)
    public static class Pictures extends ShadowGLES20 {
        @Implementation
        protected static void glGenTextures(int count, int[] names, int offset) {
            TEXTURES.addAndGet(count);
            ShadowGLES20.glGenTextures(count, names, offset);
        }

        /** The renderer has x, y, u and v of each corner in one buffer. */
        @Implementation
        protected static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, Buffer data) {
            FloatBuffer all = ((FloatBuffer) data).duplicate();
            all.clear();
            all.get(CORNERS.get());
        }
    }
}
