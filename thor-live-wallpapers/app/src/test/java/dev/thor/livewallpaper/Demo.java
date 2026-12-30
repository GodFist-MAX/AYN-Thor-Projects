package dev.thor.livewallpaper;

import dev.thor.lkd.Fit;
import dev.thor.lkd.LkdDecoder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.zip.GZIPOutputStream;

/** Made-up wallpapers for the tests, as real {@code .lkd} files. Nothing here comes from a car stereo. */
public final class Demo {
    /** The color of one pixel of one frame, as 0xRRGGBB. */
    public interface Art {
        int at(int x, int y, int frame);
    }

    private Demo() {
    }

    public static Art plain(int rgb) {
        return (x, y, frame) -> rgb;
    }

    /** A library entry without a file behind it. */
    public static Library.Item item(String id) {
        return new Library.Item(id, Library.Kind.LKD, id + ".lkd", new File("nowhere", id), 128, 32, 24, 0);
    }

    public static Assignments.State state(String top, String bottom, String span) {
        return state(top, bottom, span, Fit.Scale.STRETCH);
    }

    public static Assignments.State state(String top, String bottom, String span, Fit.Scale scale) {
        return new Assignments.State(top, bottom, span, scale, 16, 30);
    }

    public static Filmstrip strip(int width, int height, int frames, Art art) throws IOException {
        return Filmstrip.of(LkdDecoder.decode(lkd(width, height, frames, art)));
    }

    /** A library entry with its file. */
    public static Library.Item clip(File library, String id, int width, int height, int frames, Art art) throws IOException {
        File dir = new File(library, id);
        Files.createDirectories(dir.toPath());
        Library.Item item = new Library.Item(id, Library.Kind.LKD, id + ".lkd", dir, width, height, frames, 0);
        Files.write(item.media().toPath(), lkd(width, height, frames, art));
        return item;
    }

    /** The layout {@link LkdDecoder} describes: 20 bytes, then a gzipped tar with one tall bitmap in it. */
    public static byte[] lkd(int width, int height, int frames, Art art) throws IOException {
        int rows = height * frames;
        int stride = (width * 3 + 3) & ~3;
        ByteBuffer bmp = ByteBuffer.allocate(54 + stride * rows).order(ByteOrder.LITTLE_ENDIAN);
        bmp.put((byte) 'B').put((byte) 'M').putInt(bmp.capacity()).putInt(0).putInt(54);
        bmp.putInt(40).putInt(width).putInt(rows).putShort((short) 1).putShort((short) 24);
        for (int row = 0; row < rows; row++) {
            int line = 54 + (rows - 1 - row) * stride;
            for (int x = 0; x < width; x++) {
                int rgb = art.at(x, row % height, row / height);
                bmp.put(line + x * 3, (byte) rgb);
                bmp.put(line + x * 3 + 1, (byte) (rgb >> 8));
                bmp.put(line + x * 3 + 2, (byte) (rgb >> 16));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("zLKD".getBytes(StandardCharsets.US_ASCII));
        out.write(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(4).putInt(1).putInt(7).putInt(frames).array());
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(tarHeader("frames.bmp", bmp.capacity()));
            gzip.write(bmp.array());
            gzip.write(new byte[(512 - bmp.capacity() % 512) % 512 + 1024]);
        }
        return out.toByteArray();
    }

    private static byte[] tarHeader(String name, int size) {
        byte[] header = new byte[512];
        put(header, 0, name);
        put(header, 100, "0000644");
        put(header, 124, String.format(Locale.ROOT, "%011o", size));
        put(header, 136, "00000000000");
        put(header, 148, "        ");
        put(header, 156, "0");
        put(header, 257, "ustar");
        int sum = 0;
        for (byte b : header) sum += b & 0xFF;
        put(header, 148, String.format(Locale.ROOT, "%06o", sum));
        header[154] = 0;
        return header;
    }

    private static void put(byte[] header, int at, String text) {
        byte[] raw = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(raw, 0, header, at, raw.length);
    }
}
