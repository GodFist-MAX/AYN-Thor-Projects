package dev.crosswave.launcher;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.File;

/**
 * The bottom screen's home: a touch companion that follows the selection on the top screen.
 * Registered as SECONDARY_HOME, so the system starts it on the second display while Crosswave
 * is the default home. Controller input that lands here is passed to the top screen's menu,
 * or, while a game or app covers the menu, the focus goes back up to it.
 */
public class BottomActivity extends Activity {
    private FramePacer root;
    private WallLayer wall;
    private WebView web;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** Whether this is the system's top resumed activity: this screen holds the system-wide key focus. */
    private boolean topResumed;
    /** Started and not stopped: this companion, not another launcher's, is what the bottom screen shows. */
    private volatile boolean showing;
    /** Holds the page while it lies over a game's lower screen, or null while it's in this activity as usual. */
    private volatile WindowManager over;
    /** From when on another app in front ends that (elapsed realtime), and for how many seconds the page hasn't answered. */
    private long overSince;
    private int silent;
    private final Runnable guard = this::guard, appear = this::appear, lower = this::lower;
    /** When a finger last went down on this page. */
    long touchedAt;
    private long focusReturnedAt;
    private final Runnable refocus = this::returnFocus;
    /**
     * Another launcher's companion took this screen while Crosswave's menu is up (Home down here while Crosswave
     * isn't the default home, or the Thor's dual-screen panel): take it back. Not when something Crosswave or
     * the user opened down here covers it.
     */
    private final Runnable reclaim = () -> {
        MainActivity m = App.I.top;
        if (showing || m == null || !App.I.topVisible || App.I.gameBottom || isFinishing()) return;
        if (Screens.homeInFront(this)) m.ensureBottom();
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false);
        root = new FramePacer(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        wall = new WallLayer(this, root);
        wall.whenInactive(this::backdrop);
        applyPerf();
        createWebView();
        hideSystemUi();
        // After an update MainActivity.ensureBottom starts the companion as an ordinary task, and Home
        // on this screen later starts the system's own home task: keep only the newest.
        BottomActivity old = App.I.bottom;
        App.I.bottom = this;
        if (old != null && old != this) {
            old.lower();
            old.finish();
        }
        LkdDirector.bindBottom(this, root);
        updateFocusable();
    }

    void applyPerf() {
        root.apply(this, App.I.menuFps());
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void createWebView() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        web = new WebView(this);
        backdrop();
        web.setDefaultFocusHighlightEnabled(false);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new BottomBridge(this), "NativeB");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !"127.0.0.1".equals(r.getUrl().getHost());
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Log.w(App.TAG, "bottom WebView renderer gone; recreating");
                CoroBugs.rendererGone(BottomActivity.this, "bottom", d.didCrash());
                h.post(() -> {
                    lower();
                    createWebView();
                });
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i(App.TAG, "bottom js " + m.messageLevel() + ": " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        load();
    }

    void load() {
        LocalServer srv = App.I.server;
        web.loadUrl(srv.url("/app/bottom.html?t=" + srv.token));
    }

    void js(String code) {
        h.post(() -> {
            if (web != null) web.evaluateJavascript(code, null);
        });
    }

    void push(String json) {
        js("window.Bottom&&Bottom.update(" + json + ")");
    }

    boolean isShowing() {
        return showing;
    }

    private File savedWall;
    private boolean savedVideo;
    private volatile boolean pioneerOn;

    boolean raised() {
        return over != null;
    }

    /**
     * Puts the page over a game's lower screen, which Android draws over every app down here. This activity can also be
     * behind another app then. The game keeps running and keeps the controller. What comes to the front in the next grace
     * milliseconds belongs to the start of this page.
     */
    void raise(int grace) {
        if (over != null) return;
        WindowManager.LayoutParams p = App.I.edge.page();
        setContentView(new View(this));
        // In another window the page has to draw itself again. Until then it would be black, so the game stays in view.
        hide(true);
        h.postDelayed(appear, 500);
        WindowManager w;
        try {
            w = createWindowContext(p.type, null).getSystemService(WindowManager.class);
            w.addView(root, p);
        } catch (RuntimeException e) {
            Log.w(App.TAG, "could not go over the game: " + e);
            setContentView(root);
            appear();
            return;
        }
        over = w;
        overSince = SystemClock.elapsedRealtime() + grace;
        silent = 0;
        h.postDelayed(guard, 1000);
        run(true);
        // This runs after the window's first frame. Before that, the WebView wouldn't wait for its picture.
        root.post(() -> {
            if (over != w) return;
            boolean[] changed = new boolean[1];
            web.evaluateJavascript("window.Bottom&&Bottom.setOver(true)", v -> changed[0] = true);
            appearDrawn(w, changed);
        });
    }

