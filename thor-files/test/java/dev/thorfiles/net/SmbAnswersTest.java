package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** The answers that are taken apart without smbj, also when a hostile server makes them up. */
public final class SmbAnswersTest {
    private static ByteBuffer bytes(int length) {
        return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** As it is, also if it has halves of characters. */
    private static byte[] text(String s) {
        ByteBuffer b = bytes(2 * s.length());
        for (char c : s.toCharArray()) b.putChar(c);
        return b.array();
    }

    private static byte[] list(Object[]... files) {
        ByteBuffer b = bytes(4096);
        int last = 0;
        for (Object[] f : files) {
            byte[] name = text((String) f[0]);
            last = b.position();
            int next = last + (68 + name.length + 7 & ~7);
            b.putInt(next - last).putInt(0).position(last + 24);
            b.putLong(SmbLink.Entry.time(1_600_000_000_123L)).putLong(0).putLong((Long) f[1]).putLong(0);
            b.putInt((Integer) f[2]).putInt(name.length).putInt((Integer) f[3]).put(name).position(next);
        }
        b.putInt(last, 0);
        return Arrays.copyOf(b.array(), b.position());
    }

    private static byte[] answer(String... shares) {
        ByteBuffer b = bytes(4096);
        b.put(new byte[] {5, 0, 2, 3, 0x10, 0, 0, 0}).position(24);
        b.putInt(1).putInt(1).putInt(0x20000).putInt(shares.length).putInt(0x20004).putInt(shares.length);
        for (String s : shares) b.putInt(0x20008).putInt(s.endsWith(":") ? 1 : 0).putInt(0x2000c);
        for (String s : shares) {
            for (String t : new String[] {s, "A comment"}) {
                byte[] text = text(t + "\0");
                b.putInt(text.length / 2).putInt(0).putInt(text.length / 2).put(text);
                while (b.position() % 4 != 0) b.put((byte) 0);
            }
        }
        b.putInt(shares.length).putInt(0).putInt(0);
        b.putShort(8, (short) b.position());
        return Arrays.copyOf(b.array(), b.position());
    }

    private static final byte[] LIST = list(new Object[] {"plain.txt", 5L, 0x80, 0}, new Object[] {"Ordner ä", 0L, 0x10, 0},
        new Object[] {"half \ud83d.txt", 6L << 30, 0x20, 0}, new Object[] {"link", 0L, 0x410, 0xA000000C},
        new Object[] {"in a cloud", 7L, 0x420, 0x9000001A});

    @Test
    public void lists() throws Exception {
        List<String> got = new ArrayList<>();
        SmbLink.names(LIST, (name, e, link) -> got.add(name + " " + e.size + " " + e.folder() + " " + link + " " + e.modified));
        same(List.of("plain.txt 5 false false 1600000000123", "Ordner ä 0 true false 1600000000123",
            "half \ud83d.txt 6442450944 false false 1600000000123", "link 0 true true 1600000000123",
            "in a cloud 7 false false 1600000000123"), got);
        same(-1L, new SmbLink.Entry(0, 0, 0).modified, "no time");
    }

    @Test
    public void shares() throws Exception {
        byte[] good = answer("Files", "Fotos ä & 日本", "C$", "Printer:");
        same(List.of("Files", "Fotos ä & 日本"), SmbShares.names(good));
        same(good, SmbShares.join(good), "one part");
        same(List.of(), SmbShares.names(answer()));

        // The same in three parts.
        ByteArrayOutputStream parts = new ByteArrayOutputStream();
        for (int at = 24, n = 0; at < good.length; n++) {
            int length = Math.min(good.length - at, 60);
            ByteBuffer head = bytes(24).put(good, 0, 24);
            head.put(3, (byte) ((n == 0 ? 1 : 0) | (at + length == good.length ? 2 : 0))).putShort(8, (short) (24 + length));
            parts.write(head.array());
            parts.write(good, at, length);
            at += length;
        }
        byte[] all = parts.toByteArray();
        same(List.of("Files", "Fotos ä & 日本"), SmbShares.names(SmbShares.join(all)));
        for (int n = 0; n < all.length; n++) same(null, SmbShares.join(Arrays.copyOf(all, n)), "only " + n + " bytes");

        ByteBuffer no = bytes(44).put(good, 0, 24).putInt(1).putInt(1).putInt(0).putInt(0).putInt(5);
        SmbLink.Refused e = fails(SmbLink.Refused.class, () -> SmbShares.names(no.array()));
        same(SmbLink.DENIED, e.code, "access denied");
    }

    /** Whatever comes, it is either read or refused. Nothing runs for long, and no memory is taken for what isn't there. */
    @Test(seconds = 60)
    public void nonsense() {
        Random r = new Random(7);
        byte[] shares = answer("Files", "Fotos ä & 日本", "C$", "Printer:");
        for (int i = 0; i < 300_000; i++) {
            byte[] a = LIST.clone(), b = shares.clone();
            for (int k = r.nextInt(4); k >= 0; k--) {
                byte v = (byte) (r.nextInt(3) == 0 ? 0xff : r.nextInt(256));
                a[r.nextInt(a.length)] = v;
                b[r.nextInt(b.length)] = v;
            }
            if (r.nextInt(5) == 0) a = Arrays.copyOf(a, r.nextInt(a.length));
            if (r.nextInt(5) == 0) b = Arrays.copyOf(b, r.nextInt(b.length));
            int[] n = {0};
            try {
                SmbLink.names(a, (name, e, link) -> n[0]++);
            } catch (IOException e) {
                // That is an answer, too.
            }
            that(n[0] <= a.length / 68, "more files than fit in the answer");
            try {
                byte[] whole = SmbShares.join(b);
                if (whole != null) SmbShares.names(whole);
            } catch (IOException e) {
                // As above.
            }
        }
    }
}
