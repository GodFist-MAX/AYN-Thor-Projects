package dev.thorfiles.edit;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.ViewParent;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;
import dev.thorfiles.view.ViewIcons;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Keys to write text and code with, for fingers and for the controller. What is typed on them stays inside the app and
 * never passes through a keyboard app.
 */
final class CodeKeys extends Drawn implements PadView {
    enum Does {
        TYPE, SHIFT, PAGE, SPACE, ENTER, DELETE, TAB, LEFT, RIGHT, UP, DOWN, SELECT, CUT, COPY, PASTE, CLOSE;

        /** Goes on while the key is held. */
        boolean repeats() {
            return this == DELETE || this == SPACE || this == LEFT || this == RIGHT || this == UP || this == DOWN;
        }
    }

    interface Out {
        void type(String s);

        /** far: a whole word. */
        void does(Does what, boolean far);

        /** Whether moving the caret selects. */
        boolean selects();
    }

    private static final String[] QWERTY = {"1234567890", "qwertyuiop", "asdfghjkl'", "zxcvbnm,.-"};
    private static final String[] QWERTZ = {"1234567890", "qwertzuiop", "asdfghjkl'", "yxcvbnm,.-"};
    private static final String[] AZERTY = {"1234567890", "azertyuiop", "qsdfghjklm", "wxcvbn',.-"};
    private static final String[] SIGNS = {"1234567890", "!?@#$%&*+=", "()[]{}<>/\\", "'\"`:;,.-_|"};
    private static final String[] ACCENTS = {"^~°€£¥§µ±×", "àáâäãåæçèé", "êëìíîïñòóô", "öõøœßùúûüÿ"};
    /** What code is full of, for languages with brackets, for markup, and for plain text. */
    private static final String CODE = "{}()[];=\"/", MARKUP = "<>/=\"&;-'#", TEXT = "#*_-`[]()>", SHELL = "$|&{}()\"/-", YAML = ":-#\"'{}[]_";
    private static final long FIRST = 380, NEXT = 55;

    private final Out out;
    private final TextPaint ink = Type.BODY.paint(k.context, look.text), small = Type.LABEL.paint(k.context, look.text);
    private final float large = ink.getTextSize(), label = small.getTextSize();
    private final List<Key> keys = new ArrayList<>();
    private final String often;
    /** One row that stands above Android's keyboard, with what that one lacks. */
    private final boolean strip;
    private final Runnable repeat = this::repeat;
    private int rows, page, shift;
    private Key now, down;

    private static final class Key {
        final String sign;
        final Icon icon;
        final Does does;
        final int row;
        final float left, right;

        Key(String sign, Icon icon, Does does, int row, float left, float right) {
            this.sign = sign;
            this.icon = icon;
            this.does = does;
            this.row = row;
            this.left = left;
            this.right = right;
        }
    }

    CodeKeys(Kit k, Syntax syntax, boolean strip, Out out) {
        super(k, 10);
        this.out = out;
        this.strip = strip;
        often = often(syntax);
        fill();
        now = strip ? keys.get(0) : keys.get(at(4, 0.5f));
        setClickable(true);
        setContentDescription("Keyboard");
    }

    private static String often(Syntax s) {
        if (s == Syntax.NONE || s instanceof Markdown) return TEXT;
        switch (s.name) {
            case "HTML":
            case "XML":
                return MARKUP;
            case "Shell":
            case "PowerShell":
            case "Batch":
                return SHELL;
            case "YAML":
            case "INI":
            case "TOML":
                return YAML;
            default:
                return CODE;
        }
    }

    private static String[] letters() {
        switch (Locale.getDefault().getLanguage()) {
            case "de":
            case "cs":
            case "hu":
            case "pl":
                return QWERTZ;
            case "fr":
                return AZERTY;
            default:
                return QWERTY;
        }
    }

