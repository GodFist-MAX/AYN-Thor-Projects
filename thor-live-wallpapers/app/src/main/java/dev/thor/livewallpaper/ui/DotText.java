package dev.thor.livewallpaper.ui;

import android.graphics.Canvas;
import android.graphics.Paint;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Capital letters drawn as round dots, five wide and seven high, like a car stereo's display.
 * One dot is one unit, so the same text draws at any size.
 */
public final class DotText {
    public static final int ROWS = 7;
    private static final int ADVANCE = 6;
    /** Sizes of a dot and of the light around it, in dots. */
    private static final float DOT = 0.96f;
    private static final float GLOW = 2.2f;
    private static final Map<Character, String> GLYPHS = new HashMap<>();

    static {
        glyph('A', "01110 10001 10001 11111 10001 10001 10001");
        glyph('B', "11110 10001 10001 11110 10001 10001 11110");
        glyph('C', "01110 10001 10000 10000 10000 10001 01110");
        glyph('D', "11110 10001 10001 10001 10001 10001 11110");
        glyph('E', "11111 10000 10000 11110 10000 10000 11111");
        glyph('F', "11111 10000 10000 11110 10000 10000 10000");
        glyph('G', "01110 10001 10000 10111 10001 10001 01111");
        glyph('H', "10001 10001 10001 11111 10001 10001 10001");
        glyph('I', "01110 00100 00100 00100 00100 00100 01110");
        glyph('J', "00111 00010 00010 00010 00010 10010 01100");
        glyph('K', "10001 10010 10100 11000 10100 10010 10001");
        glyph('L', "10000 10000 10000 10000 10000 10000 11111");
        glyph('M', "10001 11011 10101 10101 10001 10001 10001");
        glyph('N', "10001 11001 10101 10101 10011 10001 10001");
        glyph('O', "01110 10001 10001 10001 10001 10001 01110");
        glyph('P', "11110 10001 10001 11110 10000 10000 10000");
        glyph('Q', "01110 10001 10001 10001 10101 10010 01101");
        glyph('R', "11110 10001 10001 11110 10100 10010 10001");
        glyph('S', "01111 10000 10000 01110 00001 00001 11110");
        glyph('T', "11111 00100 00100 00100 00100 00100 00100");
        glyph('U', "10001 10001 10001 10001 10001 10001 01110");
        glyph('V', "10001 10001 10001 10001 10001 01010 00100");
        glyph('W', "10001 10001 10001 10101 10101 11011 10001");
        glyph('X', "10001 10001 01010 00100 01010 10001 10001");
        glyph('Y', "10001 10001 01010 00100 00100 00100 00100");
        glyph('Z', "11111 00001 00010 00100 01000 10000 11111");
        glyph('0', "01110 10001 10011 10101 11001 10001 01110");
        glyph('1', "00100 01100 00100 00100 00100 00100 01110");
        glyph('2', "01110 10001 00001 00110 01000 10000 11111");
        glyph('3', "11110 00001 00001 01110 00001 00001 11110");
        glyph('4', "00010 00110 01010 10010 11111 00010 00010");
        glyph('5', "11111 10000 11110 00001 00001 10001 01110");
        glyph('6', "01110 10000 10000 11110 10001 10001 01110");
        glyph('7', "11111 00001 00010 00100 01000 01000 01000");
        glyph('8', "01110 10001 10001 01110 10001 10001 01110");
        glyph('9', "01110 10001 10001 01111 00001 00001 01110");
        glyph(' ', "00000 00000 00000 00000 00000 00000 00000");
        glyph('-', "00000 00000 00000 11111 00000 00000 00000");
        glyph('+', "00000 00100 00100 11111 00100 00100 00000");
        glyph('_', "00000 00000 00000 00000 00000 00000 11111");
        glyph('.', "00000 00000 00000 00000 00000 01100 01100");
        glyph(',', "00000 00000 00000 00000 01100 00100 01000");
        glyph(':', "00000 01100 01100 00000 01100 01100 00000");
        glyph('!', "00100 00100 00100 00100 00100 00000 00100");
        glyph('?', "01110 10001 00001 00110 00100 00000 00100");
        glyph('/', "00001 00001 00010 00100 01000 10000 10000");
        glyph('\'', "00100 00100 01000 00000 00000 00000 00000");
        glyph('&', "01100 10010 10100 01000 10101 10010 01101");
        glyph('#', "01010 01010 11111 01010 11111 01010 01010");
        glyph('%', "11001 11001 00010 00100 01000 10011 10011");
        glyph('(', "00010 00100 01000 01000 01000 00100 00010");
        glyph(')', "01000 00100 00010 00010 00010 00100 01000");
        glyph('\u00B7', "00000 00000 00000 01100 01100 00000 00000");
        glyph('\u00D7', "00000 10001 01010 00100 01010 10001 00000");
    }

    /** Width in dots. */
    public final int columns;
    private final float[] lit;

    private DotText(String text) {
        columns = Math.max(0, text.length() * ADVANCE - 1);
        float[] points = new float[text.length() * ROWS * 5 * 2];
        int n = 0;
        for (int i = 0; i < text.length(); i++) {
            String rows = GLYPHS.get(text.charAt(i));
            if (rows == null) continue;
            for (int bit = 0; bit < rows.length(); bit++) {
                if (rows.charAt(bit) != '1') continue;
                points[n++] = i * ADVANCE + bit % 5 + 0.5f;
                points[n++] = bit / 5 + 0.5f;
            }
        }
        lit = new float[n];
        System.arraycopy(points, 0, lit, 0, n);
    }

    public static DotText of(String text) {
        return new DotText(upper(text));
    }

    /** False for a script the dots do not have, such as Japanese. Draw that with a normal font. */
    public static boolean covers(String text) {
        String upper = upper(text);
        for (int i = 0; i < upper.length(); i++) {
            if (!GLYPHS.containsKey(upper.charAt(i))) return false;
        }
        return true;
    }

    public float width(float pitch) {
        return columns * pitch;
    }

    public static float height(float pitch) {
        return ROWS * pitch;
    }

    /** Draws with the top-left dot at x, y. The paint's stroke is changed, its color is not. */
    public void draw(Canvas canvas, float x, float y, float pitch, Paint paint) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(pitch, pitch);
        paint.setStrokeWidth(DOT);
        canvas.drawPoints(lit, paint);
        canvas.restore();
    }

    /** The soft light around the dots. Draw it before {@link #draw}. */
    public void drawGlow(Canvas canvas, float x, float y, float pitch, Paint paint) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(pitch, pitch);
        paint.setStrokeWidth(GLOW);
        canvas.drawPoints(lit, paint);
        canvas.restore();
    }

    private static String upper(String text) {
        return text == null ? "" : text.toUpperCase(Locale.ROOT);
    }

    private static void glyph(char c, String rows) {
        GLYPHS.put(c, rows.replace(" ", ""));
    }
}
