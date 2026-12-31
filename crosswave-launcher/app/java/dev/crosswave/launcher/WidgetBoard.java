package dev.crosswave.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Layout;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The open side of the Digivice layout. Real home-screen widgets and pinned app tiles live here,
 * over the wallpaper and over the page. The Widget/Pin bar itself is drawn by the page, under the
 * status row, so this host starts its grid below that row and steps aside while a category list is open.
 */
final class WidgetBoard extends FrameLayout {
    static final int HOST_ID = 0xC055;
    static final int REQ_PICK = 51;
    static final int REQ_BIND = 52;
    static final int REQ_CONFIG = 53;

    private final MainActivity act;
    private final WidgetDesk desk = new WidgetDesk();
    private final AppWidgetHost host;
    private boolean active;
    /** The page still shows its startup logo, which this panel would lie on top of. */
    private boolean covered = true;
    /** Something is open over the page's menu. This panel would hide part of it and take its touches. */
    private boolean away;
    private boolean started;
    private boolean restored;
    private String dock = "left";
    private String size = "standard";
    private String skin = "stranger";
    private int pending;
    /** What another app asked to pin. It waits for the startup logo, and a widget then for the user's answer to Android's question. */
    private LauncherApps.PinItemRequest asked;
    private int gridPad;
    private int gridCell;
    private int gridRow;
    private int gridTop;
    /** The open side's width with no list in it. */
    private int openWidth;
    /** The width both buttons of a cell need, in the system's text size. 0 until measured. */
    private int buttonsWidth;
    /** Stage pixels kept clear at the top for the status row and the Widget/Pin bar. The page's list starts there too. */
    private static final float TOP_STAGE = 180f;
    /** Stage pixels at either side of the grid, so the cells line up with the page's Widget/Pin bar. The list has them too. */
    private static final float PAD_STAGE = 16f;
    /** A pinned app's name, in sp: as large as it can be, and the smallest it is made before it is cut short. */
    private static final int BIG_NAME = 17;
    private static final int SMALL_NAME = 12;
    /** Stage pixels the page's open category list is wide. 0 when none is open. */
    private int listWidth;
    /** The widest that list can be, in stage pixels, and still leave one whole column. The page reads it from its own thread. */
    private volatile int listRoom;
    private final List<Cell> cells = new ArrayList<>();

    WidgetBoard(MainActivity act) {
        super(act);
        this.act = act;
        host = new AppWidgetHost(act, HOST_ID);
        setBackgroundColor(Color.TRANSPARENT);
        setClickable(true);
        setVisibility(GONE);
    }

    /** Where the open area sits. Standard is about 55% of 1920; compact leaves the wheel 32%. */
    void frame(String dockSide, String wheelSize, boolean on, String look) {
        dock = "right".equals(dockSide) ? "right" : "left";
        size = "compact".equals(wheelSize) ? "compact" : "standard";
        skin = "sleuth".equals(look) ? "sleuth" : "stranger";
        for (Cell c : cells) c.paint();
        active = on;
        if (!on) listWidth = 0;
        show();
        if (on && started) start();
        if (!on) stop();
        place(getRootWidth(), getRootHeight());
    }

    /** True while the page starts, false once its startup logo has faded. */
    void cover(boolean on) {
        covered = on;
        if (on) away = false; // A page that starts over has nothing open.
        show();
        if (!on) pinAsked();
    }

    /** True while the page has something open over its menu, false once the last of it has closed. */
    void away(boolean on) {
        away = on;
        show();
    }

    private void show() {
        setVisibility(!active ? GONE : covered || away ? INVISIBLE : VISIBLE);
    }

    /** The page is showing a category list this wide in the open area, so the host leaves that strip. */
    void showList(int width) {
        if (listWidth == width) return;
        listWidth = width;
        place(getRootWidth(), getRootHeight());
    }

    int listRoom() {
        return listRoom;
    }

    void pickWidget() { pick(); }

    void pinApp() { pickApp(); }

    void onHostStart() {
        started = true;
        if (active) start();
    }

    void onHostStop() {
        started = false;
        stop();
    }

