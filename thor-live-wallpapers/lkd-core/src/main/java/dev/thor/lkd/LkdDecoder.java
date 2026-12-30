package dev.thor.lkd;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * Reads a Pioneer / Carrozzeria {@code .lkd} file.
 *
 * <p>The layout was documented by Carozerra (MIT, Copyright 2026 Yousuf Khan,
 * https://github.com/youxufkhan/carozerra): a 20-byte header, then gzip of a tar whose one
 * member is an uncompressed 24-bit BMP. Frames are stacked top to bottom. Rows are bottom-up
 * BGR, padded to 4 bytes. There is no timing field. Versions 3, 4 and 5 share that layout.
 * This reader is Thor's own, adapted from Crosswave's {@code LkdFile}. It does not copy
 * Carozerra's source, and it does not ship any Pioneer picture.
 */
public final class LkdDecoder {
    public static final int HEADER = 20;
    public static final int MAX_EDGE = 1920;
    public static final int MAX_FRAMES = 512;
    public static final int MAX_PIXELS = 12_000_000;
    static final int MAX_UNPACKED = 64 * 1024 * 1024;

    private LkdDecoder() {
    }

    public static LkdClip decode(byte[] data) throws IOException {
        if (data == null || data.length < HEADER) throw new IOException("not an .lkd file");
        if (data[0] != 'z' || data[1] != 'L' || data[2] != 'K' || data[3] != 'D') {
            throw new IOException("not an .lkd file");
        }
        int version = le32(data, 4);
        int unknown = le32(data, 8);
        int category = le32(data, 12);
        int declared = le32(data, 16);
        if (version < 3 || version > 5) throw new IOException("unsupported .lkd version " + version);
        if (declared <= 0 || declared > MAX_FRAMES) throw new IOException("frame count is out of range");
        if (data[HEADER] != 0x1f || (data[HEADER + 1] & 0xFF) != 0x8b) {
            throw new IOException("missing gzip stream");
        }
        byte[] tar = gunzip(data, HEADER, data.length - HEADER);
        byte[] bmp = firstTarMember(tar);
        return slice(bmp, version, unknown, category, declared);
    }

    private static LkdClip slice(byte[] bmp, int version, int unknown, int category, int count) throws IOException {
        if (bmp.length < 54 || bmp[0] != 'B' || bmp[1] != 'M') throw new IOException("the archive is not a BMP");
        int pixOff = le32(bmp, 10);
        int width = le32(bmp, 18);
        int heightSigned = le32(bmp, 22);
        int planes = le16(bmp, 26);
        int bpp = le16(bmp, 28);
        int compression = le32(bmp, 30);
        if (planes != 1) throw new IOException("expected one color plane");
        if (bpp != 24) throw new IOException("expected 24-bit color, got " + bpp);
        if (compression != 0) throw new IOException("expected an uncompressed BMP");
        boolean bottomUp = heightSigned > 0;
        int height = heightSigned == Integer.MIN_VALUE ? -1 : Math.abs(heightSigned);
        if (width <= 0 || height <= 0 || width > MAX_EDGE || height > (long) MAX_EDGE * MAX_FRAMES) {
            throw new IOException("bad picture size");
        }
        if (height % count != 0) throw new IOException("frame count does not match the picture");
        int frameH = height / count;
        if (frameH <= 0 || frameH > MAX_EDGE) throw new IOException("bad frame size");
        long pixels = (long) width * frameH * count;
        if (pixels > MAX_PIXELS) throw new IOException("animation is too large");
        int stride = (width * 3 + 3) & ~3;
        if (pixOff < 54 || pixOff > 4096) throw new IOException("bad picture offset");
        long need = (long) pixOff + (long) stride * height;
        if (need > bmp.length) throw new IOException("truncated picture");
        byte[] rgb = new byte[(int) (pixels * 3)];
        for (int f = 0; f < count; f++) {
            for (int y = 0; y < frameH; y++) {
                int fileRow = bottomUp ? height - 1 - (f * frameH + y) : f * frameH + y;
                long srcLong = (long) pixOff + (long) fileRow * stride;
                if (srcLong < 0 || srcLong + (long) width * 3 > bmp.length) throw new IOException("truncated picture");
                int src = (int) srcLong;
                int dst = (f * frameH + y) * width * 3;
                for (int x = 0; x < width; x++) {
                    // BMP stores blue, green, red. Keep red in the first byte.
                    rgb[dst] = bmp[src + 2];
                    rgb[dst + 1] = bmp[src + 1];
                    rgb[dst + 2] = bmp[src];
                    src += 3;
                    dst += 3;
                }
            }
        }
        return new LkdClip(version, unknown, category, width, frameH, count, rgb);
    }

    private static byte[] gunzip(byte[] data, int off, int len) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data, off, len));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if ((long) out.size() + n > MAX_UNPACKED) throw new IOException("animation unpacked too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (ZipException e) {
            throw new IOException("corrupt gzip stream");
        }
    }

    /** The first real member: a 512-byte header, octal size at byte 124. */
    private static byte[] firstTarMember(byte[] tar) throws IOException {
        if (tar.length < 512) throw new IOException("truncated archive");
        String field = new String(tar, 124, 12, StandardCharsets.US_ASCII).trim();
        int size;
        try {
            if (field.isEmpty()) throw new NumberFormatException("empty");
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
