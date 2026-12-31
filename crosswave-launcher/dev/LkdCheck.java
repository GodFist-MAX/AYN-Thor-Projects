package dev.crosswave.launcher;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.imageio.ImageIO;

/**
 * Checks the live background with no Android device: both scales on both screens, the glow, the
 * frame timing, and a file from tools/lkd-gen opened by the app's own reader. It needs python3 with
 * Pillow. From crosswave-launcher:
 *
 *   javac -d /tmp/lkdcheck app/java/dev/crosswave/launcher/Lkd{File,Fit,Glow,Pace}.java dev/LkdCheck.java
 *   java -cp /tmp/lkdcheck dev.crosswave.launcher.LkdCheck [FOLDER]
 *
 * With a folder, every .lkd file in it has to open and fill both screens too.
 */
public class LkdCheck {
    private static final int TOP_W = 1920, TOP_H = 1080, BOTTOM_W = 1240, BOTTOM_H = 1080;
    /** Real clip sizes, sizes the generator writes, and the extremes the reader accepts. */
    private static final int[][] SIZES = {
            {256, 64}, {256, 48}, {192, 48}, {128, 33}, {96, 96}, {64, 66},
            {320, 180}, {640, 360}, {960, 1080}, {1240, 1080}, {1920, 1080}, {1080, 1920}, {1920, 480}, {1280, 320},
            {1, 1}, {1920, 1}, {1, 1920}, {7, 5}
    };
    private static int failed;

    public static void main(String[] args) throws Exception {
        for (int[] s : SIZES) fill(s[0], s[1]);
        System.out.println("fill: " + SIZES.length + " clip sizes, both scales, top alone and both screens");
        for (boolean crop : new boolean[]{false, true}) {
            show("top screen", crop, LkdFit.of(LkdFit.Part.ALL, crop, 256, 64, TOP_W, TOP_H), TOP_W, TOP_H);
            show("top screen, spanning", crop, LkdFit.of(LkdFit.Part.UPPER, crop, 256, 64, TOP_W, TOP_H), TOP_W, TOP_H);
            show("bottom screen, spanning", crop, LkdFit.of(LkdFit.Part.LOWER, crop, 256, 64, BOTTOM_W, BOTTOM_H), BOTTOM_W, BOTTOM_H);
        }
        glow();
        pace();
        file();
        if (args.length > 0) folder(new File(args[0]));
        System.out.println(failed == 0 ? "all checks passed" : failed + " checks failed");
        if (failed > 0) System.exit(1);
    }

    /** The picture is drawn on the whole surface, so a bar could only come from outside the frame (below 0 or above 1). */
    private static void fill(int clipW, int clipH) {
        String clip = clipW + "x" + clipH;
        for (boolean crop : new boolean[]{false, true}) {
            String at = clip + (crop ? " crop" : " stretch");
            LkdFit all = LkdFit.of(LkdFit.Part.ALL, crop, clipW, clipH, TOP_W, TOP_H);
            LkdFit upper = LkdFit.of(LkdFit.Part.UPPER, crop, clipW, clipH, TOP_W, TOP_H);
            LkdFit lower = LkdFit.of(LkdFit.Part.LOWER, crop, clipW, clipH, BOTTOM_W, BOTTOM_H);
            covers(at + " top", all, clipW, clipH, TOP_W, TOP_H, TOP_W, TOP_H);
            covers(at + " upper", upper, clipW, clipH, TOP_W, TOP_H, TOP_W, TOP_H + BOTTOM_H);
            covers(at + " lower", lower, clipW, clipH, BOTTOM_W, BOTTOM_H, TOP_W, TOP_H + BOTTOM_H);
            check(at + " the screens meet", near(upper.bottom, lower.top) && near(lower.left + lower.right, 1));
            if (crop) {
                sameShape(at + " top", all, clipW, clipH, TOP_W, TOP_H);
                sameShape(at + " upper", upper, clipW, clipH, TOP_W, TOP_H);
                sameShape(at + " lower", lower, clipW, clipH, BOTTOM_W, BOTTOM_H);
                check(at + " trims one way only", near(all.right - all.left, 1) || near(all.bottom - all.top, 1));
                check(at + " trims one way only, spanning", near(upper.right - upper.left, 1) || near(lower.bottom - upper.top, 1));
            } else {
                check(at + " shows all of it", near(all.left, 0) && near(all.top, 0) && near(all.right, 1) && near(all.bottom, 1));
                check(at + " shows all of it, spanning", near(upper.left, 0) && near(upper.right, 1) && near(upper.top, 0)
                        && near(lower.bottom, 1) && near(lower.right - lower.left, (float) BOTTOM_W / TOP_W));
            }
        }
    }

