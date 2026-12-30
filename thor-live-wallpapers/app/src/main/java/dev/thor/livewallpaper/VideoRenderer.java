package dev.thor.livewallpaper;

import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import dev.thor.lkd.Fit;
import dev.thor.lkd.FrameClock;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Plays a video into a {@link Surface} with MediaCodec. Frames go to a SurfaceTexture, and
 * {@link Fit} places them as it does every other picture. Extra frames inside the 30 or 60 fps
 * cap are dropped. The pump sleeps until the next frame is due.
 */
final class VideoRenderer {
    private static final String TAG = "ThorWallpaper";
    private static final String VERT =
            "attribute vec4 aPos; attribute vec2 aUv; uniform mat4 uST; varying vec2 vUv; varying vec2 vRaw;"
                    + "void main(){ gl_Position = aPos; vRaw = aUv; vUv = (uST * vec4(aUv, 0.0, 1.0)).xy; }";
    private static final String FRAG =
            "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float; varying vec2 vUv; varying vec2 vRaw; uniform samplerExternalOES uTex;"
                    + "void main(){ if (vRaw.x < 0.0 || vRaw.y < 0.0 || vRaw.x > 1.0 || vRaw.y > 1.0)"
                    + " gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); else gl_FragColor = texture2D(uTex, vUv); }";

    private final HandlerThread thread = new HandlerThread("thor-video");
    private final Handler handler;
    private final float[] stMatrix = new float[16];
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final Runnable pump = this::pump;

    private volatile boolean released;
    private boolean paused = true;
    private boolean playing;
    private File file;
    private int fps = 30;
    private long periodNs = FrameClock.periodNs(30);
    private Fit.Crop crop = Fit.Crop.FIT;
    private Fit.Scale scale = Fit.Scale.STRETCH;
    private int viewW = 1;
    private int viewH = 1;
    private int videoW = 16;
    private int videoH = 9;
    private long resumeUs;
    private long lastPresent;
    private int held = -1;
    private long heldAt;
    private boolean inputEos;

    private Surface androidSurface;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private int windowW;
    private int windowH;
    private EGLConfig config;
    private int program;
    private int aPos;
    private int aUv;
    private int uST;
    private int oesTex;
    private boolean glReady;
    private SurfaceTexture surfaceTexture;
    private Surface decoderSurface;
    private MediaExtractor extractor;
    private MediaCodec codec;
    private FloatBuffer quad;

