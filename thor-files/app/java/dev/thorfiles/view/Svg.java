package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;

import com.caverock.androidsvg.SVG;
import com.caverock.androidsvg.SVGParseException;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/**
 * A drawing in the format SVG. It never loads anything from outside and runs no scripts. One that takes forever to draw
 * is given up.
 */
final class Svg {
    private static final int MOST_BYTES = 16 << 20, SMALL = 256, LARGE = 4096;
    private static final long MOST_PIXELS = 24_000_000, TIME = 8000;

    private final SVG svg;
    /** Made larger or smaller so that whole numbers are good enough. */
    final int width, height;

    private Svg(SVG svg, int width, int height) {
        this.svg = svg;
        this.width = width;
        this.height = height;
    }

    /** Whether the first bytes of a file are those of a drawing and not of a picture. */
    static boolean is(InputStream in) throws IOException {
        byte[] b = in.readNBytes(64);
        if (b.length > 2 && (b[0] & 0xFF) == 0x1F && (b[1] & 0xFF) == 0x8B) return true;
        int i = b.length > 3 && (b[0] & 0xFF) == 0xEF ? 3 : 0;
        while (i < b.length && b[i] <= ' ' && b[i] >= 0) i++;
        return i < b.length && b[i] == '<';
    }

    static Svg read(InputStream in, Stop stop) throws IOException {
        in.mark(4);
        boolean packed = in.read() == 0x1F && in.read() == 0x8B;
        in.reset();
        byte[] text = bytes(packed ? new GZIPInputStream(in) : in, stop);
        try {
            SVG.setInternalEntitiesEnabled(false);
            SVG s = SVG.getFromInputStream(new ByteArrayInputStream(text));
            float w = s.getDocumentWidth(), h = s.getDocumentHeight();
            RectF box = s.getDocumentViewBox();
            if (!fine(w) || !fine(h)) {
                boolean has = box != null && fine(box.width()) && fine(box.height());
                w = has ? box.width() : 512;
                h = has ? box.height() : 512;
            }
            if (box == null) s.setDocumentViewBox(0, 0, w, h);
            float most = Math.max(w, h), by = most < SMALL ? SMALL / most : most > LARGE ? LARGE / most : 1;
            int width = Math.max(1, Math.round(w * by)), height = Math.max(1, Math.round(h * by));
            s.setDocumentWidth(width);
            s.setDocumentHeight(height);
            return new Svg(s, width, height);
        } catch (SVGParseException | RuntimeException | StackOverflowError e) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This drawing is damaged.", e);
        }
    }

    private static boolean fine(float f) {
        return f > 0.001f && f < 1e7f;
    }

    private static byte[] bytes(InputStream in, Stop stop) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[1 << 16];
        for (int n; (n = in.read(b)) >= 0; ) {
            stop.check();
            out.write(b, 0, n);
            if (out.size() > MOST_BYTES) throw new SourceException(SourceException.Kind.TOO_BIG, "This drawing is too large.");
        }
        return out.toByteArray();
    }

    /** A part of it, with so many pixels for each of its own. */
    Bitmap draw(RectF part, float scale, Stop stop) throws IOException {
        scale = (float) Math.min(scale, Math.sqrt(MOST_PIXELS / (double) (part.width() * part.height())));
        Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(part.width() * scale)), Math.max(1, Math.round(part.height() * scale)), Bitmap.Config.ARGB_8888);
        Timed c = new Timed(b, stop);
        try {
            c.scale(scale, scale);
            c.translate(-part.left, -part.top);
            svg.renderToCanvas(c, new RectF(0, 0, width, height));
            return b;
        } catch (Late e) {
            if (stop.stopped()) throw new StoppedException();
            throw new SourceException(SourceException.Kind.TOO_BIG, "This drawing takes too long.");
        } catch (RuntimeException | StackOverflowError e) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This drawing is damaged.", e);
        }
    }

    private static final class Late extends RuntimeException {
    }

    /** Ends the drawing when nobody waits any more or when it takes too long. */
    private static final class Timed extends Canvas {
        private final Stop stop;
        private final long end = SystemClock.uptimeMillis() + TIME;

        Timed(Bitmap b, Stop stop) {
            super(b);
            this.stop = stop;
        }

        private void check() {
            if (stop.stopped() || SystemClock.uptimeMillis() > end) throw new Late();
        }

        @Override
        public int save() {
            check();
            return super.save();
        }

        @Override
        public void drawPath(Path path, Paint paint) {
            check();
            super.drawPath(path, paint);
        }

        @Override
        public void drawText(String text, float x, float y, Paint paint) {
            check();
            super.drawText(text, x, y, paint);
        }
    }
}
