package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.Editable;
import android.text.Selection;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * A keyboard for the controller. It stays inside the app, so what is typed on it, also a password, never passes through
 * a keyboard app.
 */
final class PadKeys extends Overlay {
    private static final String[] QWERTY = {"1234567890", "qwertyuiop", "asdfghjkl'", "zxcvbnm,.-"};
    private static final String[] QWERTZ = {"1234567890", "qwertzuiop", "asdfghjkl'", "yxcvbnm,.-"};
    private static final String[] AZERTY = {"1234567890", "azertyuiop", "qsdfghjklm", "wxcvbn',.-"};
    private static final String[] SIGNS = {"1234567890", "!?@#$%&*()", "-_=+/\\|~^\"", "[]{}<>:;'€"};
    private static final String[] ACCENTS = {"àáâäãåæçèé", "êëìíîïñòóô", "öõøœßùúûüÿ", "ÄÖÜ¿¡«»…„“"};
    private static final int SHIFT = 1, PAGE = 2, SPACE = 3, LEFT = 4, RIGHT = 5, DELETE = 6, DONE = 7;

    private final Field field;
    private final EditText edit;
    private final List<Key> keys = new ArrayList<>();
    private Stage at;
    private Board board;
    private int page, shift;
    private Key now;
    private boolean done;

    private static final class Key {
        final String sign;
        final int does;
        final int row;
        final float left, right;

        Key(String sign, int does, int row, float left, float right) {
            this.sign = sign;
            this.does = does;
            this.row = row;
            this.left = left;
            this.right = right;
        }
    }

    PadKeys(Field field) {
        this.field = field;
        edit = field.edit;
        fill();
        now = keys.get(14);
    }

    private String[] letters() {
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
        String[] rows = page == 0 ? letters() : page == 1 ? SIGNS : ACCENTS;
        for (int r = 0; r < rows.length; r++) {
            for (int i = 0; i < rows[r].length(); i++) {
                String s = rows[r].substring(i, i + 1);
                keys.add(new Key(shift > 0 && page != 1 ? upper(s) : s, 0, r, i / 10f, (i + 1) / 10f));
            }
        }
        int r = rows.length;
        keys.add(new Key("⇧", SHIFT, r, 0, 0.1f));
        keys.add(new Key(page == 0 ? "#+=" : page == 1 ? "äöü" : "abc", PAGE, r, 0.1f, 0.24f));
        keys.add(new Key("Space", SPACE, r, 0.24f, 0.56f));
        keys.add(new Key("◂", LEFT, r, 0.56f, 0.65f));
        keys.add(new Key("▸", RIGHT, r, 0.65f, 0.74f));
        keys.add(new Key("⌫", DELETE, r, 0.74f, 0.85f));
        keys.add(new Key("Done", DONE, r, 0.85f, 1));
    }

    private static String upper(String s) {
        return s.equals("ß") ? "ẞ" : s.toUpperCase(Locale.ROOT);
    }

    /** The same place on another page or after another shift. */
    private void fillAgain() {
        int i = keys.indexOf(now);
        fill();
        now = keys.get(Math.max(0, i));
        board.invalidate();
    }

    @Override
    protected boolean shade() {
        return false;
    }

    @Override
    protected boolean onLock() {
        return true;
    }

    @Override
    protected boolean moves() {
        return false;
    }

    @Override
    public boolean ownHints() {
        return true;
    }

    @Override
    protected int side() {
        return Gravity.BOTTOM;
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        return new FrameLayout.LayoutParams(Math.min(k.dp(720), width), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    }

    @Override
    protected View make(Kit k) {
        at = stage();
        board = new Board(k);
        Hints h = new Hints(k);
        h.set(Arrays.asList(new Hints.Hint("A", "Type"), new Hints.Hint("X", "Delete"), new Hints.Hint("Y", "Space"), new Hints.Hint("B", "Close"),
                new Hints.Hint("Start", "Done"), new Hints.Hint("L2 + A", "Capital"), new Hints.Hint("R2", "Signs"), new Hints.Hint("L1", "Left"), new Hints.Hint("R1", "Right")));
        ViewGroup l = k.column(board, h);
        l.setBackground(k.box(k.look.menu, 16));
        l.setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(4));
        l.setElevation(k.dp(10));
        l.setClickable(false);
        at.keyboard(this, board.height() + k.dp(40));
        return l;
    }

    @Override
    protected View first() {
        return board;
    }

    @Override
    protected void closed() {
        if (at != null) at.keyboard(this, 0);
        if (done) field.finish();
        else field.stop();
    }

    @Override
    public boolean press(Press p) {
        switch (p.key) {
            case A:
                type(now, p.second);
                break;
            case B:
                close();
                break;
            case X:
                delete();
                break;
            case Y:
                insert(" ");
                break;
            case L1:
                cursor(-1, p.second);
                break;
            case R1:
                cursor(1, p.second);
                break;
            case R2:
                page = (page + 1) % 3;
                fillAgain();
                break;
            case START:
                finish();
                break;
            case UP:
            case DOWN:
            case LEFT:
            case RIGHT:
                move(p.key);
                break;
            default:
                break;
        }
        return true;
    }

    private void finish() {
        done = true;
        close();
    }

    private void move(Press.Key way) {
        int row = now.row + (way == Press.Key.UP ? -1 : way == Press.Key.DOWN ? 1 : 0), rows = keys.get(keys.size() - 1).row + 1;
        row = (row + rows) % rows;
        float mid = (now.left + now.right) / 2;
        if (way == Press.Key.LEFT) mid = now.left <= 0.001f ? 0.999f : now.left - 0.01f;
        if (way == Press.Key.RIGHT) mid = now.right >= 0.999f ? 0.001f : now.right + 0.01f;
        for (Key k : keys) {
            if (k.row == row && mid >= k.left - 0.0001f && mid < k.right + 0.0001f) {
                now = k;
                break;
            }
        }
        board.invalidate();
    }

