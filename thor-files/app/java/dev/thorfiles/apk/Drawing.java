package dev.thorfiles.apk;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.DisplayMetrics;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws an app's icon from the files in its package, without having Android load the package. Pictures, colors, drawings made
 * of lines and icons of two layers all end up as one bitmap.
 */
final class Drawing {
    private static final int LARGEST = 16 << 20, LONGEST = 1 << 20, DEEPEST = 12, WIDEST = 1024, MOST_PIXELS = 1 << 26, MOST_LAYERS = 50, MOST_CLIPS = 20;
    /** What each file, each piece and each letter of a line costs, see {@link #spend}. */
    private static final int FILE = 1 << 16, PIECE = 1 << 12, LETTER = 1 << 4;
    private static final int COLOR = 0x010101a5, DRAWABLE = 0x01010199, SRC = 0x01010119, GRAVITY = 0x010100af, TINT = 0x01010121, LEFT = 0x010101ad, TOP = 0x010101ae,
            RIGHT = 0x010101af, BOTTOM = 0x010101b0, INSET = 0x010104b5, INSET_LEFT = 0x010101b7, INSET_RIGHT = 0x010101b8, INSET_TOP = 0x010101b9, INSET_BOTTOM = 0x010101ba,
            WIDTH = 0x01010159, HEIGHT = 0x01010155;
    private static final int VIEW_WIDTH = 0x01010402, VIEW_HEIGHT = 0x01010403, FILL = 0x01010404, DATA = 0x01010405, STROKE = 0x01010406, STROKE_WIDTH = 0x01010407,
            STROKE_ALPHA = 0x010104cb, FILL_ALPHA = 0x010104cc, CAP = 0x0101040b, JOIN = 0x0101040c, MITER = 0x0101040d, FILL_KIND = 0x0101051e, ALPHA = 0x0101031f,
            TURN = 0x01010326, PIVOT_X = 0x010101b5, PIVOT_Y = 0x010101b6, SCALE_X = 0x01010324, SCALE_Y = 0x01010325, MOVE_X = 0x0101045a, MOVE_Y = 0x0101045b;
    private static final int START = 0x0101019d, CENTER = 0x0101020b, END = 0x0101019e, ANGLE = 0x010101a0, KIND = 0x010101a1, RADIUS = 0x010101a4, CENTER_X = 0x010101a2,
            CENTER_Y = 0x010101a3, START_X = 0x01010510, START_Y = 0x01010511, END_X = 0x01010512, END_Y = 0x01010513, OFFSET = 0x01010514, SHAPE = 0x0101019a, CORNERS = 0x010101a8;

    private final Looks looks;
    private final DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
    private long left = 64 << 20;

    private Drawing(Looks looks) {
        this.looks = looks;
    }

    /** An icon gets so much work and no more. Its files can lead to each other in circles, and a few of them are enough for hours. */
    private void spend(long n) throws SourceException {
        left -= n;
        if (left < 0) throw Raw.trap();
    }

    private byte[] read(String path) throws IOException {
        byte[] b = looks.file(path, LARGEST);
        spend(FILE + (b == null ? 0 : b.length));
        if (b != null && b.length > LONGEST && Xml.fits(b)) throw Raw.trap();
        return b;
    }

    /** Null if the app has no icon, or none that can be drawn. */
    static Bitmap icon(Looks looks, Value icon, int size) throws IOException {
        if (icon == null) return null;
        Drawing d = new Drawing(looks);
        try {
            Drawable what = d.picture(icon, 0);
            return what == null ? null : draw(what, size);
        } catch (StoppedException e) {
            throw e;
        } catch (SourceException e) {
            if (e.kind == SourceException.Kind.DAMAGED || e.kind == SourceException.Kind.UNSUPPORTED) return null;
            throw e;
        } catch (RuntimeException | OutOfMemoryError e) {
            // Something that Android's own drawing didn't like.
            return null;
        }
    }

    static Bitmap draw(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight(), x = 0, y = 0;
        // A picture that isn't square stays in its form.
        if (w > 0 && h > 0 && w != h) {
            if (w > h) y = (size - size * h / w) / 2;
            else x = (size - size * w / h) / 2;
        }
        d.setBounds(x, y, size - x, size - y);
        d.draw(new Canvas(b));
        return b;
    }

    // Values.

    private static float number(Value v, float otherwise) {
        return v == null || v.type == Value.TEXT || v.type == Value.NOTHING || v.isReference() ? otherwise : v.number();
    }

