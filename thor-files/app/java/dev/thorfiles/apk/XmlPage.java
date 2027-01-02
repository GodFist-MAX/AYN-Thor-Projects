package dev.thorfiles.apk;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.Resources;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Shows XML that was compiled for Android as text. */
final class XmlPage extends Screen {
    interface From {
        String read(Stop stop) throws IOException;
    }

    /** A long name goes on in the next row after one of these. */
    private static final String BREAKS = "./_-:;,|\"=";

    private final String title;
    private final Spot file;
    private final StopSwitch reading;
    private String[] lines;
    private Exception fault;

    private Kit k;
    /** What shows in each row: a line, and where it goes on if it is too long for one. */
    private final List<int[]> rows = new ArrayList<>();
    private int wide;

    XmlPage(String title, Spot file, From from) {
        this.title = title;
        this.file = file;
        reading = Work.run(stop -> Deck.ask(file.source, () -> from.read(stop), stop), s -> {
            lines = s.split("\n");
            again();
        }, e -> {
            fault = e;
            again();
        });
    }

    /** @param table the resources of the app that it belongs to, which has the names for its numbers, or null */
    static String text(byte[] xml, byte[] table) throws IOException {
        if (xml == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This file isn't there any more.");
        if (!Xml.fits(xml)) return new String(xml, StandardCharsets.UTF_8);
        Table names = null;
        try {
            if (table != null) names = new Table(table);
        } catch (SourceException e) {
            // Then the numbers stand there as they are.
        }
        return XmlText.of(Xml.read(xml), names, XmlPage::system);
    }

    private static String system(int id) {
        try {
            String s = Resources.getSystem().getResourceName(id);
            return s.substring(s.indexOf(':') + 1);
        } catch (Resources.NotFoundException e) {
            return null;
        }
    }

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return title;
    }

    @Override
    protected Spot spot() {
        return file;
    }

    @Override
    protected void closed() {
        reading.stop();
    }

    @Override
    protected List<Hints.Hint> hints(boolean shifted) {
        return lines == null ? Hints.of("B", "Back") : Hints.of("A", "Copy the line", "X", "Copy all", "B", "Back");
    }

    @Override
    protected boolean press(Press p) {
        if (lines == null || !p.is(Press.Key.X)) return false;
        copyAll();
        return true;
    }

    private void copyAll() {
        copy(String.join("\n", lines), "All of it is on the clipboard.");
    }

    private void copy(String s, String said) {
        Deck.context().getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(title, s));
        Say.it(said);
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        if (lines == null) {
            Kit.fill(top, fault == null ? k.empty(Icons.CODE, "Looking into it", title, null) : k.empty(Icons.WARNING, "This file can't be read", Say.why(fault), null));
            return;
        }
        TextView name = k.text(Type.TITLE, title);
        name.setAccessibilityHeading(true);
        // All of it stands on the page that this one came from.
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout head = k.line(k.grow(name), k.gap(12), k.button(Icons.COPY, "Copy all", this::copyAll));
        wide = 0;
        Lines list = new Lines(k, new Text());
        list.setPadding(k.dp(16), 0, k.dp(16), k.dp(16));
        list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (wrap(r - l - k.dp(52))) v.post(list::changed);
        });
        wrap(k.context.getResources().getDisplayMetrics().widthPixels - k.dp(52));
        Kit.fill(top, k.column(k.pad(head, 16, 10), k.growDown(list)));
    }

    /** Fills the rows for this width. False if they are right already. */
    private boolean wrap(int width) {
        int most = Math.max(20, (int) (width / Type.MONO.paint(k.context, 0).measureText("0")));
        if (most == wide) return false;
        wide = most;
        rows.clear();
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            int in = 0;
            while (in < s.length() && s.charAt(in) == ' ') in++;
            in = Math.min(in, most / 2);
            int then = Math.min(in + 4, most / 2);
            for (int from = 0, more = 0; ; more = then) {
                int to = Math.min(s.length(), from + most - more);
                if (to < s.length()) to = end(s, from == 0 ? in : from, to, most - then);
                rows.add(new int[] {i, from, to, more});
                if (to >= s.length()) break;
                from = to;
            }
        }
        return true;
    }

    /** Where a row ends that begins at from and has room until to: before an attribute, or else after a part of a name. */
    private static int end(String s, int from, int to, int roomBelow) {
        int space = s.lastIndexOf(' ', to), next = s.indexOf(' ', to);
        // What is too long for the row below as well begins in this one.
        if (space > from && (space > (from + to) / 2 || (next < 0 ? s.length() : next) - space - 1 <= roomBelow)) return space + 1;
        for (int i = to; i > from + (to - from) * 2 / 3; i--) if (BREAKS.indexOf(s.charAt(i - 1)) >= 0) return i;
        return to;
    }

    /** Names in the accent's color and values in another one. */
    private CharSequence row(int[] r) {
        String s = lines[r[0]];
        SpannableString all = new SpannableString(" ".repeat(r[3]) + s.substring(r[1], r[2]));
        boolean value = false, name = false;
        int start = 0;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : '\n';
            boolean ends = value ? c == '"' : name && (c == ' ' || c == '>' || c == '\n');
            if (ends) {
                paint(all, r, start, i, value ? k.look.good : k.accent);
                value = name = false;
            } else if (!value && (c == '"' || c == '<')) {
                value = c == '"';
                name = !value;
                start = i + 1;
            }
        }
        return all;
    }

    private static void paint(SpannableString s, int[] r, int from, int to, int color) {
        int a = Math.max(from, r[1]) - r[1] + r[3], b = Math.min(to, r[2]) - r[1] + r[3];
        if (a < b) s.setSpan(new ForegroundColorSpan(color), a, b, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private final class Text extends Lines.Adapter {
        @Override
        public int count() {
            return rows.size();
        }

        @Override
        public int height(int kind, int width) {
            return (int) Math.ceil(Type.MONO.paint(k.context, 0).getFontSpacing() * 1.15f);
        }

        @Override
        public View make(Kit k, int kind) {
            TextView t = k.text(Type.MONO, "");
            t.setSingleLine();
            t.setEllipsize(null);
            t.setHorizontallyScrolling(true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(k.dp(10), 0, k.dp(10), 0);
            return t;
        }

        @Override
        public void bind(View v, int i) {
            ((TextView) v).setText(row(rows.get(i)));
        }

        @Override
        public void click(int i) {
            copy(lines[rows.get(i)[0]].trim(), "This line is on the clipboard.");
        }

        @Override
        public String hint(int i) {
            return "Copy the line";
        }
    }
}
