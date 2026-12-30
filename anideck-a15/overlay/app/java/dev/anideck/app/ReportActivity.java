package dev.anideck.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The test report on screen, from Settings or a long press on AniDeck's icon. Share hands it to Android's share sheet
 * as text; until then it stays on the phone.
 */
public final class ReportActivity extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int ACCENT = 0xFF7AA7FF, DARK = 0xFF0B0B12, SOFT = 0xB3FFFFFF;

    private LinearLayout list;
    private TextView share, clear;
    private Report report;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DARK);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(6), dp(12), dp(6));
        TextView back = text("‹", 30, 0xFFFFFFFF);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = text("Test report", 18, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
        clear = button("Clear", 0x1FFFFFFF, 0xFFFFFFFF, v -> askToClear());
        bar.addView(clear, new LinearLayout.LayoutParams(WRAP, dp(44)));
        share = button("Share", ACCENT, DARK, v -> share());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(WRAP, dp(44));
        sl.leftMargin = dp(8);
        bar.addView(share, sl);
        root.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(2), dp(14), dp(24));
        scroll.addView(list, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        setContentView(root);
        ready(false);
        list.addView(text("Putting the report together…", 14, SOFT));
    }

    @Override protected void onStart() {
        super.onStart();
        refresh();
    }

    private void refresh() {
        Perf.get().report(r -> {
            if (isDestroyed()) return;
            report = r;
            show();
            ready(true);
        });
    }

    private void ready(boolean on) {
        for (View b : new View[] {share, clear}) {
            b.setEnabled(on);
            b.setAlpha(on ? 1 : .4f);
        }
    }

    private void show() {
        list.removeAllViews();
        list.addView(text("How AniDeck runs on this phone. It doesn't say who you are or what you watched, and it stays here until you share it.", 13, SOFT));
        for (Report.Part p : report.parts) {
            TextView t = text(p.title, 14, 0xFFFFFFFF);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(dp(2), dp(18), 0, dp(6));
            list.addView(t);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(0xFF191922, dp(12)));
            card.setPadding(dp(12), dp(4), dp(12), dp(8));
            for (String[] l : p.lines) {
                TextView label = text(l[0], 12, SOFT);
                label.setPadding(0, dp(8), 0, dp(1));
                card.addView(label);
                card.addView(text(l[1], 14, 0xFFFFFFFF));
            }
            list.addView(card, new LinearLayout.LayoutParams(MATCH, WRAP));
            if (p.note != null) {
                TextView n = text(p.note, 12, SOFT);
                n.setPadding(dp(2), dp(6), dp(2), 0);
                list.addView(n);
            }
        }
    }

    private void share() {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "AniDeck A15 test report").putExtra(Intent.EXTRA_TEXT, report.text()), null));
    }

    private void askToClear() {
        new AlertDialog.Builder(this).setTitle("Clear the test report?")
                .setMessage("Episodes, crashes and earlier runs leave the report. This run stays in it.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (d, w) -> Perf.get().clear(this::refresh)).show();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setLineSpacing(0, 1.1f);
        return t;
    }

    private TextView button(String s, int fill, int color, View.OnClickListener l) {
        TextView b = text(s, 14, color);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setBackground(round(fill, dp(22)));
        b.setOnClickListener(l);
        return b;
    }

    private static GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
