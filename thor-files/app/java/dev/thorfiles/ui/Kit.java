package dev.thorfiles.ui;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.LayoutParams;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;

/**
 * Makes the views of the app, all in the current {@link Look}. Get one with {@link #of} whenever you build views; it
 * costs nothing. When the look changes, screens and overlays are built again, so views never change their colors.
 */
public final class Kit {
    public final Context context;
    public final Look look;
    /** The color of the pane that this is for, {@link Look#a} unless {@link #pane} says otherwise. */
    public final int accent;
    /** What buttons and boxes are filled with. On a menu or a dialog it is another color than elsewhere, or nobody would see them. */
    public final int fill;
    private final float density;
    private Paint badge;

    private Kit(Context c, Look look, int accent, int fill) {
        context = c;
        this.look = look;
        this.accent = accent;
        this.fill = fill;
        density = c.getResources().getDisplayMetrics().density;
    }

    public static Kit of(Context c) {
        Look l = Look.now();
        return new Kit(c, l, l.a, l.card);
    }

    public static Kit of(View v) {
        return of(v.getContext());
    }

    /** The same with the color of the first or the second pane. */
    public Kit pane(boolean second) {
        return new Kit(context, look, second ? look.b : look.a, fill);
    }

    /** The same for what lies on a menu or a dialog. */
    Kit onMenu() {
        return new Kit(context, look, accent, look.inset);
    }

    /** The surface of marked things, in this pane's color. */
    public int mark() {
        return accent == look.b ? look.markB : look.markA;
    }

    public int dp(double v) {
        return (int) Math.round(v * density);
    }

    Paint badgePaint() {
        if (badge == null) {
            badge = Type.HEAD.paint(context, look.text);
            badge.setTextSize(dp(12));
        }
        return badge;
    }

    // Texts.

    public TextView text(Type type, CharSequence s) {
        return text(type, s, look.text);
    }

    /** The color is one of the inks of the {@link Look}, or made readable with {@link Look#ink}. */
    public TextView text(Type type, CharSequence s, int color) {
        TextView v = new TextView(context);
        type.on(v);
        v.setText(s);
        v.setTextColor(color);
        v.setLinkTextColor(accent);
        v.setHighlightColor(mark());
        return v;
    }

    /** The heading of a group in a list or a form. */
    public TextView head(CharSequence s) {
        TextView v = text(Type.HEAD, s, accent);
        v.setPadding(dp(14), dp(16), dp(14), dp(6));
        v.setAccessibilityHeading(true);
        return v;
    }

    // Buttons.

    public Btn button(String label, Runnable run) {
        return button(null, label, run);
    }

    /** The icon can be null. */
    public Btn button(Icon icon, String label, Runnable run) {
        return new Btn(this, Btn.Style.PLAIN, icon, label).run(run);
    }

    /** The one button of a screen or a question that does what the user came for. */
    public Btn mainButton(Icon icon, String label, Runnable run) {
        return new Btn(this, Btn.Style.MAIN, icon, label).run(run);
    }

    /** For what deletes or replaces something. */
    public Btn dangerButton(Icon icon, String label, Runnable run) {
        return new Btn(this, Btn.Style.DANGER, icon, label).run(run);
    }

    /** Only an icon. The name shows in the line with the buttons. */
    public Btn iconButton(Icon icon, String name, Runnable run) {
        return new Btn(this, Btn.Style.QUIET, icon, name).iconOnly().run(run);
    }

    /** A label without a fill around it, for bars. The icon can be null. */
    public Btn flatButton(Icon icon, String label, Runnable run) {
        return new Btn(this, Btn.Style.QUIET, icon, label).slim().run(run);
    }

    /** An icon with a small label below it, for tool bars. */
    public Btn toolButton(Icon icon, String label, Runnable run) {
        return new Btn(this, Btn.Style.QUIET, icon, label).upright().run(run);
    }

    // Lines of a form or a list.

    public Row row(Icon icon, String title, String note) {
        Row r = new Row(this);
        if (icon != null) r.icon(icon);
        r.title(title).note(note);
        return r;
    }

    /** A cell of a grid, for {@link Lines}. */
    public Tile tile() {
        return new Tile(this);
    }

    /** A line that leads somewhere else. */
    public Row link(Icon icon, String title, String note, Runnable run) {
        return row(icon, title, note).endIcon(Icons.CHEVRON_RIGHT).run(run);
    }

    public Toggle toggle(String label, String note, boolean on, Consumer<Boolean> changed) {
        Toggle t = new Toggle(this, label, on, changed);
        t.set(on);
        t.note(note);
        return t;
    }

    public Choice choice(String label, String note, String[] values, int chosen, IntConsumer changed) {
        Choice c = new Choice(this, label, values, chosen, changed);
        c.note(note);
        return c;
    }

    /** A value on a line between two ends. The words say it, such as v -> v + " dp". */
    public Slide slide(String label, long least, long most, long step, long value, LongFunction<String> words, Slide.Listener moved) {
        return new Slide(this, label, least, most, step, value, words, moved);
    }

    /** A time of day, in minutes since midnight. */
    public Clock clock(String label, long minutes, LongConsumer changed) {
        return new Clock(this, label, minutes, changed);
    }

