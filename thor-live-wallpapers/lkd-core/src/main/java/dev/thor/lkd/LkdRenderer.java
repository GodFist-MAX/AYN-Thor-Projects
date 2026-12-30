package dev.thor.lkd;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Draws a {@link FrameSource} into a {@link Surface} with nearest-neighbor sampling. It is
 * letterboxed unless {@link #setScale} says otherwise.
 *
 * <p>The GL thread sleeps until the next frame is due ({@link FrameClock}). A one-frame source
 * is drawn once and the thread stops asking for frames. {@link #pause()} drops those callbacks,
 * which is what a wallpaper engine calls from {@code onVisibilityChanged(false)} and when its
 * surface is destroyed. Call the public methods from the thread that owns the surface, not from
 * the GL thread.
 */
public final class LkdRenderer {
    public static final String TAG = "LkdCore";

    private static final String VERT =
            "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;"
                    + "void main(){ vUv = aUv; gl_Position = vec4(aPos, 0.0, 1.0); }";
    private static final String FRAG =
            "precision mediump float; varying vec2 vUv; uniform sampler2D uTex;"
                    + "void main(){"
                    + "if (vUv.x < 0.0 || vUv.y < 0.0 || vUv.x > 1.0 || vUv.y > 1.0) gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);"
                    + "else gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0); }";

    private final HandlerThread thread;
    private final Handler handler;
    private final FrameClock clock = new FrameClock();
    private final Runnable tick = this::onTick;

    private volatile boolean released;
    private boolean paused = true;
    private boolean scheduled;
    private boolean dirty = true;
    private FrameSource source;
    private Fit.Crop crop = Fit.Crop.FIT;
    private Fit.Scale scale = Fit.Scale.LETTERBOX;
    private long periodNs = FrameClock.periodNs(LkdClip.DEFAULT_FPS);
    private int viewW = 1;
    private int viewH = 1;
    private int uploaded = -1;
    private int uploadedW;
    private int uploadedH;

    private Surface androidSurface;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private int windowW;
    private int windowH;
    private EGLConfig config;
    private int program;
    private int tex;
    private int aPos;
    private int aUv;
    private FloatBuffer quad;
    private ByteBuffer pixels;
    private byte[] frame;

    public LkdRenderer() {
        thread = new HandlerThread("lkd-render");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    public void setSource(FrameSource source, int fps) {
        onGl(() -> {
            this.source = source;
            periodNs = FrameClock.periodNs(fps);
            boolean hold = paused;
            clock.reset(System.nanoTime());
            if (hold) clock.pause(System.nanoTime());
            uploaded = -1;
            dirty = true;
            if (!paused) wake();
        });
    }

    public void setCrop(Fit.Crop crop) {
        onGl(() -> {
            this.crop = crop == null ? Fit.Crop.FIT : crop;
            dirty = true;
            clock.contentChanged();
            if (!paused) wake();
        });
    }

    /** Draws again at once, also a still. The scale it already has changes nothing. */
    public void setScale(Fit.Scale scale) {
        onGl(() -> {
            Fit.Scale next = scale == null ? Fit.Scale.LETTERBOX : scale;
            if (next == this.scale) return;
            this.scale = next;
            dirty = true;
            clock.contentChanged();
            if (!paused) wake();
        });
    }

    public void attach(Surface surface, int width, int height) {
        onGl(() -> attachGl(surface, width, height));
    }

    public void resize(int width, int height) {
        onGl(() -> {
            viewW = Math.max(1, width);
            viewH = Math.max(1, height);
            dirty = true;
            clock.contentChanged();
            if (!paused && window != EGL14.EGL_NO_SURFACE) wake();
        });
    }

    public void pause() {
        onGl(this::pauseGl);
    }

    public void resume() {
        onGl(() -> {
            if (released) return;
            clock.resume(System.nanoTime());
            paused = false;
            wake();
        });
    }

    /** Drops the window surface and waits until the GL thread has released it. */
    public void detach() {
        if (released) return;
        await(this::detachGl);
    }

    public void release() {
        if (released) return;
        released = true;
        await(() -> {
            pauseGl();
            destroyGl();
            handler.getLooper().quitSafely();
        });
    }

    private void onTick() {
        scheduled = false;
        if (released || paused || source == null) return;
        drawTick();
    }

    private void drawTick() {
        if (!ensureContext()) return;
        int count = source.frameCount();
        int sw = source.width();
        int sh = source.height();
        if (count <= 0 || sw <= 0 || sh <= 0) return;
        try {
            if (count <= 1) {
                if (!clock.stillSettled() || dirty) {
                    drawFrame(0);
                    clock.noteStillDrawn();
                    dirty = false;
                }
                return;
            }
            int index = clock.frameIndex(System.nanoTime(), count, periodNs);
            if (index != uploaded || dirty) {
                drawFrame(index);
                dirty = false;
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "draw failed: " + e.getMessage());
        }
        arm();
    }

    private void wake() {
        handler.removeCallbacks(tick);
        scheduled = false;
        handler.post(tick);
    }

    private void arm() {
        if (scheduled || paused || released || source == null || source.frameCount() <= 1) return;
        scheduled = true;
        handler.postDelayed(tick, clock.delayUntilNextMs(System.nanoTime(), periodNs));
    }

    private void pauseGl() {
        paused = true;
        clock.pause(System.nanoTime());
        handler.removeCallbacks(tick);
        scheduled = false;
    }

    private void attachGl(Surface surface, int width, int height) {
        if (released) return;
        viewW = Math.max(1, width);
        viewH = Math.max(1, height);
        if (surface == null || !surface.isValid()) {
            detachGl();
            return;
        }
        if (androidSurface == surface && window != EGL14.EGL_NO_SURFACE) {
            dirty = true;
            clock.contentChanged();
            if (!paused) wake();
            return;
        }
        destroyWindow();
        androidSurface = surface;
        dirty = true;
        uploaded = -1;
        clock.contentChanged();
        if (!paused) wake();
    }

    private void detachGl() {
        // The surface is gone, so stop drawing, but leave the pause flag alone. Visibility is a
        // separate call. A new surface while still resumed starts the clock again from attach.
        handler.removeCallbacks(tick);
        scheduled = false;
        destroyWindow();
        androidSurface = null;
    }

    private boolean ensureContext() {
        if (androidSurface == null || !androidSurface.isValid()) return false;
        if (display == EGL14.EGL_NO_DISPLAY) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) return false;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) return false;
            config = chooseConfig();
            if (config == null) return false;
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return false;
        }
        // A window has its next buffer waiting in the old size, and a still gets only one draw.
        if (windowW != viewW || windowH != viewH) destroyWindow();
        if (window == EGL14.EGL_NO_SURFACE) {
            window = EGL14.eglCreateWindowSurface(display, config, androidSurface, new int[]{EGL14.EGL_NONE}, 0);
            if (window == null || window == EGL14.EGL_NO_SURFACE) {
                Log.e(TAG, "no EGL window (" + Integer.toHexString(EGL14.eglGetError()) + ")");
                window = EGL14.EGL_NO_SURFACE;
                return false;
            }
            windowW = viewW;
            windowH = viewH;
            if (!EGL14.eglMakeCurrent(display, window, window, context)) return false;
            if (program == 0) initGl();
            dirty = true;
            uploaded = -1;
        }
        return program != 0 && tex != 0;
    }

    private EGLConfig chooseConfig() {
        int[] attrs = {
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] num = new int[1];
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, num, 0) || num[0] < 1) return null;
        return configs[0];
    }

    private void initGl() {
        program = link(VERT, FRAG);
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aUv = GLES20.glGetAttribLocation(program, "aUv");
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        tex = t[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void drawFrame(int index) {
        FrameSource src = source;
        if (src == null) return;
        int sw = src.width();
        int sh = src.height();
        int n = sw * sh * 3;
        if (frame == null || frame.length < n) frame = new byte[n];
        src.copyRgb(index, frame, 0);
        if (pixels == null || pixels.capacity() < n) {
            pixels = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
        }
        pixels.clear();
        pixels.put(frame, 0, n);
        pixels.position(0);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        // The first row of a top-down buffer becomes GL v = 0. Frame UVs use the same y-down
        // direction, so the quad below passes them through and the picture stays upright.
        if (uploaded < 0 || uploadedW != sw || uploadedH != sh) {
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, sw, sh, 0,
                    GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
            uploadedW = sw;
            uploadedH = sh;
        } else {
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, sw, sh,
                    GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
        }
        GLES20.glViewport(0, 0, viewW, viewH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        Fit.Quad q = Fit.place(sw, sh, viewW, viewH, crop, scale);
        putQuad(q);
        GLES20.glUseProgram(program);
        quad.position(0);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        quad.position(2);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        EGL14.eglSwapBuffers(display, window);
        uploaded = index;
    }

    private void putQuad(Fit.Quad q) {
        // Screen top (larger clip y) shows the window's top, which is the smaller image v.
        float[] d = {
                q.left, q.bottom, q.u0, q.v1,
                q.right, q.bottom, q.u1, q.v1,
                q.left, q.top, q.u0, q.v0,
                q.right, q.top, q.u1, q.v0
        };
        if (quad == null || quad.capacity() < d.length) {
            quad = ByteBuffer.allocateDirect(d.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        quad.clear();
        quad.put(d);
        quad.position(0);
    }

    private void destroyWindow() {
        if (display == EGL14.EGL_NO_DISPLAY) {
            window = EGL14.EGL_NO_SURFACE;
            return;
        }
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
        window = EGL14.EGL_NO_SURFACE;
        uploaded = -1;
    }

    private void destroyGl() {
        destroyWindow();
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (program != 0) GLES20.glDeleteProgram(program);
            if (tex != 0) GLES20.glDeleteTextures(1, new int[]{tex}, 0);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
        program = 0;
        tex = 0;
        context = EGL14.EGL_NO_CONTEXT;
        display = EGL14.EGL_NO_DISPLAY;
        androidSurface = null;
    }

    private void onGl(Runnable r) {
        if (released) return;
        if (Thread.currentThread() == thread) r.run();
        else if (thread.isAlive()) handler.post(r);
    }

    private void await(Runnable r) {
        if (Thread.currentThread() == thread) {
            r.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        handler.post(() -> {
            try {
                r.run();
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) Log.w(TAG, "GL thread did not finish in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int link(String vert, String frag) {
        int v = shader(GLES20.GL_VERTEX_SHADER, vert);
        int f = shader(GLES20.GL_FRAGMENT_SHADER, frag);
        if (v == 0 || f == 0) return 0;
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        if (ok[0] == 0) {
            Log.e(TAG, "shader link: " + GLES20.glGetProgramInfoLog(p));
            GLES20.glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
            GLES20.glDeleteShader(s);
            return 0;
        }
        return s;
    }
}
