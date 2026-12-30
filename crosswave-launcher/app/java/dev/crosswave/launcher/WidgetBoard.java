package dev.crosswave.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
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
    private AppWidgetHost host;
    private boolean active;
    private boolean started;
    private boolean restored;
    private String dock = "left";
    private String size = "standard";
    private int pending;
    private int gridPad;
    private int gridCell;
    private int gridTop;
    /** Stage pixels the page reserves beside the ring for an open category list. */
    private static final float LIST_STAGE = 512f;
    /** Stage pixels kept clear at the top for the status row and the Widget/Pin bar. */
    private static final float TOP_STAGE = 168f;
    private boolean showList;
    private final List<View> cells = new ArrayList<>();

    WidgetBoard(MainActivity act) {
        super(act);
        this.act = act;
        setBackgroundColor(Color.TRANSPARENT);
        setClickable(true);
        setVisibility(GONE);
    }

    /** Where the open area sits. Standard is about 55% of 1920; compact leaves the wheel 32%. */
    void frame(String dockSide, String wheelSize, boolean on) {
        dock = "right".equals(dockSide) ? "right" : "left";
        size = "compact".equals(wheelSize) ? "compact" : "standard";
        active = on;
        if (!on) showList = false;
        setVisibility(on ? VISIBLE : GONE);
        if (on && started) start();
        if (!on) stop();
        place(getRootWidth(), getRootHeight());
    }

    /** The page is showing a category list in the open area, so the host leaves that strip. */
    void showList(boolean on) {
        if (showList == on) return;
        showList = on;
        place(getRootWidth(), getRootHeight());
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
        float list = showList ? LIST_STAGE * s : 0f;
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
        if (res != Activity.RESULT_OK || data == null && req == REQ_PICK) {
            dropPending();
            return true;
        }
        int id = data != null ? data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending) : pending;
        if (id == 0) id = pending;
        AppWidgetProviderInfo info = manager().getAppWidgetInfo(id);
        if (req == REQ_PICK) {
            if (info == null || info.provider == null) {
                dropPending();
                return true;
            }
            if (!manager().bindAppWidgetIdIfAllowed(id, info.provider)) {
                pending = id;
                Intent bind = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND);
                bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider);
                act.startActivityForResult(bind, REQ_BIND);
                return true;
            }
        }
        if (info == null) {
            dropPending();
            return true;
        }
        if (req != REQ_CONFIG && info.configure != null) {
            pending = id;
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

    /** A pin request from another app. True when the intent was one of those, whether or not it was accepted. */
    boolean acceptPin(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        if (!LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT.equals(action)
                && !LauncherApps.ACTION_CONFIRM_PIN_APPWIDGET.equals(action)) return false;
        ensureRestored();
        try {
            LauncherApps apps = act.getSystemService(LauncherApps.class);
            LauncherApps.PinItemRequest req = apps == null ? null : apps.getPinItemRequest(intent);
            if (req == null || !req.isValid()) return true;
            if (req.getRequestType() == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                ShortcutInfo sc = req.getShortcutInfo();
                if (sc != null && req.accept()) {
                    CharSequence label = sc.getShortLabel();
                    desk.pin(sc.getPackage(), sc.getId(), label == null ? sc.getPackage() : label.toString());
                    save();
                    if (active) reload();
                }
                return true;
            }
            if (req.getRequestType() == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET) {
                start();
                int id = host.allocateAppWidgetId();
                Bundle extra = new Bundle();
                extra.putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                if (!req.accept(extra)) {
                    host.deleteAppWidgetId(id);
                    return true;
                }
                AppWidgetProviderInfo info = manager().getAppWidgetInfo(id);
                if (info == null) info = req.getAppWidgetProviderInfo(act);
                if (info == null || info.provider == null) {
                    host.deleteAppWidgetId(id);
                    return true;
                }
                desk.bind(id, info.provider.flattenToString(), 2, 2);
                save();
                if (active) reload();
            }
        } catch (Exception e) {
            Log.w(App.TAG, "pin request: " + e);
        }
        return true;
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

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left;
        int h = bottom - top;
        int pad = dp(14);
        gridPad = pad;
        int cell = Math.max(dp(48), (w - pad * 2) / WidgetDesk.COLS);
        gridCell = cell;
        gridTop = Math.round(TOP_STAGE * (h / 1080f));
        for (int i = 0; i < cells.size() && i < desk.slots.size(); i++) {
            WidgetDesk.Slot s = desk.slots.get(i);
            View v = cells.get(i);
            int x = pad + s.cellX * cell;
            int y = gridTop + s.cellY * cell;
            int cw = Math.max(dp(48), s.spanX * cell - dp(8));
            int ch = Math.max(dp(48), s.spanY * cell - dp(8));
            measureChild(v, MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
            v.layout(x, y, x + cw, y + ch);
            if (v instanceof FrameLayout) {
                View hostView = ((FrameLayout) v).getChildAt(1);
                if (hostView instanceof AppWidgetHostView) {
                    float density = getResources().getDisplayMetrics().density;
                    int dw = Math.max(40, Math.round(cw / density));
                    int dh = Math.max(40, Math.round(ch / density));
                    ((AppWidgetHostView) hostView).updateAppWidgetSize(new Bundle(), dw, dh, dw, dh);
                }
            }
        }
    }

    private void start() {
        if (host == null) host = new AppWidgetHost(act, HOST_ID);
        if (!desk.listening) {
            host.startListening();
            desk.startListening();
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
        if (host != null && desk.listening) {
            host.stopListening();
            desk.stopListening();
        }
    }

    private void pick() {
        start();
        pending = host.allocateAppWidgetId();
        Intent pick = new Intent(AppWidgetManager.ACTION_APPWIDGET_PICK);
        pick.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending);
        act.startActivityForResult(pick, REQ_PICK);
    }

    private void pickApp() {
        ensureRestored();
        LauncherApps apps = act.getSystemService(LauncherApps.class);
        List<LauncherActivityInfo> list = apps == null ? new ArrayList<>() : apps.getActivityList(null, android.os.Process.myUserHandle());
        if (list == null) list = new ArrayList<>();
        list.sort((a, b) -> String.valueOf(a.getLabel()).compareToIgnoreCase(String.valueOf(b.getLabel())));
        if (list.isEmpty()) {
            new AlertDialog.Builder(act).setTitle("Pin an app").setMessage("No apps to pin.").setPositiveButton("OK", null).show();
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) labels[i] = String.valueOf(list.get(i).getLabel());
        List<LauncherActivityInfo> items = list;
        new AlertDialog.Builder(act).setTitle("Pin an app").setItems(labels, (d, i) -> {
            LauncherActivityInfo info = items.get(i);
            ComponentName cn = info.getComponentName();
            desk.pin(cn.getPackageName(), "", labels[i]);
            save();
            reload();
        }).show();
    }

    private void commit(int id, AppWidgetProviderInfo info) {
        pending = 0;
        if (desk.find(id) == null && info.provider != null) desk.bind(id, info.provider.flattenToString(), 2, 2);
        save();
        reload();
    }

    private void dropPending() {
        if (pending != 0 && host != null) {
            try {
                host.deleteAppWidgetId(pending);
            } catch (Exception ignored) {
            }
        }
        pending = 0;
    }

    private void removeSlot(int id) {
        if (!desk.remove(id)) return;
        if (id > 0 && host != null) {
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
        int[] next = sizes[(at + 1) % sizes.length];
        if (!desk.resize(id, next[0], next[1])) return;
        save();
        requestLayout();
    }

    private void openTile(WidgetDesk.Slot s) {
        if (s.shortcut != null && !s.shortcut.isEmpty()) App.I.apps.startShortcut(s.pkg, s.shortcut);
        else App.I.apps.launch(s.pkg);
    }

    private boolean drag(int id, View cell, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cell.setTag(RTag.of(e.getRawX(), e.getRawY()));
                return true;
            case MotionEvent.ACTION_MOVE: {
                RTag t = (RTag) cell.getTag();
                if (t == null) return true;
                float dx = e.getRawX() - t.x, dy = e.getRawY() - t.y;
                if (dx * dx + dy * dy > dp(8) * dp(8)) t.moved = true;
                if (t.moved) {
                    cell.setTranslationX(dx);
                    cell.setTranslationY(dy);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                RTag t = (RTag) cell.getTag();
                cell.setTag(null);
                if (t != null && t.moved && gridCell > 0) {
                    float cx = cell.getLeft() + cell.getTranslationX() + cell.getWidth() / 2f;
                    float cy = cell.getTop() + cell.getTranslationY() + cell.getHeight() / 2f;
                    int col = Math.max(0, Math.min(WidgetDesk.COLS - 1, (int) ((cx - gridPad) / gridCell)));
                    int row = Math.max(0, Math.min(WidgetDesk.ROWS - 1, (int) ((cy - gridTop) / gridCell)));
                    desk.move(id, col, row);
                    save();
                }
                cell.setTranslationX(0);
                cell.setTranslationY(0);
                requestLayout();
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
                AppWidgetProviderInfo info = host == null ? null : manager().getAppWidgetInfo(s.appWidgetId);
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

    private FrameLayout widgetCell(WidgetDesk.Slot s, AppWidgetProviderInfo info) {
        FrameLayout cell = cellShell(s, "Widget");
        try {
            AppWidgetHostView hv = host.createView(act, s.appWidgetId, info);
            hv.setAppWidget(s.appWidgetId, info);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            lp.topMargin = dp(36);
            cell.addView(hv, lp);
        } catch (Exception e) {
            Log.w(App.TAG, "widget view: " + e);
        }
        return cell;
    }

    private FrameLayout tileCell(WidgetDesk.Slot s) {
        FrameLayout cell = cellShell(s, s.label.isEmpty() ? s.pkg : s.label);
        TextView body = new TextView(act);
        body.setText(s.label.isEmpty() ? s.pkg : s.label);
        body.setTextColor(Color.WHITE);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        body.setGravity(Gravity.CENTER);
        body.setOnClickListener(v -> openTile(s));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.topMargin = dp(36);
        cell.addView(body, lp);
        return cell;
    }

    private FrameLayout cellShell(WidgetDesk.Slot s, String title) {
        FrameLayout cell = new FrameLayout(act);
        cell.setBackgroundColor(0x66101828);
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackgroundColor(0x332F6BFF);
        TextView label = new TextView(act);
        label.setText(title);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setSingleLine(true);
        label.setPadding(dp(8), 0, dp(4), 0);
        label.setOnTouchListener((v, e) -> drag(s.appWidgetId, cell, e));
        TextView resize = chip("Size");
        resize.setOnClickListener(v -> cycle(s.appWidgetId));
        TextView remove = chip("Remove");
        remove.setOnClickListener(v -> removeSlot(s.appWidgetId));
        head.addView(label, new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        head.addView(resize);
        head.addView(remove);
        cell.addView(head, new LayoutParams(LayoutParams.MATCH_PARENT, dp(36)));
        return cell;
    }

    private TextView chip(String text) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setBackgroundColor(0x553A4A66);
        return t;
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
