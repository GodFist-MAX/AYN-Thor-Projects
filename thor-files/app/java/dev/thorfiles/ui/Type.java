package dev.thorfiles.ui;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.TypedValue;
import android.widget.TextView;

/** The text styles. Their sizes follow Android's text size and the app's own setting, and are never below 12. */
public enum Type {
    /** A number or a word that fills a screen. */
    HUGE(34, 700, false),
    /** The title of a screen or a question. */
    TITLE(20, 650, false),
    /** The heading of a group. */
    HEAD(13.5f, 700, false),
    /** Names and normal text. */
    BODY(15, 430, false),
    /** Buttons. */
    LABEL(14, 600, false),
    /** Second lines. */
    NOTE(12.8f, 430, false),
    /** Code, addresses, key fingerprints. */
    MONO(13.5f, 430, true),
    /** A code that is read across the room. */
    MONO_HUGE(42, 700, true);

    private static final float LEAST = 12;

    private final float size;
    private final int weight;
    private final boolean mono;

    Type(float size, int weight, boolean mono) {
        this.size = size;
        this.weight = weight;
        this.mono = mono;
    }

    /** The size in pixels. */
    public float size(Context c) {
        float sp = Math.max(LEAST, size * Theme.textScale());
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics());
    }

    public Typeface face() {
        return Typeface.create(mono || Look.now().mono ? Typeface.MONOSPACE : Typeface.SANS_SERIF, weight, false);
    }

    /** A paint for text that a view draws itself. */
    public TextPaint paint(Context c, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTextSize(size(c));
        p.setTypeface(face());
        p.setColor(color);
        return p;
    }

    public void on(TextView v) {
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size(v.getContext()));
        v.setTypeface(face());
        v.setIncludeFontPadding(false);
        v.setLineSpacing(0, this == BODY || this == NOTE || this == MONO ? 1.18f : 1.05f);
    }
}
