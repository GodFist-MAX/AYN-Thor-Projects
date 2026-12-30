package dev.crossbeat.music;

import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One level of a tab: its title with a few buttons, and a list or text under it. */
class Level extends LinearLayout {
    static final int BAR = 76;

    final App app = App.get;
    final Tab tab;
    private final TextView title, sub;
    private final LinearLayout buttons;
    private final Btn close;
    private Grid grid;
    private View content;
    /** What had the highlight before it opened. */
    Nav.Item back;

    Level(Tab tab, String title, String sub) {
        super(tab.getContext());
        this.tab = tab;
        setOrientation(VERTICAL);
        LinearLayout bar = Ui.row(getContext());
        close = Btn.icon(getContext(), Btn.CARD, R.drawable.ic_back, "Back", 38, tab::back);
        bar.addView(close, Ui.line(BAR, BAR, 0, 0, 22, 0));
        LinearLayout names = Ui.column(getContext());
        this.title = Ui.text(getContext(), title, Type.BOLD, 38, Tone.TEXT);
        this.title.setSingleLine(true);
        this.title.setEllipsize(TextUtils.TruncateAt.END);
        this.sub = Ui.text(getContext(), "", Type.REGULAR, 27, Tone.SOFT);
        this.sub.setSingleLine(true);
        this.sub.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(this.title);
        names.addView(this.sub, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 4, 0, 0));
        bar.addView(names, Ui.stretch(LayoutParams.WRAP_CONTENT));
        buttons = Ui.row(getContext());
        bar.addView(buttons, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 16, 0, 0, 0));
        addView(bar, Ui.line(LayoutParams.MATCH_PARENT, 92, 0, 0, 0, 12));
        sub(sub);
    }

    final void title(String s) {
        title.setText(s);
    }

    final void sub(String s) {
        sub.setText(s);
        Ui.show(sub, s != null && !s.isEmpty());
    }

    final Btn button(int style, int icon, String label, Runnable click) {
        Btn b = new Btn(getContext(), style, icon, label, click).text(29);
        buttons.addView(b, Ui.line(LayoutParams.WRAP_CONTENT, BAR, buttons.getChildCount() == 0 ? 0 : 12, 0, 0, 0));
        return b;
    }

    final Btn icon(int style, int icon, String name, Runnable click) {
        Btn b = Btn.icon(getContext(), style, icon, name, 40, click);
        buttons.addView(b, Ui.line(BAR, BAR, buttons.getChildCount() == 0 ? 0 : 12, 0, 0, 0));
        return b;
    }

    /** Takes the buttons away while there is nothing they could do. */
    final void buttons(boolean on) {
        Ui.show(buttons, on);
    }

    /** What stands under the title, in place of what stood there. */
    final void content(View v) {
        if (content == v) return;
        if (content != null) removeView(content);
        content = v;
        grid = v instanceof Grid ? (Grid) v : null;
        addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    final View content() {
        return content;
    }

    /** Shows its data again: it changed, or what was on top of the level closed. */
    void refresh() {
        if (grid != null) grid.refresh();
    }

    void playback() {
        if (grid != null) grid.rebind();
    }

    void closed() {}

    /** What gets the highlight when it opens. */
    Nav.Item first() {
        if (grid != null && grid.isEnabled()) return grid;
        return buttons.getChildCount() > 0 && buttons.getVisibility() == VISIBLE ? (Btn) buttons.getChildAt(0) : close;
    }
}