    private void fill() {
        keys.clear();
        if (strip) {
            add(0, 0, 1.1f, ViewIcons.TAB_KEY, Does.TAB);
            for (int i = 0; i < often.length(); i++) keys.add(new Key(often.substring(i, i + 1), null, Does.TYPE, 0, (1.1f + i * 0.79f) / 11, (1.1f + (i + 1) * 0.79f) / 11));
            add(0, 9, 10, Icons.CHEVRON_LEFT, Does.LEFT, 11);
            add(0, 10, 11, Icons.CHEVRON_RIGHT, Does.RIGHT, 11);
            rows = 1;
            return;
        }
        add(0, 0, 1.2f, ViewIcons.TAB_KEY, Does.TAB);
        add(0, 1.2f, 2.3f, ViewIcons.SELECT, Does.SELECT);
        add(0, 2.3f, 3.4f, Icons.CUT, Does.CUT);
        add(0, 3.4f, 4.5f, Icons.COPY, Does.COPY);
        add(0, 4.5f, 5.6f, Icons.PASTE, Does.PASTE);
        add(0, 5.6f, 6.7f, Icons.CHEVRON_LEFT, Does.LEFT);
        add(0, 6.7f, 7.8f, Icons.CHEVRON_UP, Does.UP);
        add(0, 7.8f, 8.9f, Icons.CHEVRON_DOWN, Does.DOWN);
        add(0, 8.9f, 10, Icons.CHEVRON_RIGHT, Does.RIGHT);
        row(1, often);
        String[] all = page == 0 ? letters() : page == 1 ? SIGNS : ACCENTS;
        for (int r = 0; r < all.length; r++) row(r + 2, all[r]);
        int r = all.length + 2;
        add(r, 0, 1.2f, ViewIcons.SHIFT, Does.SHIFT);
        keys.add(new Key(page == 0 ? "#+=" : page == 1 ? "äöü" : "abc", null, Does.PAGE, r, 0.12f, 0.26f));
        keys.add(new Key("Space", null, Does.SPACE, r, 0.26f, 0.7f));
        add(r, 7, 8.5f, ViewIcons.DELETE_BACK, Does.DELETE);
        add(r, 8.5f, 10, ViewIcons.ENTER, Does.ENTER);
        rows = r + 1;
    }

    private void row(int r, String signs) {
        int n = signs.length();
        for (int i = 0; i < n; i++) {
            String s = signs.substring(i, i + 1);
            boolean upper = shift > 0 && page != 1 && r > 2 && Character.isLetter(s.charAt(0));
            keys.add(new Key(upper ? upper(s) : s, null, Does.TYPE, r, i / (float) n, (i + 1) / (float) n));
        }
    }

    private void add(int row, float left, float right, Icon icon, Does does) {
        add(row, left, right, icon, does, strip ? 11 : 10);
    }

    private void add(int row, float left, float right, Icon icon, Does does, float of) {
        keys.add(new Key(null, icon, does, row, left / of, right / of));
    }

    private static String upper(String s) {
        return s.equals("ß") ? "ẞ" : s.toUpperCase(Locale.ROOT);
    }

    /** The same place on another page or after another shift. */
    private void fillAgain() {
        int row = now.row;
        float mid = (now.left + now.right) / 2;
        fill();
        now = keys.get(at(row, mid));
        invalidate();
    }

    private int at(int row, float mid) {
        for (int i = 0; i < keys.size(); i++) {
            Key key = keys.get(i);
            if (key.row == row && mid >= key.left - 0.0001f && mid < key.right + 0.0001f) return i;
        }
        return 0;
    }

    /** Something outside that the keys show is different, such as whether moving selects. */
    void fresh() {
        invalidate();
    }

