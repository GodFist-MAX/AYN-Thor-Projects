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
 * One screen's .lkd animation, drawn by the GPU on a surface that sits behind the window.
 * The view is not focusable and does not take touches: the WebView (XMB, and the Digivice wheel
 * once that page is present) and any widget host added after the WebView stay in front, and a
 * scroll of the page cannot move this surface.
 *
 * Top screen is display 0, 1920×1080. Span mode, when the user asks for both screens, treats one
 * frame as a 1920×2160 picture: the top shows the upper 1920×1080 and the bottom (1240×1080,
 * display 4 on the Thor) shows a centered 1240-wide window of the lower half, so the two panels
 * share one picture the way a dual-screen wallpaper laid across both screens does.
 */
final class LkdLayer {
    enum Crop { COVER, SPAN_TOP, SPAN_BOTTOM }

    private static final int TOP_W = 1920, TOP_H = 1080, BOT_W = 1240, BOT_H = 1080;

    private final FrameLayout root;
    private LkdSurface surface;
    private final Painter painter = new Painter();
    private boolean glPaused = true;
    private boolean attached;

    LkdLayer(Context context, FrameLayout root) {
        this.root = root;
        surface = new LkdSurface(context);
        surface.setEGLContextClientVersion(2);
        surface.setPreserveEGLContextOnPause(true);
        surface.setRenderer(painter);
        surface.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        // Behind the WebView and behind a widget board added after it. addView(0) is the back.
        root.addView(surface, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        attached = true;
        glPaused = false;
    }

    /** Hides the surface without dropping the GL context, so the page underneath is opaque again. */
    void show(LkdFile clip, Crop crop, float dim) {
        if (surface == null) return;
        painter.set(clip, crop, dim);
        boolean on = clip != null;
        surface.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) wake();
        else sleep();
        if (on) surface.requestRender();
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
        private static final String FRAG =
                "precision mediump float; varying vec2 vUv; uniform sampler2D uTex; uniform float uDim; uniform float uGlow; uniform vec2 uPx;"
                        + "void main(){"
                        // The BMP stores BGR. Swap on the GPU so red and blue match the clip.
                        + "vec3 c = texture2D(uTex, vUv).bgr;"
                        + "if (uGlow > 0.5) {"
                        + "vec3 b = texture2D(uTex, vUv+vec2(uPx.x,0.0)).bgr + texture2D(uTex, vUv-vec2(uPx.x,0.0)).bgr"
                        + "+ texture2D(uTex, vUv+vec2(0.0,uPx.y)).bgr + texture2D(uTex, vUv-vec2(0.0,uPx.y)).bgr;"
                        + "c = min(vec3(1.0), c + b * 0.12); }"
                        + "gl_FragColor = vec4(c * uDim, 1.0); }";

        private volatile LkdFile clip;
        private volatile Crop mode = Crop.COVER;
        private volatile float dim = 1f;
        private int viewW = 1920, viewH = 1080;
        private LkdFile uploaded;
        private int uploadedFrame = -1;
        private int program, tex, aPos, aUv, uDim, uGlow, uPx;
        private FloatBuffer quad;
        private ByteBuffer pixels;
        private boolean ready;

        void set(LkdFile clip, Crop crop, float dim) {
            this.clip = clip;
            this.mode = crop == null ? Crop.COVER : crop;
            this.dim = dim < 0.15f ? 0.15f : (dim > 1f ? 1f : dim);
            if (clip == null) {
                uploaded = null;
                uploadedFrame = -1;
            }
        }

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            program = link(VERT, FRAG);
            aPos = GLES20.glGetAttribLocation(program, "aPos");
            aUv = GLES20.glGetAttribLocation(program, "aUv");
            uDim = GLES20.glGetUniformLocation(program, "uDim");
            uGlow = GLES20.glGetUniformLocation(program, "uGlow");
            uPx = GLES20.glGetUniformLocation(program, "uPx");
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
            ready = program != 0 && tex != 0;
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int width, int height) {
            viewW = Math.max(1, width);
            viewH = Math.max(1, height);
            GLES20.glViewport(0, 0, viewW, viewH);
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            LkdFile c = clip;
            if (!ready || c == null) return;
            int index = LkdDirector.frameNow(c);
            if (c != uploaded || index != uploadedFrame) upload(c, index);
            if (uploaded == null) return;
            fit(c);
            GLES20.glUseProgram(program);
            quad.position(0);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
            quad.position(2);
            GLES20.glEnableVertexAttribArray(aUv);
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glUniform1f(uDim, dim);
            GLES20.glUniform1f(uGlow, c.height <= 80 ? 1f : 0f);
            GLES20.glUniform2f(uPx, 1f / c.width, 1f / c.height);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        private void upload(LkdFile c, int index) {
            int n = c.frameBytes();
            if (pixels == null || pixels.capacity() < n) {
                pixels = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
            }
            pixels.clear();
            // GL reads the first row as the bottom of the texture. Flip so the picture stays upright.
            int row = c.width * 3;
            int base = index * n;
            for (int y = c.height - 1; y >= 0; y--) pixels.put(c.rgb, base + y * row, row);
            pixels.position(0);
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            if (uploaded == null || uploaded.width != c.width || uploaded.height != c.height) {
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, c.width, c.height, 0,
                        GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
            } else {
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, c.width, c.height,
                        GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels);
            }
            uploaded = c;
            uploadedFrame = index;
        }

        /** Contain a wide clip; cover the rest. Span uses one 1920×2160 picture. */
        private void fit(LkdFile c) {
            Crop crop = mode;
            LkdFit place;
            if (crop == Crop.SPAN_TOP) place = LkdFit.place(c.width, c.height, 0, 0, TOP_W, TOP_H, TOP_W, TOP_H + BOT_H);
            else if (crop == Crop.SPAN_BOTTOM) {
                place = LkdFit.place(c.width, c.height, (TOP_W - BOT_W) / 2f, TOP_H, BOT_W, BOT_H, TOP_W, TOP_H + BOT_H);
            } else place = LkdFit.place(c.width, c.height, 0, 0, viewW, viewH, viewW, viewH);
            if (!place.draws) {
                quad(0, 0, 0, 0, 0, 0, 0, 0);
                return;
            }
            // Texture v grows upward after the row flip, so the window's top is the larger v.
            float top = 1f - place.v0, bot = 1f - place.v1;
            quad(place.ndcL, place.ndcB, place.ndcR, place.ndcT, place.u0, bot, place.u1, top);
        }

        private void quad(float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1) {
            float[] d = {
                    x0, y0, u0, v0,
                    x1, y0, u1, v0,
                    x0, y1, u0, v1,
                    x1, y1, u1, v1
            };
            if (quad == null) quad = ByteBuffer.allocateDirect(d.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            quad.clear();
            quad.put(d).position(0);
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
