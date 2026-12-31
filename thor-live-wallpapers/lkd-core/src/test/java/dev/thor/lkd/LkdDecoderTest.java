package dev.thor.lkd;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class LkdDecoderTest {
    @Test
    public void roundTripObservedShapes() throws Exception {
        // Movies, stills, meters and backgrounds seen in the Carrozzeria set. Synthetic pixels only.
        roundTrip(3, 256, 64, 60);
        roundTrip(4, 128, 33, 150);
        roundTrip(5, 192, 48, 150);
        roundTrip(3, 256, 48, 1);
        roundTrip(4, 128, 33, 1);
        roundTrip(5, 192, 48, 1);
        roundTrip(3, 96, 96, 1);
        roundTrip(4, 64, 66, 1);
        roundTrip(5, 192, 48, 29);
        roundTrip(3, 256, 64, 50);
    }

    @Test
    public void paddedRowsAndTopDown() throws Exception {
        roundTrip(3, 127, 5, 3);
        byte[][] frames = new byte[][]{SpecEncoder.ramp(13, 4, 0), SpecEncoder.ramp(13, 4, 1)};
        byte[] strip = new byte[13 * 4 * 3 * 2];
        System.arraycopy(frames[0], 0, strip, 0, frames[0].length);
        System.arraycopy(frames[1], 0, strip, frames[0].length, frames[1].length);
        byte[] bmp = SpecEncoder.bmp24(13, 8, strip, false);
        byte[] file = wrap(4, bmp, 2);
        LkdClip clip = LkdDecoder.decode(file);
        assertArrayEquals(frames[0], frame(clip, 0));
        assertArrayEquals(frames[1], frame(clip, 1));
    }

    @Test
    public void keepsHeaderFields() throws Exception {
        byte[] file = SpecEncoder.pack(5, 9, 12, 8, 4, SpecEncoder.ramp(8, 4, 0));
        LkdClip clip = LkdDecoder.decode(file);
        assertEquals(5, clip.version);
        assertEquals(9, clip.unknown);
        assertEquals(12, clip.category);
        assertTrue(clip.isStill());
    }

    @Test
    public void rejectsGarbage() throws Exception {
        byte[] ok = SpecEncoder.pack(3, 1, 7, 4, 2, SpecEncoder.ramp(4, 2, 0), SpecEncoder.ramp(4, 2, 1));
        reject(new byte[]{1, 2, 3, 4});
        reject(Arrays.copyOf(ok, 10));
        byte[] version = ok.clone();
        version[4] = 2;
        reject(version);
        byte[] version6 = ok.clone();
        version6[4] = 6;
        reject(version6);
        byte[] zeroFrames = ok.clone();
        zeroFrames[16] = 0;
        zeroFrames[17] = 0;
        zeroFrames[18] = 0;
        zeroFrames[19] = 0;
        reject(zeroFrames);
        byte[] notGzip = ok.clone();
        notGzip[20] = 0;
        reject(notGzip);
    }

    @Test
    public void rejectsBadBmp() throws Exception {
        byte[] rgb = SpecEncoder.ramp(4, 4, 0);
        byte[] compressed = SpecEncoder.bmp24(4, 4, rgb, true);
        compressed[30] = 1;
        reject(wrap(3, compressed, 1));
        byte[] bpp = SpecEncoder.bmp24(4, 4, rgb, true);
        bpp[28] = 32;
        reject(wrap(3, bpp, 1));
        byte[] shortPix = Arrays.copyOf(SpecEncoder.bmp24(4, 4, rgb, true), 60);
        reject(wrap(3, shortPix, 1));
        byte[] mismatch = SpecEncoder.bmp24(4, 4, rgb, true);
        reject(wrap(3, mismatch, 3));
    }

    @Test
    public void pythonCreatorMatchesDecoder() throws Exception {
        String script = System.getProperty("lkd.gen");
        if (script == null || script.isEmpty()) fail("lkd.gen path missing");
        Process proc = new ProcessBuilder("python3", "-c",
                "import importlib.util, sys\n"
                        + "spec = importlib.util.spec_from_file_location('lkd_gen', sys.argv[1])\n"
                        + "m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)\n"
                        + "w, h, n = 17, 5, 4\n"
                        + "frames = []\n"
                        + "for i in range(n):\n"
                        + "    rgb = bytearray(w * h * 3)\n"
                        + "    for y in range(h):\n"
                        + "        for x in range(w):\n"
                        + "            o = (y * w + x) * 3\n"
                        + "            rgb[o] = (i * 30 + x) & 255\n"
                        + "            rgb[o + 1] = (y * 7) & 255\n"
                        + "            rgb[o + 2] = (x + y + i) & 255\n"
                        + "    frames.append((w, h, bytes(rgb)))\n"
                        + "sys.stdout.buffer.write(m.pack(frames, version=4))\n",
                script).start();
        byte[] data = readAll(proc.getInputStream());
        String err = new String(readAll(proc.getErrorStream()), StandardCharsets.UTF_8);
        int code = proc.waitFor();
        if (code != 0) fail(err);
        LkdClip clip = LkdDecoder.decode(data);
        assertEquals(4, clip.version);
        assertEquals(17, clip.width);
        assertEquals(5, clip.height);
        assertEquals(4, clip.frameCount);
        byte[] first = frame(clip, 0);
        assertEquals((byte) 0, first[0]);
        assertEquals((byte) 0, first[1]);
        assertEquals((byte) 0, first[2]);
        int last = 17 * 5 * 3 - 3;
        byte[] end = frame(clip, 3);
        int x = 16;
        int y = 4;
        assertEquals((byte) ((3 * 30 + x) & 255), end[last]);
        assertEquals((byte) ((y * 7) & 255), end[last + 1]);
        assertEquals((byte) ((x + y + 3) & 255), end[last + 2]);
    }

    private static void roundTrip(int version, int w, int h, int count) throws Exception {
        byte[][] frames = new byte[count][];
        for (int i = 0; i < count; i++) frames[i] = SpecEncoder.ramp(w, h, i);
        LkdClip clip = LkdDecoder.decode(SpecEncoder.pack(version, 1, 7, w, h, frames));
        assertEquals(version, clip.version);
        assertEquals(w, clip.width);
        assertEquals(h, clip.height);
        assertEquals(count, clip.frameCount);
        assertEquals(count == 1, clip.isStill());
        for (int i = 0; i < count; i++) assertArrayEquals("frame " + i, frames[i], frame(clip, i));
        byte[] again = new byte[w * h * 3];
        clip.copyRgb(count + 1, again, 0);
        assertArrayEquals(frames[1 % count], again);
    }

    private static byte[] frame(LkdClip clip, int index) {
        byte[] out = new byte[clip.frameBytes()];
        clip.copyRgb(index, out, 0);
        return out;
    }

    private static byte[] wrap(int version, byte[] bmp, int frames) throws IOException {
        byte[] one = SpecEncoder.pack(version, 1, 7, 4, 2, SpecEncoder.ramp(4, 2, 0));
        // Rebuild with the supplied BMP by packing a throwaway and swapping is harder.
        // Use the encoder's tar+gzip path through a one-frame pack only when shapes match.
        // Here we assemble the container the same way SpecEncoder does, via pack of a dummy
        // when the BMP was produced for a known shape. For mismatches, splice the member.
        return spliceMember(one, bmp, frames);
    }

    private static byte[] spliceMember(byte[] donor, byte[] bmp, int frames) throws IOException {
        byte[] header = Arrays.copyOf(donor, 20);
        header[4] = (byte) frames; // only used when frames < 256, which these tests are
        // Build a fresh container instead of splicing a decoded donor.
        byte[] tar = tarOnly(bmp);
        java.util.zip.GZIPOutputStream gz;
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        gz = new java.util.zip.GZIPOutputStream(raw);
        gz.write(tar);
        gz.close();
        byte[] payload = raw.toByteArray();
        byte[] out = new byte[20 + payload.length];
        out[0] = 'z';
        out[1] = 'L';
        out[2] = 'K';
        out[3] = 'D';
        out[4] = 3;
        out[16] = (byte) frames;
        System.arraycopy(payload, 0, out, 20, payload.length);
        return out;
    }

    private static byte[] tarOnly(byte[] data) {
        // Reuse a packed file's layout by encoding a 0-length-safe ustar member.
        byte[] header = new byte[512];
        byte[] name = "frames.bmp".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, header, 0, name.length);
        byte[] mode = "0000644\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(mode, 0, header, 100, mode.length);
        byte[] zero = "0000000\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(zero, 0, header, 108, zero.length);
        System.arraycopy(zero, 0, header, 116, zero.length);
        byte[] size = String.format("%011o\0", data.length).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(size, 0, header, 124, size.length);
        byte[] mtime = "00000000000\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(mtime, 0, header, 136, mtime.length);
        for (int i = 148; i < 156; i++) header[i] = ' ';
        header[156] = '0';
        byte[] magic = "ustar\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, header, 257, magic.length);
        header[263] = '0';
        header[264] = '0';
        int sum = 0;
        for (byte b : header) sum += b & 0xFF;
        byte[] chk = String.format("%06o\0 ", sum & 0777777).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(chk, 0, header, 148, chk.length);
        int pad = (512 - (data.length % 512)) % 512;
        byte[] out = new byte[512 + data.length + pad + 1024];
        System.arraycopy(header, 0, out, 0, 512);
        System.arraycopy(data, 0, out, 512, data.length);
        return out;
    }

    private static void reject(byte[] data) {
        try {
            LkdDecoder.decode(data);
            fail("expected failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null && !expected.getMessage().isEmpty());
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