    private float number(Xml x, int id, float otherwise) throws IOException {
        return number(looks.solve(x.android(id)), otherwise);
    }

    /** In pixels of this device. */
    private float pixels(Xml x, int id) throws IOException {
        Value v = looks.solve(x.android(id));
        if (v == null || v.type != Value.DIMENSION) return 0;
        return v.number() * (v.unit() == 0 ? 1 : screen.density);
    }

    private static String file(Value v) {
        return v != null && v.type == Value.TEXT && v.text != null && v.text.indexOf('/') > 0 ? v.text : null;
    }

    private Xml xml(String path) throws IOException {
        byte[] b = read(path);
        return b != null && Xml.fits(b) ? Xml.read(b) : null;
    }

    /** What belongs to Android itself, such as its white. */
    private static Integer system(int id) {
        try {
            return Resources.getSystem().getColor(id, null);
        } catch (Resources.NotFoundException e) {
            return null;
        }
    }

    /** Null if it isn't a plain color. What only a theme knows is taken for black. */
    private Integer color(Value v, int depth) throws IOException {
        Value s = looks.solve(v);
        if (s == null || s.type == Value.NOTHING || depth > DEEPEST) return null;
        if (s.isReference()) return s.data == 0 ? null : system(s.data);
        if (s.isColor()) return s.data;
        if (s.type == Value.ATTRIBUTE || s.type == Value.LATE_ATTRIBUTE) return Color.BLACK;
        String path = file(s);
        Xml x = path == null || !path.endsWith(".xml") ? null : xml(path);
        if (x == null || !x.name.equals("selector")) return null;
        Integer last = null;
        for (Xml i : x.all("item")) {
            Integer c = color(i.android(COLOR), depth + 1);
            if (c != null) last = (c & 0xFFFFFF) | Math.round(Color.alpha(c) * Math.max(0, Math.min(1, number(i, ALPHA, 1)))) << 24;
        }
        return last;
    }

    // Pictures.

    private Drawable picture(Value v, int depth) throws IOException {
        if (depth > DEEPEST) return null;
        Value s = looks.solve(v);
        if (s == null || s.type == Value.NOTHING) return null;
        String path = file(s);
        if (path == null) {
            if (s.isReference() && s.data != 0) {
                try {
                    return Resources.getSystem().getDrawableForDensity(s.data, looks.want.density, null);
                } catch (Resources.NotFoundException e) {
                    return null;
                }
            }
            Integer c = color(s, depth);
            return c == null ? null : new ColorDrawable(c);
        }
        byte[] b = read(path);
        if (b == null) return null;
        return Xml.fits(b) ? picture(Xml.read(b), depth + 1) : bitmap(b);
    }