    /** Days of the week, of which several can be on. */
    public Chips days(Set<DayOfWeek> on, Consumer<Set<DayOfWeek>> changed) {
        Chips c = chips(true, ids -> {
            Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
            for (String id : ids) days.add(DayOfWeek.valueOf(id));
            changed.accept(days);
        });
        DayOfWeek first = WeekFields.of(Locale.getDefault()).getFirstDayOfWeek();
        for (int i = 0; i < 7; i++) {
            DayOfWeek d = first.plus(i);
            c.add(d.name(), d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), null, on.contains(d));
        }
        return c;
    }

    /** A size with its unit. -1 stands for none. */
    public Amount amount(String label, long bytes, LongConsumer changed) {
        return new Amount(this, label, bytes, changed);
    }

    public Field field(String label, String text) {
        return new Field(this, label, text);
    }

    public Password password(String label) {
        return new Password(this, label);
    }

    /** From 0 to 1, or less than 0 if nobody knows. */
    public Bar bar(double part) {
        return new Bar(this, part);
    }

    public Chips chips(boolean several, Consumer<Set<String>> changed) {
        return new Chips(this, several, changed);
    }

    // Putting views together.

    /** Views below each other. */
    public LinearLayout column(View... views) {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        for (View v : views) l.addView(v, sized(v, LayoutParams.MATCH_PARENT));
        return l;
    }

    /** Views beside each other, in the middle of the line's height. One that {@link #grow} was called for takes the rest. */
    public LinearLayout line(View... views) {
        LinearLayout l = new LinearLayout(context);
        l.setGravity(Gravity.CENTER_VERTICAL);
        for (View v : views) l.addView(v, sized(v, LayoutParams.WRAP_CONTENT));
        return l;
    }

    private static LayoutParams sized(View v, int width) {
        LayoutParams p = v.getLayoutParams();
        return p != null ? p : new LinearLayout.LayoutParams(width, LayoutParams.WRAP_CONTENT);
    }

    /** Gives a view in a {@link #line} all the room that the others leave. */
    public <V extends View> V grow(V v) {
        v.setLayoutParams(new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        return v;
    }

    /** The same for a view in a {@link #column}. */
    public <V extends View> V growDown(V v) {
        v.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        return v;
    }

    /** Views beside each other, and on further lines where there is no room. */
    public Flow flow(View... views) {
        Flow f = new Flow(context, dp(8), false);
        for (View v : views) f.addView(v);
        return f;
    }

    Flow flowAtEnd() {
        return new Flow(context, dp(8), true);
    }

    /** A surface with round corners around the views, which stand below each other. */
    public LinearLayout card(View... views) {
        LinearLayout l = column(views);
        l.setBackground(box(fill, 14));
        l.setPadding(dp(4), dp(6), dp(4), dp(6));
        return l;
    }

    /** A filled box with round corners, as a background. */
    public GradientDrawable box(int color, double radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    public ScrollView scroll(View content) {
        return scroll(new ScrollView(context), content);
    }

    private ScrollView scroll(ScrollView s, View content) {
        s.setFillViewport(true);
        s.setFocusable(false);
        s.setVerticalScrollBarEnabled(true);
        s.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        s.setDefaultFocusHighlightEnabled(false);
        s.setEdgeEffectColor(accent);
        s.addView(content, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return s;
    }

    /** A line that scrolls sideways where it has no room. The color is the one behind it. */
    public Belt belt(View line, int ground) {
        return new Belt(this, line, ground);
    }

    /** Empty room. In a line, {@link #grow} makes it push what comes after it to the end. */
    public View gap(double dp) {
        View v = new Gap(context, dp(dp));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(dp), dp(dp)));
        return v;
    }

    private static final class Gap extends View {
        private final int size;

        Gap(Context c, int size) {
            super(c);
            this.size = size;
        }

        /** Android's own empty view takes all the room that it can get. */
        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(resolveSize(size, w), resolveSize(size, h));
        }
    }

    /** A thin line between two groups. */
    public View rule() {
        View v = new View(context);
        v.setBackgroundColor(look.line);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        p.setMargins(0, dp(6), 0, dp(6));
        v.setLayoutParams(p);
        return v;
    }

    /** Room around a view. */
    public <V extends View> V pad(V v, double sides, double ends) {
        v.setPadding(dp(sides), dp(ends), dp(sides), dp(ends));
        return v;
    }

    /** A button that opens and closes the view below it, such as "More options". */
    public LinearLayout fold(String label, boolean open, View content) {
        Btn b = new Btn(this, Btn.Style.QUIET, open ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN, label);
        content.setVisibility(open ? View.VISIBLE : View.GONE);
        b.run(() -> {
            boolean show = content.getVisibility() != View.VISIBLE;
            content.setVisibility(show ? View.VISIBLE : View.GONE);
            b.icon(show ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN);
        });
        LinearLayout l = column();
        l.addView(b, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        l.addView(content, sized(content, LayoutParams.MATCH_PARENT));
        return l;
    }

    /** What a list shows when it has nothing: what is the case, and what to do next. The button can be null. */
    public View empty(Icon icon, String title, String text, Btn button) {
        LinearLayout l = column();
        l.setGravity(Gravity.CENTER);
        pad(l, 32, 12);
        Btn sign = new Btn(this, Btn.Style.QUIET, icon, title).iconOnly().ink(look.dim);
        sign.setClickable(false);
        l.addView(sign, new LinearLayout.LayoutParams(dp(56), dp(44)));
        TextView t = text(Type.TITLE, title);
        t.setGravity(Gravity.CENTER);
        l.addView(t, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        if (text != null) {
            TextView n = text(Type.BODY, text, look.dim);
            n.setGravity(Gravity.CENTER);
            n.setMaxWidth(dp(420));
            n.setPadding(0, dp(8), 0, 0);
            l.addView(n, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
        if (button != null) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            p.topMargin = dp(18);
            l.addView(button, p);
        }
        return scroll(new Empty(context, l, sign), l);
    }

    /** Takes all views out of a container and puts this one in, over its whole size. */
    public static void fill(ViewGroup container, View v) {
        container.removeAllViews();
        container.addView(v, new ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }
}
