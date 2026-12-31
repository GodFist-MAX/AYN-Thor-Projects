package dev.crosswave.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/**
 * A Pioneer / Carrozzeria .lkd animation: 20 bytes, then gzip of a tar whose one member is a
 * 24-bit BMP of frames stacked top to bottom. Carozerra (MIT, Yousuf Khan) documented that
 * layout. This reader is Crosswave's own. It does not ship any Pioneer picture.
 *
 * Classic clips are small and mostly 4:1 (256×64, 192×48, 128×33), one frame every 60 ms. Their
 * header says version 3, 4 or 5 depending on the display they were made for, with the same layout,
 * so the version is not checked. A file from tools/lkd-gen can be any size the limits below allow;
 * playback is still one frame every 60 ms before the speed setting.
 */
final class LkdFile {
    static final int FRAME_MS = 60;
    static final int HEADER = 20;
    private static final int MAX_EDGE = 1920;
    private static final int MAX_FRAMES = 240;
    private static final int MAX_PIXELS = 12_000_000;

    final int width;
    final int height;
    final int count;
    /** count frames, each width*height*3, top-down BGR, the order a 24-bit BMP stores. The GPU swaps it. */
    final byte[] rgb;

    private LkdFile(int width, int height, int count, byte[] rgb) {
        this.width = width;
        this.height = height;
        this.count = count;
        this.rgb = rgb;
    }

    int frameBytes() {
        return width * height * 3;
    }

    static LkdFile decode(byte[] data) throws IOException {
        if (data == null || data.length < HEADER || data[0] != 'z' || data[1] != 'L' || data[2] != 'K' || data[3] != 'D') {
            throw new IOException("not an .lkd file");
        }
        int declared = le32(data, 16);
        byte[] tar = gunzip(data, HEADER, data.length - HEADER);
        byte[] bmp = firstTarMember(tar);
        return slice(bmp, declared);
    }

    private static LkdFile slice(byte[] bmp, int declared) throws IOException {
        if (bmp.length < 54 || bmp[0] != 'B' || bmp[1] != 'M') throw new IOException("the archive is not a BMP");
        int pixOff = le32(bmp, 10);
        int width = le32(bmp, 18);
        int bmpHeight = le32(bmp, 22);
        int bpp = le16(bmp, 28);
        if (bpp != 24) throw new IOException("expected 24-bit color, got " + bpp);
        if (le32(bmp, 30) != 0) throw new IOException("the picture is compressed");
        boolean bottomUp = bmpHeight > 0;
        int height = Math.abs(bmpHeight);
        if (width <= 0 || height <= 0 || width > MAX_EDGE || height > MAX_EDGE * MAX_FRAMES) {
            throw new IOException("bad picture size");
        }
        int count = declared > 0 ? declared : 1;
        if (count > MAX_FRAMES || height % count != 0) throw new IOException("frame count does not match the picture");
        int frameH = height / count;
        if (frameH <= 0 || frameH > MAX_EDGE) throw new IOException("bad frame size");
        if ((long) width * frameH * count > MAX_PIXELS) throw new IOException("animation is too large to keep on the GPU");
        int stride = (width * 3 + 3) & ~3;
        if (pixOff < 54 || (long) pixOff + (long) stride * height > bmp.length) throw new IOException("truncated picture");
        byte[] rgb = new byte[width * frameH * count * 3];
        for (int f = 0; f < count; f++) {
            for (int y = 0; y < frameH; y++) {
                int fileRow = bottomUp ? height - 1 - (f * frameH + y) : f * frameH + y;
                int src = pixOff + fileRow * stride;
                int dst = (f * frameH + y) * width * 3;
                System.arraycopy(bmp, src, rgb, dst, width * 3);
            }
        }
        return new LkdFile(width, frameH, count, rgb);
    }

    private static byte[] gunzip(byte[] data, int off, int len) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data, off, len));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (out.size() + n > 64 * 1024 * 1024) throw new IOException("animation unpacked too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** The first real member: 512-byte header, octal size at byte 124. */
    private static byte[] firstTarMember(byte[] tar) throws IOException {
        if (tar.length < 512) throw new IOException("truncated archive");
        String field = new String(tar, 124, 12, StandardCharsets.US_ASCII).trim();
        int size;
        try {
            size = Integer.parseInt(field, 8);
        } catch (NumberFormatException e) {
            throw new IOException("unreadable archive");
        }
        if (size <= 0 || 512L + size > tar.length) throw new IOException("archive member overruns the file");
        byte[] member = new byte[size];
        System.arraycopy(tar, 512, member, 0, size);
        return member;
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }
}