    private Drawable bitmap(byte[] b) throws SourceException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0 || (long) o.outWidth * o.outHeight > MOST_PIXELS) return null;
        o.inJustDecodeBounds = false;
        o.inScaled = false;
        for (o.inSampleSize = 1; Math.max(o.outWidth, o.outHeight) / o.inSampleSize > WIDEST; ) o.inSampleSize *= 2;
        spend(4L * (o.outWidth / o.inSampleSize) * (o.outHeight / o.inSampleSize));
        Bitmap p = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (p == null) return null;
        BitmapDrawable d = new BitmapDrawable(Resources.getSystem(), p);
        d.setFilterBitmap(true);
        return d;
    }

    /** The picture that a tag names, or that stands in it. */
    private Drawable inside(Xml x, int id, int depth) throws IOException {
        Value v = x.android(id);
        if (v != null) return picture(v, depth + 1);
        for (Xml c : x.children) {
            Drawable d = picture(c, depth + 1);
            if (d != null) return d;
        }
        return null;
    }

    private Drawable picture(Xml x, int depth) throws IOException {
        if (depth > DEEPEST) return null;
        spend(PIECE);
        switch (x.name) {
            case "adaptive-icon":
            case "maskable-icon": {
                Xml back = x.one("background"), front = x.one("foreground");
                Drawable b = back == null ? null : inside(back, DRAWABLE, depth), f = front == null ? null : inside(front, DRAWABLE, depth);
                return b == null && f == null ? null : new AdaptiveIconDrawable(b, f);
            }
            case "vector":
                return new Art(x);
            case "bitmap": {
                Drawable d = inside(x, SRC, depth);
                Integer tint = color(x.android(TINT), depth);
                if (d != null && tint != null) d.setTint(tint);
                return d;
            }
            case "color": {
                Integer c = color(x.android(COLOR), depth);
                return c == null ? null : new ColorDrawable(c);
            }
            case "shape":
                return new Form(x);
            case "inset": {
                Drawable d = inside(x, DRAWABLE, depth);
                return d == null ? null : inset(d, x);
            }
            case "layer-list":
            case "ripple":
                return layers(x, depth);
            case "selector":
            case "level-list":
            case "transition":
            case "animation-list": {
                Drawable last = null;
                for (Xml i : x.all("item")) {
                    Drawable d = inside(i, DRAWABLE, depth);
                    if (d != null) last = d;
                }
                return last;
            }
            case "animated-vector":
            case "scale":
            case "clip":
            case "rotate":
                return inside(x, DRAWABLE, depth);
            default:
                return null;
        }
    }

    private Drawable inset(Drawable d, Xml x) throws IOException {
        int[] sides = {INSET_LEFT, INSET_TOP, INSET_RIGHT, INSET_BOTTOM};
        float[] parts = new float[4];
        int[] px = new int[4];
        boolean share = false;
        for (int i = 0; i < 4; i++) {
            Value v = looks.solve(x.android(sides[i]) != null ? x.android(sides[i]) : x.android(INSET));
            if (v == null) continue;
            if (v.type == Value.FRACTION) {
                parts[i] = Math.max(0, Math.min(0.49f, v.number()));
                share = true;
            } else if (v.type == Value.DIMENSION) {
                px[i] = Math.round(v.number() * (v.unit() == 0 ? 1 : screen.density));
            }
        }
        return share ? new InsetDrawable(d, parts[0], parts[1], parts[2], parts[3]) : new InsetDrawable(d, px[0], px[1], px[2], px[3]);
    }

    private Drawable layers(Xml x, int depth) throws IOException {
        List<Drawable> all = new ArrayList<>();
        List<Xml> from = new ArrayList<>();
        for (Xml i : x.all("item")) {
            Drawable d = inside(i, DRAWABLE, depth);
            if (d == null || all.size() == MOST_LAYERS) continue;
            all.add(d);
            from.add(i);
        }
        if (all.isEmpty()) return null;
        LayerDrawable l = new LayerDrawable(all.toArray(new Drawable[0]));
        for (int i = 0; i < all.size(); i++) {
            Xml t = from.get(i);
            l.setLayerInset(i, Math.round(pixels(t, LEFT)), Math.round(pixels(t, TOP)), Math.round(pixels(t, RIGHT)), Math.round(pixels(t, BOTTOM)));
            int w = Math.round(pixels(t, WIDTH)), h = Math.round(pixels(t, HEIGHT));
            if (w > 0 || h > 0) l.setLayerSize(i, w > 0 ? w : -1, h > 0 ? h : -1);
            Value g = t.android(GRAVITY);
            if (g != null && g.isNumber()) l.setLayerGravity(i, g.data);
        }
        return l;
    }

    // Colors that run into each other.

    private static int fade(int color, float alpha) {
        return color & 0xFFFFFF | Math.round(Color.alpha(color) * Math.max(0, Math.min(1, alpha))) << 24;
    }

    /** A plain color or a run of colors. Null if nothing is to be drawn. */
    private Paint paint(Value v, float alpha) throws IOException {
        if (v == null) return null;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        String path = file(looks.solve(v));
        Xml x = path == null || !path.endsWith(".xml") ? null : xml(path);
        if (x != null && x.name.equals("gradient")) {
            Shader s = shader(x);
            if (s == null) return null;
            p.setShader(s);
            p.setAlpha(Math.round(255 * Math.max(0, Math.min(1, alpha))));
            return p;
        }
        Integer c = color(v, 0);
        if (c == null || Color.alpha(c) == 0) return null;
        p.setColor(fade(c, alpha));
        return p;
    }

    private Shader shader(Xml x) throws IOException {
        List<Integer> colors = new ArrayList<>();
        List<Float> at = new ArrayList<>();
        for (Xml i : x.all("item")) {
            Integer c = color(i.android(COLOR), 0);
            if (c == null || colors.size() == 100) continue;
            colors.add(c);
            at.add(number(i, OFFSET, 0));
        }
        if (colors.size() < 2) {
            colors.clear();
            at.clear();
            Integer a = color(x.android(START), 0), b = color(x.android(CENTER), 0), c = color(x.android(END), 0);
            for (Integer i : b == null ? new Integer[] {a, c} : new Integer[] {a, b, c}) {
                at.add(b == null ? colors.size() : colors.size() / 2f);
                colors.add(i == null ? 0 : i);
            }
        }
        int[] c = new int[colors.size()];
        float[] o = new float[c.length];
        for (int i = 0; i < c.length; i++) {
            c[i] = colors.get(i);
            o[i] = at.get(i);
        }
        int kind = (int) number(x, KIND, 0);
        float cx = number(x, CENTER_X, 0), cy = number(x, CENTER_Y, 0);
        if (kind == 1) return new RadialGradient(cx, cy, Math.max(0.001f, number(x, RADIUS, 1)), c, o, Shader.TileMode.CLAMP);
        if (kind == 2) return new SweepGradient(cx, cy, c, o);
        return new LinearGradient(number(x, START_X, 0), number(x, START_Y, 0), number(x, END_X, 0), number(x, END_Y, 0), c, o, Shader.TileMode.CLAMP);
    }

    /** What draws itself over the whole of its room. */
    private abstract static class Drawn extends Drawable {
        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** A rectangle or a circle with one color or several. */
    private final class Form extends Drawn {
        private final boolean round;
        private final float corner;
        private final Integer solid;
        private final int[] run;
        private final int angle, kind;
        private final float radius, cx, cy;
        private final Integer edge;
        private final float edgeWidth;

        Form(Xml x) throws IOException {
            round = number(x, SHAPE, 0) == 1;
            Xml s = x.one("solid"), g = x.one("gradient"), c = x.one("corners"), e = x.one("stroke");
            solid = s == null ? null : color(s.android(COLOR), 0);
            corner = c == null ? 0 : pixels(c, CORNERS);
            edge = e == null ? null : color(e.android(COLOR), 0);
            edgeWidth = e == null ? 0 : pixels(e, WIDTH);
            int[] colors = null;
            if (g != null) {
                Integer a = color(g.android(START), 0), b = color(g.android(CENTER), 0), d = color(g.android(END), 0);
                int from = a == null ? 0 : a, to = d == null ? 0 : d;
                colors = b == null ? new int[] {from, to} : new int[] {from, b, to};
            }
            run = colors;
            angle = g == null ? 0 : (int) number(g, ANGLE, 0);
            kind = g == null ? 0 : (int) number(g, KIND, 0);
            radius = g == null ? 0 : pixels(g, RADIUS);
            cx = g == null ? 0 : number(g, CENTER_X, 0.5f);
            cy = g == null ? 0 : number(g, CENTER_Y, 0.5f);
        }

        @Override
        public void draw(Canvas c) {
            RectF r = new RectF(getBounds());
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            if (run != null) {
                float x = r.left + r.width() * cx, y = r.top + r.height() * cy;
                if (kind == 1) {
                    p.setShader(new RadialGradient(x, y, radius > 0 ? radius : Math.max(1, r.width() / 2), run, null, Shader.TileMode.CLAMP));
                } else if (kind == 2) {
                    p.setShader(new SweepGradient(x, y, run, null));
                } else {
                    double t = Math.toRadians(angle);
                    float dx = (float) Math.cos(t) * r.width() / 2, dy = (float) -Math.sin(t) * r.height() / 2;
                    p.setShader(new LinearGradient(r.centerX() - dx, r.centerY() - dy, r.centerX() + dx, r.centerY() + dy, run, null, Shader.TileMode.CLAMP));
                }
            } else {
                p.setColor(solid == null ? 0 : solid);
            }
            shape(c, r, p);
            if (edge == null || edgeWidth <= 0) return;
            r.inset(edgeWidth / 2, edgeWidth / 2);
            p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(edgeWidth);
            p.setColor(edge);
            shape(c, r, p);
        }

        private void shape(Canvas c, RectF r, Paint p) {
            if (round) c.drawOval(r, p);
            else c.drawRoundRect(r, corner, corner, p);
        }
    }

    private static final class Line implements Curves.Pen {
        final Path path = new Path();

        @Override
        public void move(float x, float y) {
            path.moveTo(x, y);
        }

        @Override
        public void line(float x, float y) {
            path.lineTo(x, y);
        }

        @Override
        public void quad(float ax, float ay, float x, float y) {
            path.quadTo(ax, ay, x, y);
        }

        @Override
        public void cubic(float ax, float ay, float bx, float by, float x, float y) {
            path.cubicTo(ax, ay, bx, by, x, y);
        }

        @Override
        public void close() {
            path.close();
        }
    }

    private static final class Step {
        final Matrix matrix;
        final List<Path> clips;
        final Path path;
        final Paint paint;

        Step(Matrix matrix, List<Path> clips, Path path, Paint paint) {
            this.matrix = matrix;
            this.clips = clips;
            this.path = path;
            this.paint = paint;
        }
    }

    /** A drawing made of lines. */
    private final class Art extends Drawn {
        private final float width, height, alpha;
        private final int w, h;
        private final List<Step> steps = new ArrayList<>();

        Art(Xml x) throws IOException {
            width = number(x, VIEW_WIDTH, 0);
            height = number(x, VIEW_HEIGHT, 0);
            if (!(width > 0 && height > 0)) throw Raw.damaged();
            alpha = number(x, ALPHA, 1);
            w = Math.round(pixels(x, WIDTH));
            h = Math.round(pixels(x, HEIGHT));
            Integer tint = color(x.android(TINT), 0);
            read(x, new Matrix(), new ArrayList<>(), tint, 0);
        }

        private void read(Xml in, Matrix m, List<Path> clips, Integer tint, int depth) throws IOException {
            if (depth > DEEPEST) return;
            for (Xml x : in.children) {
                spend(PIECE);
                if (x.name.equals("group")) {
                    Matrix inner = new Matrix();
                    float px = number(x, PIVOT_X, 0), py = number(x, PIVOT_Y, 0);
                    inner.postTranslate(-px, -py);
                    inner.postScale(number(x, SCALE_X, 1), number(x, SCALE_Y, 1));
                    inner.postRotate(number(x, TURN, 0));
                    inner.postTranslate(px + number(x, MOVE_X, 0), py + number(x, MOVE_Y, 0));
                    inner.postConcat(m);
                    read(x, inner, clips, tint, depth + 1);
                } else if (x.name.equals("clip-path")) {
                    Path p = path(x);
                    if (p == null) continue;
                    p.transform(m);
                    clips = new ArrayList<>(clips);
                    clips.add(p);
                    if (clips.size() > MOST_CLIPS) throw Raw.trap();
                } else if (x.name.equals("path")) {
                    shape(x, m, clips, tint);
                }
            }
        }

        private Path path(Xml x) throws IOException {
            Value v = looks.solve(x.android(DATA));
            if (v == null || v.type != Value.TEXT || v.text == null) return null;
            spend((long) LETTER * v.text.length());
            Line l = new Line();
            Curves.read(v.text, l);
            return l.path;
        }

        private void shape(Xml x, Matrix m, List<Path> clips, Integer tint) throws IOException {
            Path p = path(x);
            if (p == null) return;
            if (number(x, FILL_KIND, 0) == 1) p.setFillType(Path.FillType.EVEN_ODD);
            Paint fill = paint(x.android(FILL), alpha * number(x, FILL_ALPHA, 1)), line = paint(x.android(STROKE), alpha * number(x, STROKE_ALPHA, 1));
            float wide = number(x, STROKE_WIDTH, 0);
            if (fill != null) add(m, clips, p, fill, tint);
            if (line == null || wide <= 0) return;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(wide);
            line.setStrokeCap(Paint.Cap.values()[Math.max(0, Math.min(2, (int) number(x, CAP, 0)))]);
            line.setStrokeJoin(Paint.Join.values()[Math.max(0, Math.min(2, (int) number(x, JOIN, 0)))]);
            line.setStrokeMiter(number(x, MITER, 4));
            add(m, clips, p, line, tint);
        }

        private void add(Matrix m, List<Path> clips, Path p, Paint paint, Integer tint) {
            if (tint != null) {
                int a = paint.getAlpha();
                paint.setShader(null);
                paint.setColor(tint);
                paint.setAlpha(a * Color.alpha(tint) / 255);
            }
            steps.add(new Step(m, clips, p, paint));
        }

        @Override
        public int getIntrinsicWidth() {
            return w > 0 ? w : -1;
        }

        @Override
        public int getIntrinsicHeight() {
            return h > 0 ? h : -1;
        }

        @Override
        public void draw(Canvas c) {
            Rect r = getBounds();
            int all = c.save();
            c.clipRect(r);
            c.translate(r.left, r.top);
            c.scale(r.width() / width, r.height() / height);
            for (Step s : steps) {
                int one = c.save();
                for (Path p : s.clips) c.clipPath(p);
                c.concat(s.matrix);
                c.drawPath(s.path, s.paint);
                c.restoreToCount(one);
            }
            c.restoreToCount(all);
        }
    }
}