    private static void covers(String at, LkdFit f, int clipW, int clipH, int w, int h, int allW, int allH) {
        check(at + " leaves no bar", f.left >= 0 && f.top >= 0 && f.right <= 1 && f.bottom <= 1 && f.left < f.right && f.top < f.bottom);
        // The strip this screen showed when a wide clip kept its shape between two bars.
        double strip = Math.min(h, h * ((double) allW / clipW) / ((double) allH / clipH));
        check(at + " draws no more than the strip", f.rows >= 1 && f.rows <= Math.max(h / 8, Math.ceil(strip)));
    }

    private static void sameShape(String at, LkdFit f, int clipW, int clipH, int w, int h) {
        double across = w / ((f.right - f.left) * (double) clipW), down = h / ((f.bottom - f.top) * (double) clipH);
        check(at + " keeps the clip's shape", Math.abs(across / down - 1) < 0.002);
    }

    private static void show(String screen, boolean crop, LkdFit f, int w, int h) {
        System.out.printf("fill: 256x64 %s, %s: %.0f%% of its width and %.0f%% of its height on all of %dx%d (%d rows drawn)%n",
                crop ? "crop/zoom" : "stretch", screen, 100 * (f.right - f.left), 100 * (f.bottom - f.top), w, h, f.rows);
    }

