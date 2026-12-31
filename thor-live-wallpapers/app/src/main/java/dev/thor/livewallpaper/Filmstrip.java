package dev.thor.livewallpaper;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Movie;
import android.media.MediaMetadataRetriever;

import dev.thor.lkd.FrameClock;
import dev.thor.lkd.FrameSource;
import dev.thor.lkd.LkdDecoder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A wallpaper's frames, small enough to keep many in memory. The gallery and the screen map draw
 * these. The big preview and the wallpaper itself use {@link Playback} at full size.
 */
public final class Filmstrip {
    static final int MAX_WIDTH = 384;
    static final int MAX_HEIGHT = 216;
    /** One strip's budget. It holds 96 frames of 256×64, and a classic clip has 60. */
    static final int MAX_BYTES = 6 * 1024 * 1024;
    /** Columns in {@link #levels}. */
    public static final int BANDS = 24;
    private static final int GLOW_W = 12;
    private static final int GLOW_H = 6;
    private static final int GIF_STEP_MS = 100;
    /** A video strip is the first 2.4 seconds. More would take long to decode. */
    static final int VIDEO_STILLS = 12;
    static final int VIDEO_STEP_MS = 200;

    /** Size and frame choice for a strip. */
    record Plan(int width, int height, int every, int count) {
    }

    public final int width;
    public final int height;
    public final int bytes;
    private final Bitmap[] frames;
    private final Bitmap[] glow;
    private final float[][] levels;
    private final int every;
    private final int stepMs;

    private Filmstrip(List<Bitmap> pictures, int every, int stepMs) {
        this.frames = pictures.toArray(new Bitmap[0]);
        this.every = Math.max(1, every);
        this.stepMs = stepMs;
        width = frames[0].getWidth();
        height = frames[0].getHeight();
        glow = new Bitmap[frames.length];
        levels = new float[frames.length][];
        int[] pixels = new int[width * height];
        float loudest = 0.05f;
        int total = 0;
        for (int i = 0; i < frames.length; i++) {
            Bitmap frame = frames[i];
            total += frame.getAllocationByteCount();
            if (pixels.length < frame.getWidth() * frame.getHeight()) pixels = new int[frame.getWidth() * frame.getHeight()];
            frame.getPixels(pixels, 0, frame.getWidth(), 0, 0, frame.getWidth(), frame.getHeight());
            glow[i] = averaged(pixels, frame.getWidth(), frame.getHeight());
            levels[i] = bands(pixels, frame.getWidth(), frame.getHeight());
            for (float level : levels[i]) loudest = Math.max(loudest, level);
            frame.prepareToDraw();
        }
        for (float[] row : levels) {
            for (int b = 0; b < row.length; b++) row[b] = Math.min(1f, row[b] / loudest);
        }
        bytes = total;
    }

    public boolean moves() {
        return frames.length > 1;
    }

    public Bitmap frame(long elapsedNs, int fps) {
        return frames[index(elapsedNs, fps)];
    }

    /** The frame averaged down to a few pixels, for light that spills past the picture. */
    public Bitmap glow(long elapsedNs, int fps) {
        return glow[index(elapsedNs, fps)];
    }

    /** How bright each band of the picture is, left to right, 0 to 1. */
    public float[] levels(long elapsedNs, int fps) {
        return levels[index(elapsedNs, fps)];
    }

    /** Pictures that play by frame rate follow the user's speed. A GIF or video strip keeps its own time. */
    int index(long elapsedNs, int fps) {
        if (frames.length <= 1) return 0;
        long step = stepMs > 0 ? stepMs * 1_000_000L : FrameClock.periodNs(fps) * every;
        return (int) (Math.max(0, elapsedNs) / step % frames.length);
    }

    int count() {
        return frames.length;
    }

    static Plan plan(int srcW, int srcH, int frames) {
        float scale = Math.min(1f, Math.min(MAX_WIDTH / (float) srcW, MAX_HEIGHT / (float) srcH));
        int w = Math.max(1, Math.round(srcW * scale));
        int h = Math.max(1, Math.round(srcH * scale));
        int room = Math.max(1, MAX_BYTES / (w * h * 4));
        int total = Math.max(1, frames);
        int every = (total + room - 1) / room;
        return new Plan(w, h, every, (total + every - 1) / every);
    }

    static Filmstrip load(Library.Item item) throws IOException {
        return switch (item.kind) {
            case LKD -> of(LkdDecoder.decode(Library.readAll(item.media())));
            case GIF -> ofGif(item);
            case STILL, SEQUENCE -> ofPictures(item);
            case VIDEO -> ofVideo(item);
        };
    }

    static Filmstrip of(FrameSource source) {
        int w = source.width();
        int h = source.height();
        Plan plan = plan(w, h, source.frameCount());
        byte[] rgb = new byte[w * h * 3];
        int[] argb = new int[plan.width * plan.height];
        List<Bitmap> out = new ArrayList<>(plan.count);
        for (int i = 0; i < plan.count; i++) {
            source.copyRgb(i * plan.every, rgb, 0);
            shrink(rgb, w, h, argb, plan.width, plan.height);
            out.add(Bitmap.createBitmap(argb, plan.width, plan.height, Bitmap.Config.ARGB_8888));
        }
        return new Filmstrip(out, plan.every, 0);
    }

