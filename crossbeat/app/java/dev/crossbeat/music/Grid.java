package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;

/** A scrolling list, or a grid with several columns. The highlight moves inside it and remembers its place. */
final class Grid extends GridView implements Nav.Item {
    /** What the list shows. Every cell is as tall as the others. */
    interface Source {
        int count();

        View cell(View old, int position);

        void light(View cell, boolean on);

        void click(int position);

        default boolean options(int position) {
            return false;
        }

        /** The last rows came into view, so a longer list can load more. */
        default void end() {}
    }

    private final Source source;
    private final int columns, gap, cellHeight;
    private int cursor;
    private boolean lit;
    private int glideTo = -1;
    /** The row to show at the top as soon as the list is laid out, or -1. */
    private int placing = -1;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override
        public int getCount() {
            return source.count();
        }

        @Override
        public Object getItem(int position) {
            return null;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View old, ViewGroup parent) {
            View v = source.cell(old, position);
            source.light(v, lit && position == cursor);
            if (position >= source.count() - columns * 3) post(source::end);
            return v;
        }
    };

    /** @param cellHeight of every cell, without the gap between rows */
    Grid(Context ctx, int columns, int cellHeight, int gap, Source source) {
        super(ctx);
        this.source = source;
        this.columns = columns;
        this.cellHeight = cellHeight;
        this.gap = gap;
        setNumColumns(columns);
        setVerticalSpacing(gap);
        setHorizontalSpacing(gap);
        setStretchMode(STRETCH_COLUMN_WIDTH);
        setSelector(new ColorDrawable(Color.TRANSPARENT));
        setCacheColorHint(Color.TRANSPARENT);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setFocusable(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        setAdapter(adapter);
    }

    /** The list changed: shows it again and keeps the highlight on a row that exists. */
    void refresh() {
        cursor = Math.max(0, Math.min(cursor, source.count() - 1));
        adapter.notifyDataSetChanged();
    }

    /** Redraws the visible cells without loading them again. */
    void rebind() {
        for (int i = 0; i < getChildCount(); i++) {
            int position = getFirstVisiblePosition() + i;
            if (position < source.count()) source.cell(getChildAt(i), position);
        }
    }

    int cursor() {
        return cursor;
    }

    /** Puts the highlight on a row and shows it near the top. */
    void place(int position) {
        cursor = Math.max(0, Math.min(position, source.count() - 1));
        glideTo = -1;
        removeCallbacks(glide);
        placing = Math.max(0, cursor / columns - 1) * columns;
        requestLayout();
        relight();
    }

    /** After its content changed, a GridView first goes back to where it was, whatever was asked of it before. */
    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (placing < 0 || getChildCount() == 0 || getHeight() == 0) return;
        int to = placing;
        placing = -1;
        setSelection(to);
        super.layoutChildren();
        // It leaves a row alone that is in view already.
        int left = Math.min(rowTop(to), bottom()) - offset();
        if (left != 0) scrollListBy(left);
    }

    private void relight() {
        for (int i = 0; i < getChildCount(); i++) source.light(getChildAt(i), lit && getFirstVisiblePosition() + i == cursor);
    }

    @Override
    public boolean isEnabled() {
        return super.isEnabled() && (source == null || source.count() > 0);
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        relight();
        if (on) follow();
    }

    @Override
    public void navClick() {
        if (cursor < source.count()) source.click(cursor);
    }

    @Override
    public boolean navOptions() {
        return cursor < source.count() && source.options(cursor);
    }

    @Override
    public boolean navMove(int dir, int repeat) {
        int n = source.count(), to = cursor;
        // A held direction goes faster the longer it's held, so a long library doesn't take minutes.
        int step = columns * (repeat > 60 ? 12 : repeat > 36 ? 6 : repeat > 18 ? 3 : 1);
        switch (dir) {
            case Nav.UP:
                if (cursor < columns) return repeat > 0 && cursor > 0;
                to = Math.max(cursor % columns, cursor - step);
                break;
            case Nav.DOWN:
                if (cursor / columns >= (n - 1) / columns) return repeat > 0;
                to = Math.min(n - 1, cursor + step);
                break;
            case Nav.LEFT:
                if (cursor % columns == 0) return false;
                to = cursor - 1;
                break;
            default:
                if (cursor % columns == columns - 1 || cursor + 1 >= n) return false;
                to = cursor + 1;
        }
        cursor = to;
        relight();
        follow();
        return true;
    }

    /** Comes in at the remembered row while it's in view, else at the visible row that is nearest. */
    @Override
    public void navEnter(int dir, Rect from) {
        int y = offset(), top = rowTop(cursor);
        if (top >= y && top + cellHeight <= y + getHeight()) return;
        int row = dir == Nav.DOWN ? 0 : Math.max(0, Math.min(from.centerY(), getHeight() - 1)) / (cellHeight + gap);
        int first = (y + cellHeight / 2) / (cellHeight + gap);
        cursor = Math.max(0, Math.min((first + row) * columns, source.count() - 1));
        relight();
        follow();
    }

    @Override
    public void navRect(Rect out) {
        View v = getChildAt(cursor - getFirstVisiblePosition());
        if (v != null) out.set(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
        else out.set(0, 0, getWidth(), getHeight());
    }

    private int rowTop(int position) {
        return position / columns * (cellHeight + gap);
    }

    /** How far the content is scrolled. */
    private int offset() {
        View v = getChildAt(0);
        return v == null ? 0 : rowTop(getFirstVisiblePosition()) + getPaddingTop() - v.getTop();
    }

    /** Scrolls so the highlighted row has a neighbor in view on both sides. */
    private void follow() {
        int h = getHeight() - getPaddingTop() - getPaddingBottom(), row = cellHeight + gap;
        if (h <= 0) return;
        int from = glideTo >= 0 ? glideTo : offset(), top = rowTop(cursor), room = Math.min(row, (h - cellHeight) / 2);
        int to = Math.max(top + cellHeight + room - h, Math.min(from, top - room));
        glideTo = Math.max(0, Math.min(to, bottom()));
        removeCallbacks(glide);
        glide.run();
    }

    /** The offset at the end of the list. */
    private int bottom() {
        int rows = (source.count() + columns - 1) / columns, h = getHeight() - getPaddingTop() - getPaddingBottom();
        return Math.max(0, rows * (cellHeight + gap) - gap - h);
    }

    private final Runnable glide = new Runnable() {
        @Override
        public void run() {
            int now = offset(), left = glideTo - now;
            if (glideTo < 0 || left == 0) {
                glideTo = -1;
                return;
            }
            // Far away, such as after a long list was filled again: jump most of the way.
            if (Math.abs(left) > getHeight() * 3) {
                setSelection(Math.max(0, glideTo / (cellHeight + gap) * columns));
                postOnAnimation(this);
                return;
            }
            scrollListBy(Math.abs(left) < 4 ? left : Math.round(left * 0.34f));
            if (offset() == now) glideTo = -1;
            else postOnAnimation(this);
        }
    };
}
