package dev.thor.lkd;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

/** Writes a spec-correct .lkd (BGR BMP inside gzip+tar) so the decoder tests don't trust the app. */
final class SpecEncoder {
    private SpecEncoder() {
    }

    static byte[] pack(int version, int unknown, int category, int width, int frameH, byte[]... frames) throws IOException {
        if (frames.length == 0) throw new IllegalArgumentException("no frames");
        int n = width * frameH * 3;
        byte[] strip = new byte[n * frames.length];
        for (int i = 0; i < frames.length; i++) {
            if (frames[i].length != n) throw new IllegalArgumentException("frame " + i);
            System.arraycopy(frames[i], 0, strip, i * n, n);
        }
        byte[] bmp = bmp24(width, frameH * frames.length, strip, true);
        byte[] tar = tar(bmp);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(raw)) {
            gz.write(tar);
        }
        byte[] payload = raw.toByteArray();
        byte[] out = new byte[20 + payload.length];
        out[0] = 'z';
        out[1] = 'L';
        out[2] = 'K';
        out[3] = 'D';
        put32(out, 4, version);
        put32(out, 8, unknown);
        put32(out, 12, category);
        put32(out, 16, frames.length);
        System.arraycopy(payload, 0, out, 20, payload.length);
        return out;
    }

    static byte[] ramp(int width, int height, int frame) {
        byte[] rgb = new byte[width * height * 3];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int o = (y * width + x) * 3;
                rgb[o] = (byte) ((frame * 40 + x) & 255);
                rgb[o + 1] = (byte) ((y * 3 + frame) & 255);
                rgb[o + 2] = (byte) ((x + y + frame * 17) & 255);
            }
        }
        return rgb;
    }

    /** Bottom-up when {@code bottomUp} is true. Pixels in {@code rgb} are top-down RGB. */
    static byte[] bmp24(int width, int height, byte[] rgb, boolean bottomUp) {
        int stride = (width * 3 + 3) & ~3;
        byte[] out = new byte[54 + stride * height];
        out[0] = 'B';
        out[1] = 'M';
        put32(out, 2, out.length);
        put32(out, 10, 54);
        put32(out, 14, 40);
        put32(out, 18, width);
        put32(out, 22, bottomUp ? height : -height);
        put16(out, 26, 1);
        put16(out, 28, 24);
        put32(out, 34, stride * height);
        put32(out, 38, 2835);
        put32(out, 42, 2835);
        for (int y = 0; y < height; y++) {
            int srcRow = bottomUp ? height - 1 - y : y;
            int src = srcRow * width * 3;
            int dst = 54 + y * stride;
            for (int x = 0; x < width; x++) {
                out[dst + x * 3] = rgb[src + x * 3 + 2];
                out[dst + x * 3 + 1] = rgb[src + x * 3 + 1];
                out[dst + x * 3 + 2] = rgb[src + x * 3];
            }
        }
        return out;
    }

    private static byte[] tar(byte[] data) {
        byte[] header = new byte[512];
        byte[] name = "frames.bmp".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, header, 0, name.length);
        write(header, 100, "0000644\0");
        write(header, 108, "0000000\0");
        write(header, 116, "0000000\0");
        String size = String.format("%011o\0", data.length);
        write(header, 124, size);
        write(header, 136, "00000000000\0");
        write(header, 148, "        ");
        header[156] = '0';
        write(header, 257, "ustar\0");
        write(header, 263, "00");
        int sum = 0;
        for (byte b : header) sum += b & 0xFF;
        write(header, 148, String.format("%06o\0 ", sum & 0777777));
        int pad = (512 - (data.length % 512)) % 512;
        byte[] out = new byte[512 + data.length + pad + 1024];
        System.arraycopy(header, 0, out, 0, 512);
        System.arraycopy(data, 0, out, 512, data.length);
        return out;
    }

    private static void write(byte[] dest, int at, String text) {
        byte[] raw = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(raw, 0, dest, at, raw.length);
    }

    private static void put32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    private static void put16(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
    }
}