    /** Large bright areas beside black, the way the old glow washed out. */
    private static void glow() throws Exception {
        int[] colors = {0xFFFFFF, 0xF0D8F8, 0xF0B8A0, 0xFF3010, 0x20E0FF, 0x000000, 0x503010, 0x000000};
        BufferedImage im = new BufferedImage(256, 64, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 256; x++) im.setRGB(x, y, y > 40 && x % 8 == 0 ? 0 : colors[x / 32]);
        }
        byte[] data = generate(im);
        LkdFile clip = LkdFile.decode(data), lit = LkdFile.decode(data);
        LkdGlow.add(lit);
        int most = 0, whites = 0, wasWhite = 0, spill = 0, over = 0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 256; x++) {
                int brightest = 0;
                for (int c = 0; c < 3; c++) brightest = Math.max(brightest, at(clip, x, y, c));
                for (int c = 0; c < 3; c++) {
                    int own = at(clip, x, y, c), now = at(lit, x, y, c);
                    int beside = Math.max(Math.max(at(clip, x - 1, y, c), at(clip, x + 1, y, c)), Math.max(at(clip, x, y - 1, c), at(clip, x, y + 1, c)));
                    if (now > Math.max(own, beside) || now < own) over++;
                    if (brightest >= 230) most = Math.max(most, now - own);
                    if (brightest == 0) spill = Math.max(spill, now);
                }
                if (white(clip, x, y)) wasWhite++;
                if (white(lit, x, y)) whites++;
            }
        }
        boolean flat = true;
        for (int i = 0; i < colors.length; i++) {
            for (int c = 0; c < 3; c++) flat &= at(lit, i * 32 + 16, 20, c) == at(clip, i * 32 + 16, 20, c);
        }
        check("glow keeps the color inside every flat area", flat);
        check("glow turns nothing white", whites == wasWhite);
        check("glow leaves bright pixels as they are", most <= 9);
        check("glow stays between a pixel and its brightest neighbor", over == 0);
        check("glow lights the dark beside a bright area", spill > 0);
        LkdFile tall = LkdFile.decode(generate(new BufferedImage(96, 96, BufferedImage.TYPE_INT_RGB)));
        byte[] before = tall.rgb.clone();
        LkdGlow.add(tall);
        check("glow leaves a 96-line clip alone", Arrays.equals(before, tall.rgb));
        System.out.println("glow: bright pixels change by at most " + most + " of 255, white pixels " + wasWhite + " before and "
                + whites + " after, black beside a bright area rises to " + spill);
    }

    private static int at(LkdFile f, int x, int y, int c) {
        int cx = Math.max(0, Math.min(f.width - 1, x)), cy = Math.max(0, Math.min(f.height - 1, y));
        return f.rgb[(cy * f.width + cx) * 3 + c] & 255;
    }

    private static boolean white(LkdFile f, int x, int y) {
        return at(f, x, y, 0) >= 250 && at(f, x, y, 1) >= 250 && at(f, x, y, 2) >= 250;
    }

    private static void pace() {
        check("a clip redraws every 60 ms", LkdPace.redrawDelayMs(60, 1f, 60) == LkdFile.FRAME_MS);
        check("double speed redraws every 30 ms", LkdPace.redrawDelayMs(60, 2f, 60) == 30);
        check("the 30 FPS preset caps it", LkdPace.redrawDelayMs(60, 4f, 30) == 33);
        check("a still is not redrawn", LkdPace.redrawDelayMs(1, 1f, 60) == -1);
        StringBuilder frames = new StringBuilder();
        for (int ms = 0; ms <= 240; ms += LkdFile.FRAME_MS) frames.append(LkdPace.frameAt(ms * 1_000_000L, 4, 1f));
        check("frames step in order and loop", "01230".contentEquals(frames));
        System.out.println("pace: one frame every " + LkdPace.redrawDelayMs(60, 1f, 60) + " ms, a still is drawn once");
    }

    /** Pictures to an .lkd with the generator, then back through the app's reader. */
    private static void file() throws Exception {
        Random random = new Random(7);
        BufferedImage[] in = new BufferedImage[3];
        for (int i = 0; i < in.length; i++) {
            in[i] = new BufferedImage(7, 5, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 5; y++) for (int x = 0; x < 7; x++) in[i].setRGB(x, y, random.nextInt(1 << 24));
        }
        byte[] data = generate(in);
        byte[] tar = unzip(data);
        LkdFile out = LkdFile.decode(data);
        boolean same = out.width == 7 && out.height == 5 && out.count == 3;
        for (int i = 0; same && i < in.length; i++) {
            for (int y = 0; y < 5; y++) {
                for (int x = 0; x < 7; x++) {
                    int o = i * out.frameBytes() + (y * 7 + x) * 3;
                    int bgr = (out.rgb[o + 2] & 255) << 16 | (out.rgb[o + 1] & 255) << 8 | out.rgb[o] & 255;
                    same &= bgr == (in[i].getRGB(x, y) & 0xFFFFFF);
                }
            }
        }
        int version = data[4], compression = tar[512 + 30];
        check("a generated file opens with every pixel in place", same);
        check("the generator writes version 3, uncompressed", version == 3 && compression == 0);
        for (int v = 3; v <= 5; v++) {
            byte[] other = data.clone();
            other[4] = (byte) v;
            check("version " + v + " opens", LkdFile.decode(other).count == 3);
        }
        tar[512 + 30] = 1;
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        packed.write(data, 0, LkdFile.HEADER);
        try (GZIPOutputStream gz = new GZIPOutputStream(packed)) {
            gz.write(tar);
        }
        String refused = "";
        try {
            LkdFile.decode(packed.toByteArray());
        } catch (IOException e) {
            refused = e.getMessage();
        }
        check("a compressed picture is refused", refused.contains("compressed"));
        System.out.println("file: generator to app, 3 frames of 7x5, version " + version + ", compression " + compression + ", pixels "
                + (same ? "identical" : "different"));
    }

    private static void folder(File dir) throws IOException {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".lkd"));
        if (files == null || files.length == 0) throw new IOException("no .lkd files in " + dir);
        for (File f : files) {
            try {
                LkdFile clip = LkdFile.decode(Files.readAllBytes(f.toPath()));
                LkdGlow.add(clip);
                fill(clip.width, clip.height);
            } catch (IOException e) {
                check(f.getName() + ": " + e.getMessage(), false);
            }
        }
        System.out.println("folder: " + files.length + " files opened");
    }

    private static byte[] generate(BufferedImage... frames) throws Exception {
        File dir = Files.createTempDirectory("lkdcheck").toFile();
        List<String> cmd = new ArrayList<>(Arrays.asList("python3", "tools/lkd-gen/lkd_gen.py", "-o", new File(dir, "out.lkd").getPath(), "--images"));
        for (int i = 0; i < frames.length; i++) {
            File png = new File(dir, String.format("%03d.png", i));
            ImageIO.write(frames[i], "png", png);
            cmd.add(png.getPath());
        }
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String said = new String(p.getInputStream().readAllBytes());
        if (p.waitFor() != 0) throw new IOException("lkd_gen.py failed: " + said);
        byte[] data = Files.readAllBytes(new File(dir, "out.lkd").toPath());
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
        return data;
    }

    private static byte[] unzip(byte[] lkd) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(lkd, LkdFile.HEADER, lkd.length - LkdFile.HEADER))) {
            return in.readAllBytes();
        }
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < 1e-5f;
    }

    private static void check(String what, boolean ok) {
        if (ok) return;
        failed++;
        System.out.println("FAILED: " + what);
    }
}