    private static Filmstrip ofGif(Library.Item item) throws IOException {
        byte[] data = Library.readAll(item.media());
        Movie movie = Movie.decodeByteArray(data, 0, data.length);
        if (movie == null || movie.width() < 1 || movie.height() < 1) throw new IOException("could not read that gif");
        int length = Math.max(0, movie.duration());
        Plan plan = plan(movie.width(), movie.height(), Math.max(1, length / GIF_STEP_MS));
        int step = GIF_STEP_MS * plan.every;
        List<Bitmap> out = new ArrayList<>(plan.count);
        for (int i = 0; i < plan.count; i++) {
            Bitmap bitmap = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFF000000);
            canvas.scale(plan.width / (float) movie.width(), plan.height / (float) movie.height());
            movie.setTime(Math.min(i * step, Math.max(0, length - 1)));
            movie.draw(canvas, 0, 0);
            out.add(bitmap);
        }
        return new Filmstrip(out, 1, step);
    }

    private static Filmstrip ofPictures(Library.Item item) throws IOException {
        Plan plan = plan(Math.max(1, item.width), Math.max(1, item.height), item.frames);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, item.width / plan.width)));
        List<Bitmap> out = new ArrayList<>(plan.count);
        for (int i = 0; i < plan.count; i++) {
            Bitmap read = BitmapFactory.decodeFile(item.frameFile(i * plan.every).getAbsolutePath(), options);
            if (read == null) throw new IOException("could not read a picture");
            out.add(Bitmap.createScaledBitmap(read, plan.width, plan.height, true));
        }
        return new Filmstrip(out, plan.every, 0);
    }

    private static Filmstrip ofVideo(Library.Item item) throws IOException {
        Plan plan = plan(Math.max(1, item.width), Math.max(1, item.height), VIDEO_STILLS);
        List<Bitmap> out = new ArrayList<>(VIDEO_STILLS);
        try (MediaMetadataRetriever video = new MediaMetadataRetriever()) {
            video.setDataSource(item.media().getAbsolutePath());
            String length = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long lengthMs = length == null ? 0 : Long.parseLong(length);
            for (int i = 0; i < VIDEO_STILLS && (i == 0 || i * VIDEO_STEP_MS < lengthMs); i++) {
                // Not the nearest key frame, which is faster: a short loop often has only one.
                Bitmap still = video.getScaledFrameAtTime(i * VIDEO_STEP_MS * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST, plan.width, plan.height);
                if (still != null) out.add(still.copy(Bitmap.Config.ARGB_8888, false));
            }
        } catch (RuntimeException e) {
            throw new IOException("could not read that video", e);
        }
        if (out.isEmpty()) throw new IOException("that video has no pictures");
        return new Filmstrip(out, 1, VIDEO_STEP_MS);
    }

    private static void shrink(byte[] rgb, int w, int h, int[] out, int outW, int outH) {
        for (int y = 0; y < outH; y++) {
            int y0 = y * h / outH;
            int y1 = Math.max(y0 + 1, (y + 1) * h / outH);
            for (int x = 0; x < outW; x++) {
                int x0 = x * w / outW;
                int x1 = Math.max(x0 + 1, (x + 1) * w / outW);
                int r = 0;
                int g = 0;
                int b = 0;
                for (int sy = y0; sy < y1; sy++) {
                    int at = (sy * w + x0) * 3;
                    for (int sx = x0; sx < x1; sx++) {
                        r += rgb[at++] & 0xFF;
                        g += rgb[at++] & 0xFF;
                        b += rgb[at++] & 0xFF;
                    }
                }
                int n = (x1 - x0) * (y1 - y0);
                out[y * outW + x] = 0xFF000000 | (r / n) << 16 | (g / n) << 8 | (b / n);
            }
        }
    }

    private static Bitmap averaged(int[] argb, int w, int h) {
        int[] out = new int[GLOW_W * GLOW_H];
        for (int y = 0; y < GLOW_H; y++) {
            int y0 = Math.min(h - 1, y * h / GLOW_H);
            int y1 = Math.min(h, Math.max(y0 + 1, (y + 1) * h / GLOW_H));
            for (int x = 0; x < GLOW_W; x++) {
                int x0 = Math.min(w - 1, x * w / GLOW_W);
                int x1 = Math.min(w, Math.max(x0 + 1, (x + 1) * w / GLOW_W));
                int r = 0;
                int g = 0;
                int b = 0;
                for (int sy = y0; sy < y1; sy++) {
                    for (int sx = x0; sx < x1; sx++) {
                        int p = argb[sy * w + sx];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                    }
                }
                int n = (x1 - x0) * (y1 - y0);
                out[y * GLOW_W + x] = 0xFF000000 | (r / n) << 16 | (g / n) << 8 | (b / n);
            }
        }
        return Bitmap.createBitmap(out, GLOW_W, GLOW_H, Bitmap.Config.ARGB_8888);
    }

    private static float[] bands(int[] argb, int w, int h) {
        float[] out = new float[BANDS];
        for (int band = 0; band < BANDS; band++) {
            int x0 = Math.min(w - 1, band * w / BANDS);
            int x1 = Math.min(w, Math.max(x0 + 1, (band + 1) * w / BANDS));
            long sum = 0;
            for (int y = 0; y < h; y++) {
                for (int x = x0; x < x1; x++) {
                    int p = argb[y * w + x];
                    sum += 3L * ((p >> 16) & 0xFF) + 6L * ((p >> 8) & 0xFF) + 2L * (p & 0xFF);
                }
            }
            out[band] = sum / (11f * 255f * h * (x1 - x0));
        }
        return out;
    }
}