    void place(int vw, int vh) {
        if (vw <= 0 || vh <= 0) return;
        float s = Math.min(vw / 1920f, vh / 1080f);
        float ox = (vw - 1920f * s) / 2f;
        float oy = (vh - 1080f * s) / 2f;
        float dockFrac = "compact".equals(size) ? 0.32f : 0.45f;
        float open = 1920f * (1f - dockFrac) * s;
        openWidth = Math.round(open);
        float list = listWidth > 0 ? (listWidth + PAD_STAGE * 2) * s : 0f;
        float x = "right".equals(dock) ? ox : ox + 1920f * dockFrac * s + list;
        int w = Math.max(1, Math.round(open - list));
        int h = Math.max(1, Math.round(1080f * s));
        int left = Math.round(x);
        int top = Math.round(oy);
        LayoutParams lp = getLayoutParams() instanceof LayoutParams ? (LayoutParams) getLayoutParams() : new LayoutParams(w, h);
        if (lp.width == w && lp.height == h && lp.leftMargin == left && lp.topMargin == top) return;
        lp.width = w;
        lp.height = h;
        lp.leftMargin = left;
        lp.topMargin = top;
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        setLayoutParams(lp);
    }

    boolean onActivityResult(int req, int res, Intent data) {
        if (req != REQ_PICK && req != REQ_BIND && req != REQ_CONFIG) return false;
        int id = data != null ? data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending) : pending;
        if (id == 0) id = pending;
        pending = id;
        // The system's picker has already bound the widget it hands back. Binding it again fails, and the widget with it.
        AppWidgetProviderInfo info = res == Activity.RESULT_OK ? manager().getAppWidgetInfo(id) : null;
        if (info == null || info.provider == null || (req == REQ_BIND && !tellAsker(id))) {
            dropPending();
            return true;
        }
        if (req == REQ_PICK && info.configure != null) {
            Intent cfg = new Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE);
            cfg.setComponent(info.configure);
            cfg.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            try {
                act.startActivityForResult(cfg, REQ_CONFIG);
                return true;
            } catch (Exception e) {
                Log.w(App.TAG, "widget configure: " + e);
            }
        }
        commit(id, info);
        return true;
    }

    /** A pin request from another app. True when the intent was one of those, whether or not it is accepted. */
    boolean acceptPin(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (!LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT.equals(action)
                && !LauncherApps.ACTION_CONFIRM_PIN_APPWIDGET.equals(action)) return false;
        LauncherApps apps = act.getSystemService(LauncherApps.class);
        asked = apps == null ? null : apps.getPinItemRequest(intent);
        // Android opens the menu anew for a request. Before the logo has faded, there is nothing to ask a question over.
        if (!covered) pinAsked();
        return true;
    }

    private void pinAsked() {
        LauncherApps.PinItemRequest req = asked;
        asked = null;
        if (req == null || !req.isValid()) return;
        if (!active) {
            tell("Not added", "Widgets and pinned apps only show beside the Digivice wheel. Choose Digivice in Settings › Theme Settings › Top Screen, then try again.");
            return;
        }
        ensureRestored();
        if (full()) return;
        try {
            if (req.getRequestType() == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                ShortcutInfo sc = req.getShortcutInfo();
                if (sc == null || !req.accept()) return;
                CharSequence label = sc.getShortLabel();
                desk.pin(sc.getPackage(), sc.getId(), label == null ? sc.getPackage() : label.toString());
                save();
                reload();
                return;
            }
            AppWidgetProviderInfo info = req.getAppWidgetProviderInfo(act);
            if (info == null) return;
            asked = req;
            pending = host.allocateAppWidgetId();
            if (manager().bindAppWidgetIdIfAllowed(pending, info.getProfile(), info.provider, null)) {
                onActivityResult(REQ_BIND, Activity.RESULT_OK, null);
                return;
            }
            act.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.getProfile()), REQ_BIND);
        } catch (Exception e) {
            Log.w(App.TAG, "pin request: " + e);
            dropPending();
        }
    }

    /** Tells the app that asked for a widget which one it got. False when its request no longer counts. */
    private boolean tellAsker(int id) {
        Bundle extra = new Bundle();
        extra.putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        try {
            return asked != null && asked.accept(extra);
        } catch (Exception e) {
            Log.w(App.TAG, "pin request: " + e);
            return false;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (!active || e.getY() < gridTop) return false;
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return active || super.onTouchEvent(e);
    }

    /** The activity handles these itself, and the text in the cells keeps the size it was made with. */
    @Override
    protected void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        buttonsWidth = 0;
        if (active) reload();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left;
        int h = bottom - top;
        int gap = dp(8);
        int pad = gridPad = Math.round(PAD_STAGE * (h / 1080f));
        gridTop = Math.round(TOP_STAGE * (h / 1080f));
        int room = openWidth - pad * 2;
        if (room <= 0) return; // The first layout comes before place() has given the open side its size.
        int cols = WidgetDesk.columns(room, buttonsWidth() + gap);
        gridCell = room / cols;
        int rows = Math.max(1, Math.min(WidgetDesk.ROWS, Math.round((h - gridTop) / (float) gridCell)));
        gridRow = (h - gridTop) / rows;
        listRoom = (int) ((room - pad - gridCell) * (1080f / h));
        desk.fit(cols, rows);
        // The strip beside an open list holds fewer columns of the same size, so no cell is ever squeezed.
        int[][] at = desk.arrange(Math.max(1, Math.min(cols, (w - pad + gap) / gridCell)), rows);
        for (int i = 0; i < cells.size() && i < at.length; i++) {
            Cell v = cells.get(i);
            if (at[i] == null) {
                v.layout(0, 0, 0, 0);
                continue;
            }
            int x = pad + at[i][0] * gridCell;
            int y = gridTop + at[i][1] * gridRow;
            int cw = at[i][2] * gridCell - gap;
            int ch = at[i][3] * gridRow - gap;
            measureChild(v, MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
            v.layout(x, y, x + cw, y + ch);
        }
    }

    private void start() {
        if (!desk.listening) {
            host.startListening();
            desk.startListening();
            restored = false; // Another open menu may have changed the saved list in the meantime.
        }
        ensureRestored();
        if (active) reload();
    }

    private void ensureRestored() {
        if (restored) return;
        desk.restore(App.I.store.str("widgetBoard"));
        restored = true;
    }

    private void stop() {
        if (desk.listening && desk.stopListening()) host.stopListening();
    }

    /** Tells the user when nothing more fits, rather than adding something they can't see. */
    private boolean full() {
        if (desk.room()) return false;
        tell("No room left", "Remove a widget or a pinned app, or make one smaller, then try again.");
        return true;
    }

    private void tell(String title, String text) {
        new AlertDialog.Builder(act).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }

    private void pick() {
        start();
        if (full()) return;
        pending = host.allocateAppWidgetId();
        Intent pick = new Intent(AppWidgetManager.ACTION_APPWIDGET_PICK);
        pick.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending);
        act.startActivityForResult(pick, REQ_PICK);
    }

    private void pickApp() {
        ensureRestored();
        if (full()) return;
        LauncherApps apps = act.getSystemService(LauncherApps.class);
        List<LauncherActivityInfo> list = apps == null ? new ArrayList<>() : apps.getActivityList(null, android.os.Process.myUserHandle());
        if (list == null) list = new ArrayList<>();
        list.sort((a, b) -> String.valueOf(a.getLabel()).compareToIgnoreCase(String.valueOf(b.getLabel())));
        if (list.isEmpty()) {
            tell("Pin an app", "No apps to pin.");
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) labels[i] = String.valueOf(list.get(i).getLabel());
        List<LauncherActivityInfo> items = list;
        new AlertDialog.Builder(act).setTitle("Pin an app").setItems(labels, (d, i) -> {
            LauncherActivityInfo info = items.get(i);
            desk.pin(info.getComponentName().flattenToString(), "", labels[i]);
            save();
            reload();
        }).show();
    }

    private void commit(int id, AppWidgetProviderInfo info) {
        pending = 0;
        asked = null;
        if (desk.find(id) == null && info.provider != null) desk.bind(id, info.provider.flattenToString(), 2, 2);
        save();
        reload();
    }

    private void dropPending() {
        if (pending != 0) {
            try {
                host.deleteAppWidgetId(pending);
            } catch (Exception ignored) {
            }
        }
        pending = 0;
        asked = null;
    }

    private void removeSlot(int id) {
        if (!desk.remove(id)) return;
        if (id > 0) {
            try {
                host.deleteAppWidgetId(id);
            } catch (Exception ignored) {
            }
        }
        save();
        reload();
    }

    private void cycle(int id) {
        WidgetDesk.Slot s = desk.find(id);
        if (s == null) return;
        int[][] sizes = {{1, 1}, {2, 1}, {2, 2}, {1, 2}};
        int at = 0;
        for (int i = 0; i < sizes.length; i++) if (sizes[i][0] == s.spanX && sizes[i][1] == s.spanY) at = i;
        for (int i = 1; i < sizes.length; i++) {
            int[] next = sizes[(at + i) % sizes.length];
            if (!desk.resize(id, next[0], next[1])) continue;
            save();
            requestLayout();
            return;
        }
    }

    private void openTile(WidgetDesk.Slot s) {
        if (s.shortcut != null && !s.shortcut.isEmpty()) App.I.apps.startShortcut(s.pkg, s.shortcut);
        else App.I.apps.launch(s.pkg);
    }

    /** Moves a cell by its name. A touch that stays put is a tap on it. */
    private boolean drag(Cell cell, View name, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cell.setTag(RTag.of(e.getRawX(), e.getRawY()));
                return true;
            case MotionEvent.ACTION_MOVE: {
                RTag t = (RTag) cell.getTag();
                if (t == null) return true;
                float dx = e.getRawX() - t.x, dy = e.getRawY() - t.y;
                if (dx * dx + dy * dy > dp(8) * dp(8)) t.moved = true;
                // Beside an open list the cells are only passing through, so they can't be given a new place there.
                if (t.moved && listWidth == 0) {
                    cell.setTranslationX(dx);
                    cell.setTranslationY(dy);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                RTag t = (RTag) cell.getTag();
                cell.setTag(null);
                if (t != null && t.moved && listWidth == 0 && gridCell > 0 && gridRow > 0) {
                    int col = Math.round((cell.getLeft() + cell.getTranslationX() - gridPad) / gridCell);
                    int row = Math.round((cell.getTop() + cell.getTranslationY() - gridTop) / gridRow);
                    if (desk.move(cell.slot.appWidgetId, Math.max(0, col), Math.max(0, row))) save();
                }
                cell.setTranslationX(0);
                cell.setTranslationY(0);
                requestLayout();
                if (t != null && !t.moved && e.getActionMasked() == MotionEvent.ACTION_UP) name.performClick();
                return true;
            }
            default:
                return false;
        }
    }

    private void reload() {
        removeAllViews();
        cells.clear();
        List<Integer> dead = new ArrayList<>();
        for (WidgetDesk.Slot s : new ArrayList<>(desk.slots)) {
            if ("widget".equals(s.kind)) {
                AppWidgetProviderInfo info = manager().getAppWidgetInfo(s.appWidgetId);
                if (info == null) {
                    dead.add(s.appWidgetId);
                    continue;
                }
                cells.add(widgetCell(s, info));
            } else {
                cells.add(tileCell(s));
            }
        }
        for (int id : dead) desk.remove(id);
        if (!dead.isEmpty()) save();
        for (View c : cells) addView(c);
        requestLayout();
    }

    private Cell widgetCell(WidgetDesk.Slot s, AppWidgetProviderInfo info) {
        AppWidgetHostView hv = null;
        try {
            hv = host.createView(act, s.appWidgetId, info);
            hv.setAppWidget(s.appWidgetId, info);
        } catch (Exception e) {
            Log.w(App.TAG, "widget view: " + e);
        }
        String name = info.loadLabel(act.getPackageManager());
        return new Cell(s, name == null || name.isEmpty() ? "Widget" : name, hv);
    }

    private Cell tileCell(WidgetDesk.Slot s) {
        Cell cell = new Cell(s, s.label.isEmpty() ? s.pkg : s.label, null);
        cell.name.setOnClickListener(v -> openTile(s));
        return cell;
    }

    private TextView text(String text, int sp) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setShadowLayer(dp(2), 0, dp(1), 0xE6000000);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView button(String text) {
        TextView t = text(text, 13);
        t.setSingleLine(true);
        t.setPadding(dp(7), 0, dp(7), 0);
        return t;
    }

    private int buttonsWidth() {
        if (buttonsWidth == 0) buttonsWidth = widthOf(button("Size")) + widthOf(button("Remove"));
        return buttonsWidth;
    }

    private static int widthOf(View v) {
        v.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        return v.getMeasuredWidth();
    }

    /**
     * A widget or a pinned app, with its name and its two buttons. The buttons get their own width first, so none is cut
     * off. A pinned app is its name, large, with the buttons under it. A widget has them above it: in one row when its
     * whole name fits beside the buttons, and in rows of their own otherwise.
     */
    private final class Cell extends ViewGroup {
        final WidgetDesk.Slot slot;
        final TextView name;
        private final TextView resize = button("Size");
        private final TextView remove = button("Remove");
        private final AppWidgetHostView widget;
        private int toldW, toldH;
        private int nameW, nameH;

        Cell(WidgetDesk.Slot slot, String title, AppWidgetHostView widget) {
            super(act);
            this.slot = slot;
            this.widget = widget;
            name = text(title, isTile() ? BIG_NAME : 13);
            name.setMaxLines(2);
            name.setIncludeFontPadding(false);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(8), dp(4), dp(8), dp(4));
            name.setOnTouchListener((v, e) -> drag(this, v, e));
            resize.setOnClickListener(v -> cycle(slot.appWidgetId));
            remove.setOnClickListener(v -> removeSlot(slot.appWidgetId));
            addView(name);
            addView(resize);
            addView(remove);
            if (widget != null) addView(widget);
            setClipToOutline(true);
            paint();
        }

        private boolean isTile() {
            return "tile".equals(slot.kind);
        }

        /** Dark glass with a line in the look's color, as the page draws its own plates. */
        void paint() {
            boolean amber = !"sleuth".equals(skin);
            int line = amber ? 0xFFBE54 : 0x78D0FF;
            GradientDrawable glass = new GradientDrawable();
            glass.setColor(amber ? 0xDB0B0805 : 0xDB040A14);
            glass.setCornerRadius(dp(12));
            glass.setStroke(Math.max(1, dp(1)), 0xB3000000 | line);
            setBackground(glass);
            resize.setBackgroundColor(0x2E000000 | line);
            remove.setBackgroundColor(0x2E000000 | line);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, h = b - t;
            if (w <= 0 || h <= 0) return;
            int bar = dp(36);
            int sizeW = widthOf(resize), removeW = widthOf(remove);
            if (isTile()) {
                fitName(w, h - bar);
                put(name, 0, 0, w, h - bar);
                buttons(0, h - bar, w, bar, sizeW, removeW);
                return;
            }
            int head = bar, beside = w - sizeW - removeW;
            if (beside >= widthOf(name)) {
                put(name, 0, 0, beside, bar);
                buttons(beside, 0, sizeW + removeW, bar, sizeW, removeW);
            } else {
                name.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
                int top = Math.max(dp(26), name.getMeasuredHeight());
                put(name, 0, 0, w, top);
                buttons(0, top, w, bar, sizeW, removeW);
                head += top;
            }
            if (widget == null) return;
            put(widget, 0, head, w, Math.max(0, h - head));
            float density = getResources().getDisplayMetrics().density;
            int dw = Math.max(40, Math.round(w / density)), dh = Math.max(40, Math.round((h - head) / density));
            if (dw == toldW && dh == toldH) return;
            toldW = dw;
            toldH = dh;
            widget.updateAppWidgetSize(new Bundle(), dw, dh, dw, dh);
        }

        /** Sets a pinned app's name in the largest type that keeps its words whole and all of it in view. */
        private void fitName(int w, int h) {
            if (w == nameW && h == nameH) return;
            nameW = w;
            nameH = h;
            int roomW = w - name.getPaddingLeft() - name.getPaddingRight();
            int roomH = h - name.getPaddingTop() - name.getPaddingBottom();
            for (int sp = BIG_NAME; sp >= SMALL_NAME; sp--) {
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
                name.setMaxLines(Math.max(1, roomH / name.getLineHeight()));
                name.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
                Layout set = name.getLayout();
                float word = 0;
                for (String s : name.getText().toString().split("\\s+")) word = Math.max(word, name.getPaint().measureText(s));
                if (word <= roomW && set.getEllipsisCount(set.getLineCount() - 1) == 0) return;
            }
        }

        /** Both buttons side by side, sharing whatever width is left over. */
        private void buttons(int x, int y, int w, int h, int sizeW, int removeW) {
            int split = dp(1);
            int first = sizeW + (w - sizeW - removeW) / 2;
            put(resize, x, y, first - split, h);
            put(remove, x + first, y, w - first, h);
        }

        private void put(View v, int x, int y, int w, int h) {
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            v.layout(x, y, x + w, y + h);
        }
    }

    private void save() {
        App.I.store.put("widgetBoard", desk.persist());
    }

    private AppWidgetManager manager() {
        return AppWidgetManager.getInstance(act);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int getRootWidth() {
        View p = (View) getParent();
        return p == null ? 0 : p.getWidth();
    }

    private int getRootHeight() {
        View p = (View) getParent();
        return p == null ? 0 : p.getHeight();
    }

    private static final class RTag {
        final float x, y;
        boolean moved;

        RTag(float x, float y) {
            this.x = x;
            this.y = y;
        }

        static RTag of(float x, float y) {
            return new RTag(x, y);
        }
    }
}