    /** Takes everything in this page out of view. A surface behind the page doesn't fade with it, so that one moves aside. */
    private void hide(boolean on) {
        root.setAlpha(on ? 0 : 1);
        wall.hold(on);
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (!(v instanceof SurfaceView)) continue;
            v.setTranslationX(on ? 1e5f : 0);
            v.setBackground(null);
        }
    }

    /** Shows the page once the WebView has drawn it. Before the page has changed, the WebView says so too early, so then it's asked again. */
    private void appearDrawn(WindowManager w, boolean[] changed) {
        web.postVisualStateCallback(0, new WebView.VisualStateCallback() {
            @Override
            public void onComplete(long id) {
                // After the time limit, the page is there already.
                if (over != w || root.getAlpha() == 1) return;
                if (changed[0]) appear();
                else appearDrawn(w, changed);
            }
        });
    }

    private void appear() {
        h.removeCallbacks(appear);
        hide(false);
        App.I.edge.refresh();
    }

    /** Takes the page back into this activity, so the game's lower screen shows again. */
    void lower() {
        if (over == null) return;
        h.removeCallbacks(guard);
        h.removeCallbacks(lower);
        try {
            over.removeViewImmediate(root);
        } catch (RuntimeException e) {
            Log.w(App.TAG, "the page was no longer over the game: " + e);
        }
        over = null;
        setContentView(root);
        appear();
        run(showing);
        js("window.Bottom&&Bottom.setOver(false)");
    }

    /**
     * The same when the game has probably ended. Without its lower screen this activity would be black until the page has
     * drawn itself here, so Android fades the window's last picture out over it.
     */
    void fade() {
        if (over == null) return;
        if (!showing) {
            lower();
            return;
        }
        wall.hold(true);
        for (int i = 0; i < root.getChildCount(); i++) {
            if (root.getChildAt(i) instanceof SurfaceView) paint((SurfaceView) root.getChildAt(i));
        }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) root.getLayoutParams();
        p.windowAnimations = android.R.style.Animation_Toast;
        over.updateViewLayout(root, p);
        // That and the last picture take a moment to arrive.
        h.postDelayed(lower, 100);
    }

    /**
     * A surface behind the page goes the moment its window does, while the window's last picture still fades out. So what it
     * shows is painted into that picture. A theme's video is hidden by now, its first picture is in the window already.
     */
    private void paint(SurfaceView v) {
        if (v.getVisibility() != View.VISIBLE || !v.getHolder().getSurface().isValid()) return;
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        PixelCopy.request(v, b, result -> {
            if (result == PixelCopy.SUCCESS && over != null) v.setBackground(new BitmapDrawable(getResources(), b));
        }, h);
    }

    /** Gives the game's lower screen back once another app is in front, or when the page hangs and its X would do nothing. */
    private void guard() {
        long since = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - overSince);
        if (Screens.otherInFront(this, since) || ++silent > 5) {
            fade();
            return;
        }
        if (web != null) web.evaluateJavascript("!!window.Bottom", v -> {
            if ("true".equals(v)) silent = 0;
        });
        h.postDelayed(guard, 1000);
    }

    private void run(boolean on) {
        if (web != null) {
            if (on) web.onResume();
            else web.onPause();
        }
        if (on) wall.resume();
        else wall.pause();
    }

    /** The tabs or a home button asked for this page. */
    void called() {
        if (!App.I.asked.get().isEmpty()) {
            js("window.Bottom&&Bottom.asked()");
            return;
        }
        js("window.Bottom&&Bottom.onHome()");
        MainActivity m = App.I.top;
        if (m != null && App.I.topVisible) m.js("window.CB&&CB.onHome()");
    }

    /** The theme's moving wallpaper (a video or GIF file) behind the page, or null; from the page through BottomBridge.wall. */
    void setWall(File f, boolean video) {
        savedWall = f;
        savedVideo = video;
        if (pioneerOn) wall.show(null, false);
        else wall.show(f, video);
        backdrop();
    }

    /**
     * Span puts the shared .lkd on this screen. The theme's own moving wallpaper has to stop, or it
     * keeps a second surface in front of the animation.
     */
    void pioneer(boolean on) {
        pioneerOn = on;
        if (on) wall.show(null, false);
        else wall.show(savedWall, savedVideo);
        backdrop();
        js("window.Bottom&&Bottom.live(" + on + ")");
    }

    /** Whether the shared .lkd is on this screen. */
    boolean live() {
        return pioneerOn;
    }

    /** The page is transparent over a surface that draws the background, and black over none. */
    private void backdrop() {
        if (web != null) web.setBackgroundColor(pioneerOn || wall.active() ? Color.TRANSPARENT : Color.BLACK);
    }

    /**
     * While a game runs on the top screen this window must not take input focus, or a touch on
     * the bottom screen would leave the game without controller input. It stays focusable while
     * the menu is up, and while this screen holds the system-wide focus anyway (the Thor's
     * dual-screen panel was touched, Home was pressed down here, or Crosswave restarted): an
     * unfocusable home activity on the focused display swallows all keys, and after 5 seconds
     * the system reports Crosswave as not responding.
     */
    void updateFocusable() {
        h.post(() -> {
            if (App.I.topVisible || topResumed) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            else getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        });
    }

    /**
     * Gives the system-wide focus back to the game or app covering the menu, once this screen
     * holds it and nothing else down here takes keys. Not while the top screen is off: an
     * activity started there then can't take the focus, and keys would wait for it instead.
     */
    private void returnFocus() {
        if (App.I.topVisible || !topResumed || !hasWindowFocus() || !Screens.topOn(this)) return;
        long now = SystemClock.uptimeMillis();
        if (now - focusReturnedAt < 1000) return;
        focusReturnedAt = now;
        try {
            startActivity(new Intent(this, FocusActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NO_USER_ACTION), Screens.top());
        } catch (Exception e) {
            Log.w(App.TAG, "could not give the top screen its focus back: " + e);
        }
    }

    @Override
    public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        topResumed = top;
        updateFocusable();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchedAt = e.getEventTime();
            App.I.edge.touched();
            if (App.I.topVisible) App.I.bottomFocus = true;
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        App.I.bottomFocus = true;
        MainActivity m = App.I.top;
        if (m != null && App.I.topVisible && m.handleKey(e)) return true;
        int code = e.getKeyCode();
        if (!App.I.topVisible && MainActivity.map(code) != null && !KeyEvent.isMediaSessionKey(code)) {
            // The controller belongs to the game or app up there; it mustn't press anything on this page.
            if (e.getAction() == KeyEvent.ACTION_DOWN) returnFocus();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        MainActivity m = App.I.top;
        if (m != null && App.I.topVisible && m.handleMotion(e)) return true;
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public void onBackPressed() {
        // Back from a controller is forwarded in dispatchKeyEvent; a home screen never closes.
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i != null && Intent.ACTION_MAIN.equals(i.getAction())) called();
    }

    @Override
    protected void onStart() {
        super.onStart();
        showing = true;
        App.I.edge.refresh();
        h.removeCallbacks(reclaim);
        run(true);
        LkdDirector.bottomRunning(true);
        if (App.I.edge.raising()) raise(3000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        lower();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        applyPerf();
        LkdDirector.glPause(false, false);
        App.I.back(false);
        // Starting here moves system-wide focus to this display; give it back to the menu.
        App.I.bottomFocus = true;
        h.postDelayed(() -> {
            MainActivity m = App.I.top;
            if (m != null && App.I.topVisible) m.focusTop();
        }, 300);
    }

    @Override
    protected void onStop() {
        super.onStop();
        showing = false;
        App.I.edge.refresh();
        run(false);
        if (App.I.bottom == this) {
            LkdDirector.glPause(false, true);
            LkdDirector.bottomRunning(false);
        }
        h.removeCallbacks(reclaim);
        h.postDelayed(reclaim, 700);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        hideSystemUi();
        h.removeCallbacks(refocus);
        h.postDelayed(refocus, 300);
    }

    private void hideSystemUi() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override
    protected void onDestroy() {
        lower();
        h.removeCallbacksAndMessages(null);
        wall.clear();
        if (App.I.bottom == this) {
            LkdDirector.unbindBottom();
            App.I.bottom = null;
        }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