    private void type(Key k, boolean capital) {
        switch (k.does) {
            case SHIFT:
                shift = (shift + 1) % 3;
                fillAgain();
                break;
            case PAGE:
                page = (page + 1) % 3;
                fillAgain();
                break;
            case SPACE:
                insert(" ");
                break;
            case LEFT:
                cursor(-1, false);
                break;
            case RIGHT:
                cursor(1, false);
                break;
            case DELETE:
                delete();
                break;
            case DONE:
                finish();
                break;
            default:
                insert(capital ? upper(k.sign) : k.sign);
                // One capital, unless shift was pressed twice.
                if (shift == 1) {
                    shift = 0;
                    fillAgain();
                }
        }
    }

    private void insert(String s) {
        Editable e = edit.getText();
        int a = Math.max(0, Math.min(edit.getSelectionStart(), edit.getSelectionEnd())), b = Math.max(0, Math.max(edit.getSelectionStart(), edit.getSelectionEnd()));
        e.replace(a, b, s);
        Selection.setSelection(e, Math.min(e.length(), a + s.length()));
        board.invalidate();
    }

    private void delete() {
        Editable e = edit.getText();
        int a = Math.min(edit.getSelectionStart(), edit.getSelectionEnd()), b = Math.max(edit.getSelectionStart(), edit.getSelectionEnd());
        if (a == b) a = a > 0 ? Character.offsetByCodePoints(e, a, -1) : 0;
        if (a < b) e.delete(a, b);
        board.invalidate();
    }

    private void cursor(int way, boolean far) {
        Editable e = edit.getText();
        int i = way < 0 ? Math.min(edit.getSelectionStart(), edit.getSelectionEnd()) : Math.max(edit.getSelectionStart(), edit.getSelectionEnd());
        boolean selected = edit.getSelectionStart() != edit.getSelectionEnd();
        if (far) i = way < 0 ? 0 : e.length();
        else if (!selected) i += way;
        edit.setSelection(Math.max(0, Math.min(e.length(), i)));
        board.invalidate();
    }

    /** The keys, and above them the text as far as it fits, because the field itself may be anywhere. */
    private final class Board extends Drawn implements PadView {
        private final TextPaint text, sign;
        private final int line, keyHeight;
        private Key down;

        Board(Kit k) {
            super(k, 10);
            text = Type.BODY.paint(k.context, look.text);
            sign = Type.BODY.paint(k.context, look.text);
            line = k.dp(38);
            keyHeight = k.dp(38);
            setClickable(true);
            setContentDescription(field.label());
        }

        int height() {
            return line + (keys.get(keys.size() - 1).row + 1) * keyHeight;
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), height());
        }

        @Override
        public boolean press(Press p) {
            return false;
        }

        @Override
        public boolean ring(Rect out) {
            float w = getWidth();
            out.set(Math.round(now.left * w), line + now.row * keyHeight, Math.round(now.right * w), line + (now.row + 1) * keyHeight);
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            drawText(c);
            float w = getWidth(), in = k.dp(2);
            for (Key key : keys) {
                float l = key.left * w + in, t = line + key.row * keyHeight + in, r = key.right * w - in, b = line + (key.row + 1) * keyHeight - in;
                boolean on = key.does == SHIFT && shift > 0;
                int fill = key == down ? look.press : on ? k.accent : key.does == 0 ? look.card : look.bar;
                box(c, l, t, r, b, k.dp(8), fill);
                sign.setColor(on ? look.on(fill) : look.text);
                String s = key.does == SHIFT && shift == 2 ? "⇪" : key.sign;
                c.drawText(s, (l + r) / 2 - sign.measureText(s) / 2, (t + b) / 2 - (sign.ascent() + sign.descent()) / 2, sign);
            }
        }

        private void drawText(Canvas c) {
            CharSequence e = edit.getText();
            boolean hide = field instanceof Password && !((Password) field).shows();
            int a = Math.max(0, Math.min(edit.getSelectionStart(), edit.getSelectionEnd())), b = Math.max(a, Math.max(edit.getSelectionStart(), edit.getSelectionEnd()));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < e.length(); i++) s.append(hide ? '•' : e.charAt(i) == '\n' ? '↵' : e.charAt(i));
            float left = k.dp(8), room = getWidth() - 2 * left, before = text.measureText(s, 0, a), cursor = text.measureText(s, 0, b);
            float shiftLeft = Math.max(0, cursor - room * 0.8f), mid = k.dp(16);
            c.save();
            c.clipRect(left - k.dp(2), 0, left + room + k.dp(2), line);
            if (b > a) box(c, left + before - shiftLeft, mid - k.dp(12), left + cursor - shiftLeft, mid + k.dp(12), k.dp(3), k.mark());
            c.drawText(s, 0, s.length(), left - shiftLeft, mid - (text.ascent() + text.descent()) / 2, text);
            box(c, left + cursor - shiftLeft - k.dp(1), mid - k.dp(12), left + cursor - shiftLeft + k.dp(1), mid + k.dp(12), 0, k.accent);
            c.restore();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                down = null;
                for (Key key : keys) {
                    float x = e.getX() / getWidth(), y = (e.getY() - line) / keyHeight;
                    if (x >= key.left && x < key.right && y >= key.row && y < key.row + 1) down = key;
                }
                if (down != null) {
                    now = down;
                    type(down, false);
                }
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                down = null;
            }
            invalidate();
            return true;
        }
    }
}
