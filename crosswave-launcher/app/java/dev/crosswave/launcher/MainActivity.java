package dev.crosswave.launcher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class MainActivity extends Activity {
    static final int REQ_TREE = 41;
    static final int REQ_PERMS = 42;
    static final int REQ_HOME = 43;
    static final int REQ_LKD = 44;

    private FramePacer root;
    private WallLayer wall;
    WidgetBoard widgets;
    WebView web;
    volatile boolean textMode;
    private boolean resumed;
    private static final String EXTRA_REFOCUS = "dev.crosswave.launcher.REFOCUS";
    /** When focusTop last restarted this activity, and whether the resume that follows is that restart's. */
    private long refocusAt;
    private boolean refocusing;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable videosChanged = () -> {
        if (resumed) js("window.CB&&CB.reload(true)");
    };
    /** Same for apps installed, updated or removed while the menu is up (Coronamon updates them in the background). */
    private final Runnable appsChanged = () -> {
        if (resumed) js("window.CB&&CB.reload(true)");
    };
    /** Videos came or went (an SD card mounted, files copied over USB); the media scan sends a burst of these. */
    private final ContentObserver videoObserver = new ContentObserver(h) {
        @Override
        public void onChange(boolean self) {
            h.removeCallbacks(videosChanged);
            h.postDelayed(videosChanged, 3000);
        }
    };
    private String stickDir;
    private long lastDpadKey;
    private long stickHeldAt;
    private float stickMag;
    private final Runnable stickRepeat = new Runnable() {
        @Override
        public void run() {
            if (stickDir == null) return;
            key(stickDir, true);
            long wait = 95;
            if (digiviceOn()) wait = StickNav.heldRepeatMs(SystemClock.uptimeMillis() - stickHeldAt, stickMag);
            h.postDelayed(this, wait);
        }
    };

    private boolean digiviceOn() {
        return "digivice".equals(App.I.store.str("topLayout"));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Android can make this menu again after its process has ended. A request it was opened with has been answered then.
        if (b != null) setIntent(new Intent());
        getWindow().setDecorFitsSystemWindows(false);
        WebView.setWebContentsDebuggingEnabled(App.I.store.bool("devMode"));
        App.I.top = this;
        root = new FramePacer(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        wall = new WallLayer(this, root);
        wall.whenInactive(this::backdrop);
        applyPerf();
        createWebView();
        widgets = new WidgetBoard(this);
        root.addView(widgets, new FrameLayout.LayoutParams(0, 0));
        root.addOnLayoutChangeListener((v, l, t, r, bottom, ol, ot, or, ob) -> widgets.place(r - l, bottom - t));
        widgets.frame(App.I.store.str("digiviceDock"), App.I.store.str("digiviceSize"),
                "digivice".equals(App.I.store.str("topLayout")), App.I.store.str("digiviceSkin"));
        widgets.acceptPin(getIntent());
        // addView(0) puts the .lkd surface behind the WebView and behind the widget host.
        LkdDirector.bindTop(this, root);
        hideSystemUi();
        requestRuntimePermissions();
        getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, videoObserver);
        App.I.apps.onPackagesChanged = () -> {
            h.removeCallbacks(appsChanged);
            h.postDelayed(appsChanged, 1500);
        };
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
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setOffscreenPreRaster(true);
        web.addJavascriptInterface(new Bridge(this), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("127.0.0.1".equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Log.w(App.TAG, "WebView renderer gone; recreating");
                CoroBugs.rendererGone(MainActivity.this, "top", d.didCrash());
                h.post(() -> createWebView());
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i(App.TAG, "js " + m.messageLevel() + ": " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (widgets != null) widgets.bringToFront();
        web.requestFocus();
        load();
    }

    void load() {
        if (widgets != null) widgets.cover(true);
        LocalServer srv = App.I.server;
        web.loadUrl(srv.url("/app/index.html?t=" + srv.token));
    }

    void js(String code) {
        h.post(() -> {
            if (web != null) web.evaluateJavascript(code, null);
        });
    }

    private void key(String k, boolean repeat) {
        js("window.CB&&CB.key('" + k + "'," + repeat + ")");
    }

    static String map(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: return "up";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "down";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "left";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "right";
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return "ok";
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE: return "back";
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_MENU: return "options";
            case KeyEvent.KEYCODE_BUTTON_X: return "x";
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_PAGE_UP: return "l1";
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_PAGE_DOWN: return "r1";
            case KeyEvent.KEYCODE_BUTTON_L2: return "l2";
            case KeyEvent.KEYCODE_BUTTON_R2: return "r2";
            case KeyEvent.KEYCODE_BUTTON_START: return "start";
            case KeyEvent.KEYCODE_BUTTON_SELECT: return "select";
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return "l3";
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return "r3";
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: return "playpause";
            case KeyEvent.KEYCODE_MEDIA_NEXT: return "next";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: return "prev";
            default: return null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        App.I.bottomFocus = false;
        return handleKey(e) || super.dispatchKeyEvent(e);
    }

    /** Menu keys, from this window or forwarded by the bottom screen. False for keys the system handles. */
    boolean handleKey(KeyEvent e) {
        int code = e.getKeyCode();
        String k = map(code);
        if (k == null) return false;
        if (textMode && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_LEFT
                || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DEL)) {
            return false;
        }
        if (code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT) lastDpadKey = SystemClock.uptimeMillis();
        if (e.getAction() == KeyEvent.ACTION_DOWN) key(k, e.getRepeatCount() > 0);
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) App.I.bottomFocus = false;
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return handleMotion(e) || super.dispatchGenericMotionEvent(e);
    }

    boolean handleMotion(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && e.getAction() == MotionEvent.ACTION_MOVE) {
            float x = e.getAxisValue(MotionEvent.AXIS_X), y = e.getAxisValue(MotionEvent.AXIS_Y);
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            String d = null;
            float mag = 0;
            boolean hatRecentlyKeyed = SystemClock.uptimeMillis() - lastDpadKey < 400;
            if (digiviceOn()) {
                // Right stick X is Z on most pads and RX on others. Y is not read: it must not rotate the ring or send up/down.
                float zx = e.getAxisValue(MotionEvent.AXIS_Z);
                float rx = e.getAxisValue(MotionEvent.AXIS_RX);
                float rightX = Math.abs(rx) >= Math.abs(zx) ? rx : zx;
                if (!hatRecentlyKeyed && (Math.abs(hx) > 0.5f || Math.abs(hy) > 0.5f)) {
                    d = Math.abs(hx) >= Math.abs(hy) ? (hx > 0 ? "right" : "left") : (hy > 0 ? "down" : "up");
                    mag = 1f;
                } else {
                    d = StickNav.digivice(x, rightX, StickNav.DEADZONE);
                    mag = d == null ? 0f : Math.max(Math.abs(x), Math.abs(rightX));
                }
            } else if (!hatRecentlyKeyed && (Math.abs(hx) > 0.5f || Math.abs(hy) > 0.5f)) {
                d = Math.abs(hx) > Math.abs(hy) ? (hx > 0 ? "right" : "left") : (hy > 0 ? "down" : "up");
            } else if (!digiviceOn() && (Math.abs(x) > 0.55f || Math.abs(y) > 0.55f)) {
                d = Math.abs(x) > Math.abs(y) ? (x > 0 ? "right" : "left") : (y > 0 ? "down" : "up");
            }
            if (!Objects.equals(d, stickDir)) {
                stickDir = d;
                stickMag = mag;
                h.removeCallbacks(stickRepeat);
                if (d != null) {
                    stickHeldAt = SystemClock.uptimeMillis();
                    key(d, false);
                    h.postDelayed(stickRepeat, digiviceOn() ? StickNav.firstRepeatMs(mag) : 360);
                }
            } else if (d != null) {
                stickMag = mag;
            }
            return true;
        }
        return false;
    }

    @Override
    protected void onStart() {
        super.onStart();
        h.removeCallbacks(yieldBottom);
        setTopVisible(true);
        wall.resume();
        if (widgets != null) widgets.onHostStart();
        LkdDirector.topRunning(true);
    }

    private boolean pioneerOn;

    /** The .lkd surface came onto this screen, behind the WebView, or left it. missing: the chosen clip while it can't be read, or null. */
    void pioneer(boolean on, String missing) {
        pioneerOn = on;
        backdrop();
        js("typeof Pioneer!=='undefined'&&Pioneer.live(" + on + "," + org.json.JSONObject.quote(missing) + ")");
    }

    /** The page is transparent over a surface that draws the background, and black over none. */
    private void backdrop() {
        if (web != null) web.setBackgroundColor(pioneerOn || wall.active() ? Color.TRANSPARENT : Color.BLACK);
    }

    /** The theme's moving wallpaper (a video or GIF file) behind the page, or null; from the page through Bridge.wall. */
    void setWall(File f, boolean video) {
        wall.show(f, video);
        backdrop();
    }

    /**
     * Back in another launcher (Home while Crosswave isn't the default home): that launcher's companion belongs on
     * the bottom screen, not this one's Now Playing. Something Crosswave opened keeps the companion in front.
     */
    private final Runnable yieldBottom = () -> {
        if (resumed || App.I.topVisible || App.I.gameTop || App.I.appTop || !Screens.homeInFront(this)) return;
        BottomActivity b = App.I.bottom;
        if (b != null && b.isShowing()) b.moveTaskToBack(true);
    };

    @Override
    protected void onResume() {
        super.onResume();
        LkdDirector.glPause(true, false);
        resumed = true;
        hideSystemUi();
        if (refocusing) {
            refocusing = false;
            // Past a second onPause took it for a real one, and the menu would stay marked as covered.
            if (!App.I.topAway) return;
        }
        App.I.store.returned();
        App.I.back(true);
        applyPerf();
        if (web != null) {
            web.resumeTimers();
            web.onResume();
        }
        js("window.CB&&CB.onResume()");
        ensureBottom();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (App.I.top == this) LkdDirector.glPause(true, true);
        resumed = false;
        stickDir = null;
        h.removeCallbacks(stickRepeat);
        if (SystemClock.uptimeMillis() - refocusAt < 1000) return;
        App.I.topPaused();
        js("window.CB&&CB.onPause()");
        // onNewIntent runs between a pause and a resume; skip if we're already back. No
        // pauseTimers(): it is global and would also stop the bottom screen's page.
        h.post(() -> {
            if (web != null && !resumed) web.onPause();
        });
    }

    @Override
    protected void onStop() {
        if (widgets != null) widgets.onHostStop();
        super.onStop();
        if (App.I.top == this) setTopVisible(false);
        wall.pause();
        if (App.I.top == this) LkdDirector.topRunning(false);
        h.removeCallbacks(yieldBottom);
        h.postDelayed(yieldBottom, 700);
    }

    private void setTopVisible(boolean on) {
        App.I.topVisible = on;
        App.I.edge.refresh();
        App.I.themeMusic.homeVisible(on);
        App.I.lights.refresh();
        BottomActivity b = App.I.bottom;
        if (b == null) return;
        b.updateFocusable();
        b.js("window.Bottom&&Bottom.setTopVisible(" + on + ")");
    }

    /**
     * Opens the bottom-screen companion if the system hasn't (it does at boot and on Home there), or brings it back
     * in front of another launcher's: while Crosswave isn't the default home, Home on the bottom screen or the Thor's
     * dual-screen panel shows that launcher's companion, which doesn't follow this menu or answer touches for it.
     */
    void ensureBottom() {
        if (!Screens.bottomEnabled(this)) return;
        BottomActivity b = App.I.bottom;
        if (b != null && b.isShowing()) return;
        Display d = Screens.bottom(this);
        if (d == null) return;
        try {
            startActivity(new Intent(this, BottomActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), Screens.on(d.getDisplayId()));
        } catch (Exception e) {
            Log.w(App.TAG, "could not open the bottom screen: " + e);
        }
    }

    /** Switches the bottom screen between the companion and the system's launcher, keeping the controller here. */
    void setBottomScreen(boolean on) {
        Screens.setBottomEnabled(this, on);
        if (on) {
            ensureBottom();
            return;
        }
        // The system's launcher takes the screen, and with it the focus, a moment after the companion closes.
        for (long ms : new long[] {1200, 2600}) {
            h.postDelayed(() -> {
                App.I.bottomFocus = true;
                focusTop();
            }, ms);
        }
    }

    /**
     * Makes this display the one that receives keys and the soft keyboard, after the bottom
     * screen took the system-wide focus. Each display keeps its own focused window, so
     * hasWindowFocus() can't tell, and moveTaskToFront() leaves the display order alone on the
     * Thor. Starting this activity again does reorder the displays; it costs a pause and resume,
     * which onPause and onResume skip.
     */
    void focusTop() {
        if (!resumed || !App.I.bottomFocus || SystemClock.uptimeMillis() - refocusAt < 1000) return;
        App.I.bottomFocus = false;
        refocusAt = SystemClock.uptimeMillis();
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(EXTRA_REFOCUS, true), Screens.top());
        } catch (Exception e) {
            refocusAt = 0;
            Log.w(App.TAG, "could not refocus the top screen: " + e);
        }
    }

    void showKeyboard(boolean on) {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm == null || web == null) return;
        if (on) {
            focusTop();
            web.requestFocus();
            h.postDelayed(() -> imm.showSoftInput(web, InputMethodManager.SHOW_IMPLICIT), 400);
        } else {
            imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (widgets != null && widgets.acceptPin(i)) return;
        if (i != null && i.getBooleanExtra(EXTRA_REFOCUS, false)) {
            refocusing = !resumed;
            return;
        }
        if (i != null && i.hasCategory(Intent.CATEGORY_HOME)) js("window.CB&&CB.onHome()");
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideSystemUi();
    }

    @Override
    public void onBackPressed() {
        key("back", false);
    }

    void hideSystemUi() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private void requestRuntimePermissions() {
        List<String> need = new ArrayList<>();
        for (String p : new String[]{Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.POST_NOTIFICATIONS}) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        js("window.CB&&CB.reload()");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (widgets != null && widgets.onActivityResult(req, res, data)) return;
        if (req == REQ_LKD && res == RESULT_OK && data != null && data.getData() != null) {
            Uri picked = data.getData();
            final int flags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if (flags != 0) {
                try {
                    getContentResolver().takePersistableUriPermission(picked, flags);
                } catch (Exception ignored) {
                }
            }
            // After onResume(), which runs next: the page then hears of its return first and of the clip second.
            h.post(() -> App.I.io.execute(() -> {
                try (java.io.InputStream in = getContentResolver().openInputStream(picked)) {
                    if (in == null) throw new java.io.IOException("empty");
                    String name = null;
                    try (android.database.Cursor c = getContentResolver().query(picked,
                            new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (c != null && c.moveToFirst()) name = c.getString(0);
                    } catch (Exception ignored) {
                    }
                    java.io.File saved = LkdLibrary.importStream(this, in, name);
                    js("window.CB&&CB.pioneerImported(" + org.json.JSONObject.quote(saved.getName()) + ")");
                } catch (Exception e) {
                    js("window.CB&&CB.toast('Could not import that animation')");
                }
            }));
            return;
        }
        if (req == REQ_TREE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri u = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                App.I.store.put("romTree", u.toString());
                js("window.CB&&CB.toast('ROM folder access granted')");
            } catch (Exception e) {
                js("window.CB&&CB.toast('Could not keep access to that folder')");
            }
        }
        js("window.CB&&CB.reload()");
    }

    @Override
    protected void onDestroy() {
        if (widgets != null) widgets.onHostStop();
        h.removeCallbacks(yieldBottom);
        wall.clear();
        getContentResolver().unregisterContentObserver(videoObserver);
        if (App.I.top == this) {
            LkdDirector.unbindTop();
            App.I.top = null;
            App.I.apps.onPackagesChanged = null;
        }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
