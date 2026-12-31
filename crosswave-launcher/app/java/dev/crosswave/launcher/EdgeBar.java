package dev.crosswave.launcher;

import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Music, Friends and Home over whatever app the bottom screen shows (Settings › System Settings › Swipe-Up Tabs, with
 * Android's "Display over other apps"). While Crosswave isn't on that screen, an invisible strip along its bottom edge
 * waits for a swipe up. The tabs are a second window, there only while they show, so an app or a game loses nothing but
 * a tap on the strip itself.
 */
final class EdgeBar implements DisplayManager.DisplayListener {
    /** The strip's height in dp. Thinner, and a fast swipe can jump over it. */
    private static final int STRIP = 12;
    /** How fast a finger has to leave for its direction to count, in dp a second. */
    private static final int FLICK = 300;
    private static final int WHITE = 0xFFFFFFFF, SOFT = 0xC8FFFFFF;
    private static final Typeface BOLD = Typeface.create(Typeface.SANS_SERIF, 600, false);

    private final App app;
    private final Runnable apply = this::apply, gather = this::gather, fade = this::fade;
    private Context screen;
    private WindowManager windows;
    private int display = Display.INVALID_DISPLAY;
    private Strip strip;
    private Bar bar;
    private Now now;
    /**
     * Whether a game's lower screen lies over the bottom screen, as far as Crosswave can tell: Android draws it over every
     * app there and tells none of them. The emulators that do this are known (Platforms.twoScreens). Any other game gives
     * itself away with the first touch that Crosswave's page doesn't get.
     */
    private volatile boolean covered;
    /** Since when (wall clock, as usage events have it). */
    private volatile long coveredAt;
    /** The strip is only one pixel that watches for such a touch. */
    private boolean watching;
    /** The page has to start first and then go over such a game, if it's up by then (uptime). */
    private long raiseUntil;

    EdgeBar(App app) {
        this.app = app;
        app.getSystemService(DisplayManager.class).registerDisplayListener(this, app.main);
        app.getSystemService(AppOpsManager.class).startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                app.getPackageName(), (op, pkg) -> refresh());
        // Android may have started Crosswave for its own bottom screen, which then comes up in a moment.
        app.main.postDelayed(apply, 1500);
    }

    /** Call when something changed that decides whether the strip is there. */
    void refresh() {
        app.main.removeCallbacks(apply);
        app.main.post(apply);
    }

    /** A game that draws on both screens starts (yes), or something else is on the top screen, or the page was touched (no). */
    void covered(boolean on) {
        long now = System.currentTimeMillis();
        app.main.post(() -> {
            covered = on;
            coveredAt = now;
            app.main.removeCallbacks(fade);
            // A game that left the top screen takes its lower one away a moment later.
            if (on) lower();
            else app.main.postDelayed(fade, 1500);
            apply();
        });
    }

    /** The page got a touch, so nothing lies over it. */
    void touched() {
        if (covered) covered(false);
    }

    /** Another launcher may have started such a game or taken its place, or Crosswave was started again since. */
    private void look() {
        boolean on = Screens.twoScreensInFront(app);
        if (on != covered && (on || Screens.otherInFront(app, coveredAt))) covered(on);
    }

    /** Whether the page that is starting has to go over a game. */
    boolean raising() {
        boolean r = SystemClock.uptimeMillis() < raiseUntil;
        raiseUntil = 0;
        return r;
    }

    private void lower() {
        BottomActivity b = app.bottom;
        if (b != null) b.lower();
    }

    private void fade() {
        BottomActivity b = app.bottom;
        if (b != null) b.fade();
    }

    private void apply() {
        BottomActivity b = app.bottom;
        boolean page = b != null && b.isShowing(), allowed = Settings.canDrawOverlays(app);
        if (!allowed) lower();
        boolean wanted = allowed && app.store.bool("edgeBar") && !(page && app.topVisible) && !(b != null && b.raised())
                && Screens.bottomEnabled(app);
        watching = page && !covered;
        Display d = wanted ? Screens.bottom(app) : null;
        if (d == null || d.getDisplayId() != display) clear();
        if (d == null) return;
        try {
            if (d.getDisplayId() != display) {
                screen = app.createWindowContext(d, LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                windows = screen.getSystemService(WindowManager.class);
                display = d.getDisplayId();
            }
            if (strip == null) windows.addView(strip = new Strip(screen), strip.place());
            else windows.updateViewLayout(strip, strip.place());
        } catch (RuntimeException e) {
            Log.w(App.TAG, "no swipe-up tabs: " + e);
            strip = null;
        }
    }

    private void clear() {
        remove(bar);
        remove(strip);
        bar = null;
        strip = null;
    }

    private void remove(View v) {
        if (v == null) return;
        try {
            windows.removeViewImmediate(v);
        } catch (RuntimeException ignored) {
            // It went with its screen.
        }
    }

    private WindowInsets insets() {
        return windows.getMaximumWindowMetrics().getWindowInsets();
    }

    /**
     * Whether Android has its three buttons on that screen. The line it has for gestures instead (mode 2) lets touches
     * through. The insets for what can be tapped would say so, too, but on a second screen they're wrong after a restart.
     */
    private boolean buttons() {
        Resources r = screen.getResources();
        int mode = r.getIdentifier("config_navBarInteractionMode", "integer", "android");
        return (mode == 0 || r.getInteger(mode) != 2)
                && insets().getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom > 0;
    }

    private LayoutParams window(int height, int flags) {
        // With split touch, a finger or a palm that rests here doesn't keep the others from the game.
        LayoutParams p = new LayoutParams(LayoutParams.MATCH_PARENT, height, LayoutParams.TYPE_APPLICATION_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_SPLIT_TOUCH | flags,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM;
        p.setFitInsetsTypes(0);
        p.setTitle("Crosswave tabs");
        return p;
    }

    /** At the very edge, but above the three buttons while they show: those are a window over this one. */
    private LayoutParams above(LayoutParams p) {
        if (buttons()) p.setFitInsetsTypes(WindowInsets.Type.navigationBars());
        return p;
    }

    /** The whole screen, for Crosswave's page over a game's lower one. */
    LayoutParams page() {
        LayoutParams p = above(window(LayoutParams.MATCH_PARENT, 0));
        p.setTitle("Crosswave page");
        return p;
    }

    /** What the tabs say. */
    private static final class Now {
        /** The song or video, or null, and its picture. It's Crosswave's own music when pkg is empty. */
        JSONObject song;
        Bitmap cover;
        String pkg = "", friends = "Friends", note = "";
        int accent = 0xFF2F6BFF;
    }

    /** Looks up what the tabs say, again every second while they show. */
    private void gather() {
        app.main.removeCallbacks(gather);
        app.io.execute(() -> {
            Now n = new Now();
            JSONObject own = MusicService.state(), other = NotifListener.nowPlaying(app);
            if (own.optBoolean("active") && (own.optBoolean("playing") || !other.optBoolean("playing"))) {
                n.song = own;
                n.cover = MusicService.art();
            } else if (other.optBoolean("active") && !other.optString("title").isEmpty()) {
                n.song = other;
                n.pkg = other.optString("pkg");
                n.cover = NotifListener.art(app);
            }
            JSONObject all = app.social.snapshot(false), steam = all.optJSONObject("steam"), discord = all.optJSONObject("discord");
            int online = app.social.onlineCount(), playing = playing(steam) + playing(discord);
            if (online > 0) n.friends = online + " online";
            n.note = playing > 0 ? playing + " playing" : online > 0 || steam == null || discord == null ? "Tap to see"
                    : steam.optBoolean("configured") || discord.optBoolean("configured") ? "Nobody online" : "Not set up";
            n.accent = Themes.Colors.parse(Themes.Colors.css(app.themes.current().json.optJSONObject("color_scheme"),
                    "accent_gradient_start", "#2F6BFF"));
            app.main.post(() -> {
                now = n;
                if (bar == null) return;
                bar.show(n);
                app.main.removeCallbacks(gather);
                app.main.postDelayed(gather, 1000);
            });
        });
    }

    private static int playing(JSONObject service) {
        JSONArray l = service == null ? null : service.optJSONArray("friends");
        int n = 0;
        for (int i = 0; l != null && i < l.length(); i++) if (!l.optJSONObject(i).optString("game").isEmpty()) n++;
        return n;
    }

    private void buzz() {
        Vibrator v = app.getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(8, 60));
    }

    /** Brings Crosswave back on the bottom screen, with its "music" or "friends" open, or at its start (""). */
    private void open(String what) {
        buzz();
        app.asked.set(what);
        BottomActivity b = app.bottom;
        if (bar != null) bar.settle(false);
        if (b != null && (b.isShowing() || covered && app.apps.usageAllowed())) {
            // Nothing is started here: that would take the controller away from the game for a moment. Behind another app
            // it takes usage access, or the page couldn't tell when to go (BottomActivity.guard).
            if (covered) b.raise(0);
            b.called();
            return;
        }
        if (covered) raiseUntil = SystemClock.uptimeMillis() + 5000;
        Intent i = new Intent(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Android keeps a home screen apart from other apps. Asked for the wrong kind, it would load the page a second time.
        if (b != null && b.getIntent().hasCategory(Intent.CATEGORY_SECONDARY_HOME)) {
            i.addCategory(Intent.CATEGORY_SECONDARY_HOME).setPackage(app.getPackageName());
        } else {
            i.setClass(app, BottomActivity.class);
        }
        try {
            app.startActivity(i, Screens.on(display));
        } catch (RuntimeException e) {
            Log.w(App.TAG, "could not bring the bottom screen back: " + e);
        }
    }

    @Override
    public void onDisplayAdded(int id) {
        refresh();
    }

    @Override
    public void onDisplayRemoved(int id) {
        if (id == display) {
            clear();
            display = Display.INVALID_DISPLAY;
        }
        refresh();
    }

    @Override
    public void onDisplayChanged(int id) {
    }

    /** Waits for the swipe. The finger stays with this window until it lifts, so it's also what pulls the tabs up. */
    private final class Strip extends View {
        private final VelocityTracker speed = VelocityTracker.obtain();
        private float x, y;

        Strip(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        LayoutParams place() {
            if (!watching) return above(window(Math.round(STRIP * getResources().getDisplayMetrics().density), 0));
            LayoutParams p = window(1, LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
            p.width = 1;
            return p;
        }

        @Override
        protected void onConfigurationChanged(Configuration c) {
            refresh();
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int what = e.getActionMasked();
            if (what == MotionEvent.ACTION_OUTSIDE) {
                long at = e.getEventTime();
                app.main.postDelayed(() -> {
                    BottomActivity b = app.bottom;
                    if (watching && b != null && b.touchedAt < at) covered(true);
                }, 100);
                return true;
            }
            if (what == MotionEvent.ACTION_DOWN) {
                x = e.getRawX();
                y = e.getRawY();
                speed.clear();
                gather();
                app.io.execute(EdgeBar.this::look);
            }
            speed.addMovement(e);
            float up = y - e.getRawY();
            if (bar == null && up > ViewConfiguration.get(getContext()).getScaledTouchSlop() && up > Math.abs(e.getRawX() - x)) {
                bar = new Bar(getContext());
                windows.addView(bar, window(bar.height, LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH));
                gather();
            }
            if (bar == null || bar.leaving) return true;
            if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) bar.let(bar.height - up, speed);
            else bar.at(bar.height - up);
            return true;
        }
    }

    /** The tabs, laid out as in Crosswave's own bar. They follow a finger down, and a touch anywhere else hides them. */
    @SuppressLint("ViewConstructor")
    private final class Bar extends FrameLayout {
        private final VelocityTracker speed = VelocityTracker.obtain();
        private final LinearLayout all;
        private final GradientDrawable grip = new GradientDrawable();
        private final ImageView cover, toggle;
        private final LinearLayout controls;
        private final TextView song, by, online, note;
        private final boolean wheel = "digivice".equals(app.store.str("topLayout")), amber = FlatIcon.on();
        private final float unit;
        final int height;
        boolean leaving;
        private boolean dragged;
        private float y;
        /** The song whose picture is up, the app it plays in, and the symbol on the button. */
        private String shown = "", pkg = "";
        private int face;

        Bar(Context c) {
            super(c);
            Rect r = windows.getMaximumWindowMetrics().getBounds();
            unit = Math.min(r.width() / 1240f, r.height() / 1080f);
            // Solid, so that nothing of the app shows through and text and icons are easy to read over a white page, too.
            boolean buttons = buttons();
            int edge = !wheel ? 0x38FFFFFF : amber ? 0x8CFFC45A : 0x8C78D2FF, foot = px(buttons ? 16 : 26), below = px(8);
            // Android's buttons lie over this window, also when a full-screen app brings them up only for a moment.
            if (buttons) below += insets().getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
            height = px(14 + 12 + 8 + 12 + 124) + foot + below;

            all = new LinearLayout(c);
            all.setOrientation(LinearLayout.VERTICAL);
            all.setGravity(Gravity.CENTER_HORIZONTAL);
            all.setClipChildren(false);
            all.setPadding(px(12), px(12), px(12), foot);
            all.setBackground(shape(!wheel ? 0xFF0A0E1A : amber ? 0xFF0B0805 : 0xFF040A14, 42, edge));
            all.setElevation(px(10));

            View g = new View(c);
            grip.setCornerRadius(px(4));
            g.setBackground(grip);
            all.addView(g, box(84, 8));

            LinearLayout row = new LinearLayout(c);
            row.setClipChildren(false);
            LinearLayout.LayoutParams rows = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, px(124));
            rows.topMargin = px(12);
            all.addView(row, rows);

            LinearLayout music = plate(() -> open("music"));
            cover = new ImageView(c);
            cover.setLayoutParams(box(92, 92));
            cover.setClipToOutline(true);
            cover.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(16));
                }
            });
            music.addView(cover);
            song = text(25, 2, WHITE);
            by = text(20, 1, SOFT);
            music.addView(lines(song, by));
            toggle = icon(R.drawable.ic_play, 52);
            controls = new LinearLayout(c);
            controls.addView(control(toggle, "toggle"));
            controls.addView(control(icon(R.drawable.ic_next, 46), "next"));
            music.addView(controls, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
            row.addView(music, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1));

            LinearLayout friends = plate(() -> open("friends"));
            online = text(25, 1, WHITE);
            note = text(20, 1, SOFT);
            friends.addView(icon(R.drawable.ic_friends, 56));
            friends.addView(lines(online, note));
            row.addView(friends, gap(320));

            LinearLayout home = plate(() -> open(""));
            home.setOrientation(LinearLayout.VERTICAL);
            home.setGravity(Gravity.CENTER);
            home.setPadding(0, 0, 0, 0);
            home.addView(icon(R.drawable.ic_home, 52));
            TextView label = text(18, 1, SOFT);
            label.setTypeface(BOLD);
            label.setText("Home");
            home.addView(label, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            row.addView(home, gap(128));

            FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            place.setMargins(px(8), px(14), px(8), below);
            addView(all, place);
            at(height);
            show(now == null ? new Now() : now);
        }

        private int px(float v) {
            return Math.round(v * unit);
        }

        private LinearLayout.LayoutParams box(int w, int h) {
            return new LinearLayout.LayoutParams(px(w), px(h));
        }

        private LinearLayout.LayoutParams gap(int w) {
            LinearLayout.LayoutParams p = box(w, 124);
            p.leftMargin = px(14);
            return p;
        }

        private GradientDrawable shape(int color, int radius, int line) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(px(radius));
            g.setStroke(Math.max(1, px(1.5f)), line);
            return g;
        }

        private LinearLayout plate(Runnable tap) {
            LinearLayout v = new LinearLayout(getContext()) {
                @Override
                protected void drawableStateChanged() {
                    super.drawableStateChanged();
                    animate().scaleX(isPressed() ? .96f : 1).scaleY(isPressed() ? .96f : 1).setDuration(100);
                }
            };
            v.setBackground(shape(!wheel ? 0xFF171E33 : amber ? 0xFF1C150B : 0xFF0C1828, 30, !wheel ? 0x24FFFFFF : amber ? 0x40FFC45A : 0x4078D2FF));
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setPadding(px(18), 0, px(10), 0);
            v.setOnClickListener(x -> tap.run());
            return v;
        }

        /** One of the symbols, drawn as the look that is set draws them. */
        private ImageView icon(int res, int size) {
            // A flat one leaves room around it for its edge.
            int side = amber ? size * 7 / 5 : size;
            ImageView v = new ImageView(getContext());
            v.setLayoutParams(box(side, side));
            face(v, res);
            return v;
        }

        private void face(ImageView v, int res) {
            if (amber) FlatIcon.put(v, res);
            else v.setImageResource(res);
        }

        /** A button as tall as the plate around its symbol. */
        private View control(ImageView icon, String cmd) {
            LinearLayout v = new LinearLayout(getContext());
            v.setLayoutParams(new LinearLayout.LayoutParams(px(84), LayoutParams.MATCH_PARENT));
            v.setGravity(Gravity.CENTER);
            icon.setDuplicateParentStateEnabled(true);
            v.addView(icon);
            v.setContentDescription("next".equals(cmd) ? "Next" : "Play or pause");
            v.setOnClickListener(x -> {
                buzz();
                if (pkg.isEmpty()) MusicService.command(app, cmd, "");
                else NotifListener.control(app, pkg, cmd);
                app.main.postDelayed(gather, 350);
            });
            return v;
        }

        /** Text that gets smaller, and has one more line from 18 on, so that hardly any is too long. */
        private TextView text(int size, int lines, int color) {
            TextView v = new TextView(getContext()) {
                @Override
                protected void onMeasure(int w, int h) {
                    int room = Math.max(1, MeasureSpec.getSize(w));
                    float s = px(size);
                    do getPaint().setTextSize(s);
                    while (StaticLayout.Builder.obtain(getText(), 0, getText().length(), getPaint(), room)
                            .setBreakStrategy(getBreakStrategy()).build().getLineCount() > (s > px(18) ? lines : lines + 1) && --s >= px(16));
                    super.onMeasure(w, h);
                }
            };
            v.setTextColor(color);
            v.setMaxLines(lines + 1);
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setTypeface(color == WHITE ? BOLD : Typeface.SANS_SERIF);
            return v;
        }

        private LinearLayout lines(TextView title, TextView note) {
            LinearLayout v = new LinearLayout(getContext());
            v.setOrientation(LinearLayout.VERTICAL);
            v.addView(title, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            v.addView(note, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
            p.leftMargin = px(16);
            v.setLayoutParams(p);
            return v;
        }

        void show(Now n) {
            grip.setColor(!wheel ? n.accent : amber ? 0xFFFFC14A : 0xFF7EE7FF);
            online.setText(n.friends);
            note.setText(n.note);
            pkg = n.pkg;
            boolean any = n.song != null, playing = any && n.song.optBoolean("playing");
            String title = any ? n.song.optString("title") : "Music", artist = any ? n.song.optString("artist") : "Nothing playing";
            song.setText(title);
            by.setText(artist.isEmpty() ? n.song.optString("app") : artist);
            controls.setVisibility(any ? VISIBLE : GONE);
            int icon = playing ? R.drawable.ic_pause : R.drawable.ic_play;
            if (icon != face) face(toggle, face = icon);
            String key = title + "\n" + artist + "\n" + (n.cover != null);
            if (key.equals(shown)) return;
            shown = key;
            int room = n.cover == null && !amber ? px(20) : 0;
            cover.setPadding(room, room, room, room);
            cover.setBackgroundColor(room > 0 ? 0x14FFFFFF : 0);
            cover.setScaleType(n.cover == null ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            if (n.cover == null) face(cover, R.drawable.ic_music);
            else cover.setImageBitmap(n.cover);
        }

        /** Moves the tabs that far down from their place, never above it. */
        void at(float down) {
            all.animate().cancel();
            all.setTranslationY(Math.max(0, Math.min(height, down)));
        }

        /** The finger let go that far down: on the way it was going when it was quick, or else to the nearer end. */
        void let(float down, VelocityTracker v) {
            v.computeCurrentVelocity(1000);
            float way = v.getYVelocity(), quick = FLICK * getResources().getDisplayMetrics().density;
            settle(Math.abs(way) > quick ? way < 0 : down < height * .6f);
        }

        void settle(boolean open) {
            leaving = !open;
            all.animate().translationY(open ? 0 : height).setDuration(open ? 220 : 160).setInterpolator(new DecelerateInterpolator())
                    .withEndAction(open ? null : () -> {
                        remove(this);
                        if (bar == this) bar = null;
                        now = null;
                    });
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            if (leaving) return true;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_OUTSIDE:
                    settle(false);
                    return true;
                case MotionEvent.ACTION_DOWN:
                    y = e.getRawY();
                    dragged = false;
                    speed.clear();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!dragged && e.getRawY() - y > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                        dragged = true;
                        MotionEvent c = MotionEvent.obtain(e);
                        c.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(c);
                        c.recycle();
                    }
                    break;
                default:
                    break;
            }
            speed.addMovement(e);
            if (!dragged) {
                super.dispatchTouchEvent(e);
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                at(e.getRawY() - y);
            } else {
                let(e.getRawY() - y, speed);
            }
            return true;
        }
    }
}