    VideoRenderer() {
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    void setFile(File file, int fps) {
        onGl(() -> {
            stopDecoder();
            this.file = file;
            this.fps = Assignments.otherFps(fps);
            periodNs = FrameClock.periodNs(this.fps);
            resumeUs = 0;
            if (!paused) maybeStart();
        });
    }

    void setCrop(Fit.Crop crop) {
        onGl(() -> this.crop = crop == null ? Fit.Crop.FIT : crop);
    }

    void setScale(Fit.Scale scale) {
        onGl(() -> this.scale = scale);
    }

    void attach(Surface surface, int width, int height) {
        onGl(() -> {
            viewW = Math.max(1, width);
            viewH = Math.max(1, height);
            if (surface == null || !surface.isValid()) {
                detachGl();
                return;
            }
            if (androidSurface != surface) {
                destroyWindow();
                androidSurface = surface;
            }
            if (!paused) maybeStart();
        });
    }

    void resize(int width, int height) {
        onGl(() -> {
            viewW = Math.max(1, width);
            viewH = Math.max(1, height);
        });
    }

    void pause() {
        onGl(() -> {
            paused = true;
            playing = false;
            handler.removeCallbacks(pump);
        });
    }

    void resume() {
        onGl(() -> {
            if (released) return;
            paused = false;
            maybeStart();
        });
    }

    void detach() {
        if (released) return;
        await(this::detachGl);
    }

    void release() {
        if (released) return;
        released = true;
        await(() -> {
            paused = true;
            playing = false;
            handler.removeCallbacks(pump);
            stopDecoder();
            destroyGl();
            handler.getLooper().quitSafely();
        });
    }

    private void maybeStart() {
        if (paused || file == null || androidSurface == null || !androidSurface.isValid()) return;
        if (!ensureContext()) return;
        if (codec == null && !startDecoder()) return;
        if (!playing) {
            playing = true;
            lastPresent = System.nanoTime() - periodNs;
            handler.post(pump);
        }
    }

    private boolean startDecoder() {
        stopDecoder();
        extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int track = -1;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    track = i;
                    break;
                }
            }
            if (track < 0) throw new IllegalStateException("no video track");
            extractor.selectTrack(track);
            if (resumeUs > 0) extractor.seekTo(resumeUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaFormat format = extractor.getTrackFormat(track);
            readSize(format);
            oesTex = genOes();
            surfaceTexture = new SurfaceTexture(oesTex);
            surfaceTexture.setDefaultBufferSize(Math.max(2, videoW), Math.max(2, videoH));
            decoderSurface = new Surface(surfaceTexture);
            String mime = format.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, decoderSurface, null, 0);
            codec.start();
            inputEos = false;
            held = -1;
            return true;
        } catch (Exception e) {
            Log.e(TAG, "video will not play: " + e.getMessage());
            stopDecoder();
            return false;
        }
    }

    private void pump() {
        if (!playing || codec == null) return;
        try {
            feed();
            long now = System.nanoTime();
            for (int n = 0; n < 8; n++) {
                if (held >= 0 && now >= heldAt) presentHeld();
                if (held >= 0) break;
                int out = codec.dequeueOutputBuffer(info, 0);
                if (out == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    readSize(codec.getOutputFormat());
                    continue;
                }
                if (out < 0) continue;
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    codec.releaseOutputBuffer(out, false);
                    loop();
                    continue;
                }
                long deadline = lastPresent + periodNs;
                if (now >= deadline) {
                    codec.releaseOutputBuffer(out, true);
                    drawPresented();
                    lastPresent = now;
                } else if (held < 0) {
                    held = out;
                    heldAt = deadline;
                } else {
                    codec.releaseOutputBuffer(held, false);
                    held = out;
                    heldAt = deadline;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "video stopped: " + e.getMessage());
            stopDecoder();
            playing = false;
            return;
        }
        if (!playing) return;
        long delay = Math.max(1, periodNs / 1_000_000L);
        if (held >= 0) delay = Math.max(1, Math.min(delay, (heldAt - System.nanoTime()) / 1_000_000L));
        handler.postDelayed(pump, delay);
    }

    private void presentHeld() {
        codec.releaseOutputBuffer(held, true);
        held = -1;
        drawPresented();
        lastPresent = System.nanoTime();
    }

    private void drawPresented() {
        surfaceTexture.updateTexImage();
        surfaceTexture.getTransformMatrix(stMatrix);
        draw();
    }

    private void feed() {
        for (int n = 0; n < 4 && !inputEos; n++) {
            int in = codec.dequeueInputBuffer(0);
            if (in < 0) return;
            ByteBuffer buf = codec.getInputBuffer(in);
            if (buf == null) return;
            buf.clear();
            int size = extractor.readSampleData(buf, 0);
            if (size < 0) {
                codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                inputEos = true;
                return;
            }
            codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
            extractor.advance();
        }
    }

    private void loop() {
        held = -1;
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        codec.flush();
        inputEos = false;
        resumeUs = 0;
        lastPresent = System.nanoTime() - periodNs;
    }

    private void draw() {
        GLES20.glViewport(0, 0, viewW, viewH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        Fit.Quad q = Fit.place(videoW, videoH, viewW, viewH, crop, scale);
        putQuad(q);
        GLES20.glUseProgram(program);
        GLES20.glUniformMatrix4fv(uST, 1, false, stMatrix, 0);
        quad.position(0);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        quad.position(2);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        EGL14.eglSwapBuffers(display, window);
    }

    private void putQuad(Fit.Quad q) {
        // Fit counts v from the top of the picture, and SurfaceTexture's matrix wants it from the bottom.
        float top = 1f - q.v0;
        float bottom = 1f - q.v1;
        float[] d = {
                q.left, q.bottom, q.u0, bottom,
                q.right, q.bottom, q.u1, bottom,
                q.left, q.top, q.u0, top,
                q.right, q.top, q.u1, top
        };
        if (quad == null || quad.capacity() < d.length) {
            quad = ByteBuffer.allocateDirect(d.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        quad.clear();
        quad.put(d);
        quad.position(0);
    }

    private void readSize(MediaFormat format) {
        if (format.containsKey(MediaFormat.KEY_WIDTH)) videoW = format.getInteger(MediaFormat.KEY_WIDTH);
        if (format.containsKey(MediaFormat.KEY_HEIGHT)) videoH = format.getInteger(MediaFormat.KEY_HEIGHT);
        if (format.containsKey("crop-right") && format.containsKey("crop-left")
                && format.containsKey("crop-bottom") && format.containsKey("crop-top")) {
            videoW = format.getInteger("crop-right") - format.getInteger("crop-left") + 1;
            videoH = format.getInteger("crop-bottom") - format.getInteger("crop-top") + 1;
        }
        int rot = format.containsKey(MediaFormat.KEY_ROTATION) ? format.getInteger(MediaFormat.KEY_ROTATION) : 0;
        if (rot == 90 || rot == 270) {
            int swap = videoW;
            videoW = videoH;
            videoH = swap;
        }
        if (videoW < 1) videoW = 16;
        if (videoH < 1) videoH = 9;
    }

    private int genOes() {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0]);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return t[0];
    }

    private boolean ensureContext() {
        if (androidSurface == null || !androidSurface.isValid()) return false;
        if (display == EGL14.EGL_NO_DISPLAY) {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) return false;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) return false;
            int[] attrs = {
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] num = new int[1];
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, num, 0) || num[0] < 1) return false;
            config = configs[0];
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            if (context == null || context == EGL14.EGL_NO_CONTEXT) return false;
        }
        // A window has its next buffer waiting in the old size.
        if (windowW != viewW || windowH != viewH) destroyWindow();
        if (window == EGL14.EGL_NO_SURFACE) {
            window = EGL14.eglCreateWindowSurface(display, config, androidSurface, new int[]{EGL14.EGL_NONE}, 0);
            if (window == null || window == EGL14.EGL_NO_SURFACE) {
                window = EGL14.EGL_NO_SURFACE;
                Log.e(TAG, "video has no EGL window");
                return false;
            }
            windowW = viewW;
            windowH = viewH;
            if (!EGL14.eglMakeCurrent(display, window, window, context)) return false;
            if (!glReady) {
                program = link(VERT, FRAG);
                aPos = GLES20.glGetAttribLocation(program, "aPos");
                aUv = GLES20.glGetAttribLocation(program, "aUv");
                uST = GLES20.glGetUniformLocation(program, "uST");
                glReady = program != 0;
            }
        } else if (!EGL14.eglMakeCurrent(display, window, window, context)) {
            return false;
        }
        return glReady;
    }

    private void detachGl() {
        playing = false;
        handler.removeCallbacks(pump);
        stopDecoder();
        destroyWindow();
        androidSurface = null;
    }

    private void stopDecoder() {
        held = -1;
        if (codec != null) {
            try {
                codec.stop();
            } catch (Exception ignored) {
                // already stopped
            }
            try {
                codec.release();
            } catch (Exception ignored) {
                // already released
            }
            codec = null;
        }
        if (extractor != null) {
            extractor.release();
            extractor = null;
        }
        if (decoderSurface != null) {
            decoderSurface.release();
            decoderSurface = null;
        }
        if (surfaceTexture != null) {
            surfaceTexture.release();
            surfaceTexture = null;
        }
        if (oesTex != 0) {
            GLES20.glDeleteTextures(1, new int[]{oesTex}, 0);
            oesTex = 0;
        }
    }

    private void destroyWindow() {
        if (display == EGL14.EGL_NO_DISPLAY) {
            window = EGL14.EGL_NO_SURFACE;
            return;
        }
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
        window = EGL14.EGL_NO_SURFACE;
    }

    private void destroyGl() {
        destroyWindow();
        if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
        }
        context = EGL14.EGL_NO_CONTEXT;
        display = EGL14.EGL_NO_DISPLAY;
        glReady = false;
        program = 0;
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
            if (!latch.await(2, TimeUnit.SECONDS)) Log.w(TAG, "video thread did not finish in time");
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
            Log.e(TAG, "video shader: " + GLES20.glGetProgramInfoLog(p));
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
            Log.e(TAG, "video shader: " + GLES20.glGetShaderInfoLog(s));
            GLES20.glDeleteShader(s);
            return 0;
        }
        return s;
    }
}
