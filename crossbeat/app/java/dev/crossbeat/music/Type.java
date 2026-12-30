package dev.crossbeat.music;

import android.content.res.AssetManager;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.SparseArray;
import android.util.TypedValue;
import android.widget.TextView;

/** Inter in the weights the app uses. Characters it lacks fall back to the system fonts. */
final class Type {
    static final int REGULAR = 420, MEDIUM = 540, BOLD = 660, HEAVY = 760;

    private static AssetManager assets;
    private static final SparseArray<Typeface> FACES = new SparseArray<>();
    private static final SparseArray<TextPaint> PAINTS = new SparseArray<>();

    private Type() {}

    static void init(AssetManager a) {
        assets = a;
    }

    /** Large sizes get the tighter display cut. */
    static Typeface face(int weight, float size) {
        int optical = size >= 44 ? 32 : size >= 34 ? 24 : 18, key = weight * 100 + optical;
        Typeface f = FACES.get(key);
        if (f == null) {
            f = new Typeface.Builder(assets, "fonts/Inter.ttf").setWeight(weight).setItalic(false)
                    .setFontVariationSettings("'wght' " + weight + ", 'opsz' " + optical).build();
            if (f == null) f = Typeface.create(Typeface.SANS_SERIF, weight, false);
            FACES.put(key, f);
        }
        return f;
    }

    /**
     * A paint to draw with right away. The same one comes back for the same weight and size, so nothing is
     * allocated while drawing; copy it to keep it.
     */
    static TextPaint paint(int weight, float size, int color) {
        return cached(weight, size, color, false);
    }

    /** Digits that keep their width, for times that count. */
    static TextPaint digits(int weight, float size, int color) {
        return cached(weight, size, color, true);
    }

    private static TextPaint cached(int weight, float size, int color, boolean digits) {
        int key = (weight * 1000 + Math.round(size * 2)) * 2 + (digits ? 1 : 0);
        TextPaint p = PAINTS.get(key);
        if (p == null) {
            p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            p.setTypeface(face(weight, size));
            p.setTextSize(size);
            p.setLetterSpacing(spacing(size));
            if (digits) p.setFontFeatureSettings("'tnum'");
            PAINTS.put(key, p);
        }
        p.setColor(color);
        return p;
    }

    static void set(TextView v, int weight, float size, int color) {
        v.setTypeface(face(weight, size));
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        v.setTextColor(color);
        v.setLetterSpacing(spacing(size));
        v.setIncludeFontPadding(false);
    }

    private static float spacing(float size) {
        return size >= 60 ? -0.022f : size >= 40 ? -0.015f : -0.005f;
    }
}
