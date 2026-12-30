package dev.crosswave.launcher;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * One screen's .lkd animation, drawn by the GPU on a surface that sits behind the window and fills
 * it from edge to edge. The view is not focusable and does not take touches: the WebView (XMB, and
 * the Digivice wheel once that page is present) and any widget host added after the WebView stay in
 * front, and a scroll of the page cannot move this surface.
 *
 * Top screen is display 0, 1920×1080. Span mode, when the user asks for both screens, treats one
 * frame as a 1920×2160 picture: the top shows the upper 1920×1080 and the bottom (1240×1080,
 * display 4 on the Thor) shows a centered 1240-wide window of the lower half, so the two panels
 * share one picture the way a dual-screen wallpaper laid across both screens does.
 */
final class LkdLayer {
    private final FrameLayout root;
    private LkdSurface surface;
    private final Painter painter = new Painter();
    private boolean glPaused = true;
    private boolean attached;
    private LkdFile clip;
    private LkdFit.Part part;
    private boolean crop;

    LkdLayer(Context context, FrameLayout root) {
        this.root = root;
        surface = new LkdSurface(context);
        surface.setEGLContextClientVersion(2);
        // One flat picture has no use for a depth buffer.
        surface.setEGLConfigChooser(false);
        surface.setPreserveEGLContextOnPause(true);
        surface.setRenderer(painter);
        surface.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        // Behind the WebView and behind a widget board added after it. addView(0) is the back.
        root.addView(surface, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addOnLayoutChangeListener((v, l, t, r, b, wasL, wasT, wasR, wasB) -> {
            if (r - l != wasR - wasL || b - t != wasB - wasT) root.post(this::place);
        });
        attached = true;
        glPaused = false;
    }

    /**
     * Fills this screen with its part of clip. Without a clip it hides the surface but keeps the GL
     * context, so the page underneath is opaque again.
     */
    void show(LkdFile clip, LkdFit.Part part, boolean crop, float dim) {
        if (surface == null) return;
        this.clip = clip;
        this.part = part;
        this.crop = crop;
        painter.set(clip, dim);
        place();
        boolean on = clip != null;
        surface.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) wake();
        else sleep();
        if (on) surface.requestRender();
    }

    /** Puts the clip on the whole screen. The screen's size is not known before its first layout. */
    private void place() {
        int w = root.getWidth(), h = root.getHeight();
        if (surface == null || clip == null || w <= 0 || h <= 0) return;
        LkdFit fit = LkdFit.of(part, crop, clip.width, clip.height, w, h);
        painter.place(fit);
        surface.getHolder().setFixedSize(w, fit.rows);
        surface.requestRender();
    }

    void present() {
        if (surface != null && surface.getVisibility() == View.VISIBLE && !glPaused) surface.requestRender();
    }

    void sleep() {
        if (surface == null || glPaused) return;
        glPaused = true;
        surface.onPause();
    }

    void wake() {
        if (surface == null || !glPaused || surface.getVisibility() != View.VISIBLE) return;
        glPaused = false;
        surface.onResume();
    }

    void destroy() {
        sleep();
        if (attached && surface != null) root.removeView(surface);
        attached = false;
        surface = null;
    }

    /** A GL surface that never accepts a touch, a scroll, or focus. The views in front of it do. */
    private static final class LkdSurface extends GLSurfaceView {
        LkdSurface(Context context) {
            super(context);
            setClickable(false);
            setFocusable(false);
            setFocusableInTouchMode(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        public boolean onGenericMotionEvent(MotionEvent event) {
            return false;
        }
    }

    private static final class Painter implements GLSurfaceView.Renderer {
        private static final String VERT =
                "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;"
                        + "void main(){ vUv = aUv; gl_Position = vec4(aPos, 0.0, 1.0); }";
        // The BMP stores BGR. Swap on the GPU so red and blue match the clip.
        private static final String FRAG =
                "precision mediump float; varying highp vec2 vUv; uniform sampler2D uTex; uniform float uDim;"
                        + "void main(){ gl_FragColor = vec4(texture2D(uTex, vUv).bgr * uDim, 1.0); }";

        private volatile LkdFile clip;
        private volatile FloatBuffer quad;
        private volatile float dim = 1f;
        private LkdFile uploaded;
        private int uploadedFrame = -1;
        /** The texture's size. Only the GL thread uses it: `uploaded` can be cleared from the main thread at any time. */
        private int texW, texH;
        private int program, tex, aPos, aUv, uDim;
        private ByteBuffer pixels;
        private boolean ready;

        void set(LkdFile clip, float dim) {
            this.clip = clip;
            this.dim = dim < 0.15f ? 0.15f : (dim > 1f ? 1f : dim);
            if (clip == null) {
                uploaded = null;
                uploadedFrame = -1;
            }
        }

        /** The four corners of the surface, each with its point in the frame. The frame's top row is v 0. */
        void place(LkdFit fit) {
            float[] corners = {
                    -1, -1, fit.left, fit.bottom,
                    1, -1, fit.right, fit.bottom,
                    -1, 1, fit.left, fit.top,
                    1, 1, fit.right, fit.top
            };
            FloatBuffer q = ByteBuffer.allocateDirect(corners.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            q.put(corners);
            quad = q;
        }

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            program = link(VERT, FRAG);
            aPos = GLES20.glGetAttribLocation(program, "aPos");
            aUv = GLES20.glGetAttribLocation(program, "aUv");
            uDim = GLES20.glGetUniformLocation(program, "uDim");
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            tex = t[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            uploaded = null;
            uploadedFrame = -1;
            texW = texH = 0;
            ready = program != 0 && tex != 0;
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int width, int height) {
            GLES20.glViewport(0, 0, width, height);
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            LkdFile c = clip;
            FloatBuffer q = quad;
            if (!ready || c == null || q == null) return;
            int index = LkdDirector.frameNow(c);
            if (c != uploaded || index != uploadedFrame) upload(c, index);
            GLES20.glUseProgram(program);
            q.position(0);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, q);
            q.position(2);
            GLES20.glEnableVertexAttribArray(aUv);
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, q);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glUniform1f(uDim, dim);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        private void upload(LkdFile c, int index) {
            int n = c.frameBytes();
            if (pixels == null || pixels.capacity() < n) {
                pixels = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
            }
            pixels.clear();
            pixels.put(c.rgb, index * n, n).position(0);
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            if (texW != c.width || texH != c.height) {
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, c.width, c.height, 0,
                        GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
            } else {
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, c.width, c.height,
                        GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
            }
            texW = c.width;
            texH = c.height;
            uploaded = c;
            uploadedFrame = index;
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
            return ok[0] == 0 ? 0 : p;
        }

        private static int shader(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            return ok[0] == 0 ? 0 : s;
        }
    }
}