    // Drawing.

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), high = getHeight() / (float) rows, in = k.dp(strip ? 1.5 : 2.5);
        for (Key key : keys) {
            float l = key.left * w + in, t = key.row * high + in, r = key.right * w - in, b = (key.row + 1) * high - in;
            boolean on = key.does == Does.SHIFT && shift > 0 || key.does == Does.SELECT && out.selects();
            int fill = key == down ? look.press : on ? k.accent : key.does == Does.TYPE && key.row > 1 ? look.card : look.field;
            box(c, l, t, r, b, k.dp(8), fill);
            if (fill == look.field) frame(c, l, t, r, b, k.dp(8), 1, look.line);
            int color = on ? look.on(fill) : look.text;
            if (key.icon != null) {
                float s = Math.min(k.dp(22), (b - t) * 0.7f);
                key.icon.draw(c, (l + r - s) / 2, (t + b - s) / 2, s, color);
                // Shift pressed twice stays.
                if (key.does == Does.SHIFT && shift == 2) box(c, (l + r) / 2 - k.dp(7), b - k.dp(6), (l + r) / 2 + k.dp(7), b - k.dp(4), k.dp(1), color);
            } else {
                TextPaint p = key.does == Does.TYPE ? ink : small;
                p.setColor(color);
                // No larger than the key, which has less room with large texts and on a small display.
                p.setTextSize(Math.min(p == ink ? large : label, (b - t) * 0.74f));
                float wide = p.measureText(key.sign), most = r - l - k.dp(4);
                if (wide > most) p.setTextSize(p.getTextSize() * most / wide);
                c.drawText(key.sign, (l + r) / 2 - p.measureText(key.sign) / 2, (t + b) / 2 - (p.ascent() + p.descent()) / 2, p);
            }
        }
    }

    // What the keys do.

    private void type(Key key, boolean second) {
        switch (key.does) {
            case TYPE:
                out.type(second ? upper(key.sign) : key.sign);
                // One capital, unless shift was pressed twice.
                if (shift == 1) {
                    shift = 0;
                    fillAgain();
                }
                break;
            case SPACE:
                out.type(" ");
                break;
            case SHIFT:
                shift = (shift + 1) % 3;
                fillAgain();
                break;
            case PAGE:
                turn();
                break;
            case ENTER:
            case DELETE:
            case TAB:
            case LEFT:
            case RIGHT:
            case UP:
            case DOWN:
            case SELECT:
            case CUT:
            case COPY:
            case PASTE:
            case CLOSE:
                out.does(key.does, second);
                invalidate();
                break;
            default:
                throw new AssertionError(key.does);
        }
    }

    private void turn() {
        page = (page + 1) % 3;
        fillAgain();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = under(e.getX(), e.getY());
                if (down == null) break;
                now = down;
                Key key = down;
                type(key, false);
                if (key.does.repeats()) postDelayed(repeat, FIRST);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                down = null;
                removeCallbacks(repeat);
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private Key under(float x, float y) {
        int row = (int) (y * rows / getHeight());
        float mid = x / getWidth();
        for (Key key : keys) if (key.row == row && mid >= key.left && mid < key.right) return key;
        return null;
    }

    private void repeat() {
        if (down == null) return;
        type(down, false);
        postDelayed(repeat, NEXT);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(repeat);
    }

    // The controller.

    @Override
    public boolean comesFirst() {
        return !strip;
    }

    @Override
    public boolean takesFocus() {
        return !strip;
    }

    @Override
    public String hint() {
        switch (now.does) {
            case TYPE:
            case SPACE:
                return "Type";
            case SHIFT: return "Capital letters";
            case PAGE: return "More symbols";
            case ENTER: return "New line";
            case DELETE: return "Delete";
            case TAB: return "Tab";
            case LEFT:
            case RIGHT:
            case UP:
            case DOWN:
                return "Move";
            case SELECT: return out.selects() ? "Stop selecting" : "Select";
            case CUT: return "Cut";
            case COPY: return "Copy";
            case PASTE: return "Paste";
            case CLOSE: return "Close";
            default: throw new AssertionError(now.does);
        }
    }

    @Override
    public boolean ring(Rect r) {
        float w = getWidth(), high = getHeight() / (float) rows;
        r.set(Math.round(now.left * w), Math.round(now.row * high), Math.round(now.right * w), Math.round((now.row + 1) * high));
        return true;
    }

    @Override
    public void enter(Press.Key way, Rect from) {
        if (from == null || way == null || getWidth() == 0) return;
        float mid = Math.max(0, Math.min(0.999f, from.exactCenterX() / getWidth()));
        if (way == Press.Key.DOWN) now = keys.get(at(0, mid));
        else if (way == Press.Key.UP) now = keys.get(at(rows - 1, mid));
    }

    @Override
    public boolean press(Press p) {
        switch (p.key) {
            case A:
                type(now, p.second);
                return true;
            case B:
                if (p.second || p.again) return false;
                out.does(Does.CLOSE, false);
                return true;
            case X:
                out.does(Does.DELETE, p.second);
                return true;
            case Y:
                if (p.second) return false;
                out.type(" ");
                return true;
            case L1:
                out.does(Does.LEFT, p.second);
                return true;
            case R1:
                out.does(Does.RIGHT, p.second);
                return true;
            case R2:
                if (!p.again) turn();
                return true;
            case START:
                out.does(Does.ENTER, false);
                return true;
            case UP:
            case DOWN:
            case LEFT:
            case RIGHT:
                return !p.second && move(p.key);
            default:
                return false;
        }
    }

    private boolean move(Press.Key way) {
        int row = now.row + (way == Press.Key.UP ? -1 : way == Press.Key.DOWN ? 1 : 0);
        // Above the first row are the tabs. Below the last one comes the first one again.
        if (row < 0) return false;
        if (row >= rows) row = 0;
        float mid = (now.left + now.right) / 2;
        if (way == Press.Key.LEFT) mid = now.left <= 0.001f ? 0.999f : now.left - 0.01f;
        if (way == Press.Key.RIGHT) mid = now.right >= 0.999f ? 0.001f : now.right + 0.01f;
        Rect before = new Rect();
        ring(before);
        now = keys.get(at(row, mid));
        for (ViewParent v = getParent(); v != null; v = v.getParent()) {
            if (v instanceof Stage) ((Stage) v).ringMoves(before, this);
        }
        invalidate();
        return true;
    }
}
