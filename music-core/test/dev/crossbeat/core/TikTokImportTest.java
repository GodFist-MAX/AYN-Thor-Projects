package dev.crossbeat.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.channels.ClosedByInterruptException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class TikTokImportTest extends Test {
    private TikTokStore store() {
        return new TikTokStore(new File(dir, "tiktok"));
    }

    private static InputStream in(byte[] data) {
        return new ByteArrayInputStream(data);
    }

    private static TikTokImport.Result read(byte[] data, TikTokStore store) throws MusicException {
        return TikTokImport.read(in(data), store, null);
    }

    /** A ZIP with these files: name, content, name, content… */
    private static byte[] zip(Object... files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < files.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) files[i]));
                zip.write((byte[]) files[i + 1]);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static long utc(String time) {
        return Instant.parse(time).toEpochMilli();
    }

    private static String keys(TikTokStore s) {
        List<String> keys = new ArrayList<>();
        for (TikTokItem i : s.items(null, 0, 1000)) keys.add(i.key.replaceFirst("(video|sound):\\d+0(\\d)$", "$1$2"));
        return String.join(" ", keys);
    }

    private static String likes(String... links) {
        StringBuilder b = new StringBuilder("{\"Activity\":{\"Like List\":{\"ItemFavoriteList\":[");
        for (String l : links) b.append(b.charAt(b.length() - 1) == '[' ? "" : ",").append("{\"Date\":\"2024-01-01 00:00:00\",\"Link\":\"").append(l).append("\"}");
        return b.append("]}}}").toString();
    }

    private static String video(int n) {
        return "https://www.tiktokv.com/share/video/" + (7300000000000000000L + n) + "/";
    }

    void readsTheCurrentLayout() throws Exception {
        TikTokStore s = store();
        TikTokImport.Result r = read(fixture("tiktok-current.json"), s);
        eq("{\"liked\":3,\"favorites\":2,\"sounds\":2,\"added\":6,\"known\":0,\"skipped\":1}", r.toJson().toString());
        eq("video1 video2 video3 video5 sound1 sound2", keys(s));
        TikTokItem both = s.get("video:7100000000000000002");
        eq(utc("2026-05-03T19:00:00Z"), both.likedAt);
        eq(utc("2026-04-02T18:00:00Z"), both.favoritedAt);
        eq(0L, both.sharedAt);
        // Liked twice: once in the store, with the later date.
        eq(utc("2026-05-04T20:11:12Z"), s.get("video:7100000000000000001").likedAt);
        TikTokItem sound = s.get("sound:6800000000000000001");
        eq(0L, sound.likedAt);
        eq(utc("2026-03-01T07:30:00Z"), sound.favoritedAt);
    }

    void readsTheLayoutOf2025() throws Exception {
        TikTokStore s = store();
        TikTokImport.Result r = read(fixture("tiktok-2025.json"), s);
        eq("2 1 0", r.liked + " " + r.favorites + " " + r.sounds);
        eq("video1 video3 video2", keys(s));
    }

    void readsTheOlderLayout() throws Exception {
        TikTokStore s = store();
        TikTokImport.Result r = read(fixture("tiktok-older.json"), s);
        eq("2 1 1", r.liked + " " + r.favorites + " " + r.sounds);
        eq("sound1 video2 video1", keys(s));
    }

    void findsTheListsAtAnyDepthAndInBothSpellings() throws Exception {
        for (String json : new String[]{
                "{\"Likes and Favourites\":{\"Favourite Videos\":{\"FavouriteVideoList\":[{\"Date\":\"2024-01-01 00:00:00\",\"Link\":\"" + video(1) + "\"}]}}}",
                "{\"a\":[{\"b\":{\"Like List\":[{\"link\":\"" + video(1) + "\",\"date\":\"2024-01-01 00:00:00\"}]}}]}",
                "[{\"ItemFavoriteList\":[{\"DATE\":\"2024-01-01 00:00:00\",\"LINK\":\"" + video(1) + "\"}]}]",
                "{\"like_list\":{\"item_favorite_list\":[{\"date\":\"2024-01-01T00:00:00Z\",\"video_link\":\"" + video(1) + "\"}]}}",
                "\uFEFF" + likes(video(1))}) {
            TikTokStore s = new TikTokStore(new File(dir, "s" + json.hashCode()));
            eq(1, read(utf8(json), s).added);
            eq(utc("2024-01-01T00:00:00Z"), s.items(null, 0, 1).get(0).lastDate());
        }
    }

    void readsTheZipItComesIn() throws Exception {
        TikTokStore s = store();
        byte[] zip = zip("TikTok_Data_1/", new byte[0], "TikTok_Data_1/README.txt", utf8("hello"), "TikTok_Data_1/user_data_tiktok.json", fixture("tiktok-current.json"),
                "TikTok_Data_1/video.mp4", new byte[200_000]);
        eq(6, read(zip, s).added);
        eq("video1 video2 video3 video5 sound1 sound2", keys(s));
    }

    void readsAZipThatMacOsMade() throws Exception {
        byte[] zip = zip("__MACOSX/._user_data.json", new byte[]{0, 5, 22, 7, 0}, "._user_data.json", new byte[]{0, 5, 22, 7, 0}, "user_data.json", fixture("tiktok-older.json"));
        eq(3, read(zip, store()).added);
    }

    void readsAZipWithSeveralFiles() throws Exception {
        TikTokStore s = store();
        TikTokImport.Result r = read(zip("Likes.JSON", utf8(likes(video(1), video(2))), "other.json", utf8("{\"x\":1}"), "more.json", utf8(likes(video(2), video(3)))), s);
        eq(3, r.liked);
        eq(3, s.size());
    }

    void readsAZipWithoutCompression() throws Exception {
        byte[] json = fixture("tiktok-2025.json");
        CRC32 crc = new CRC32();
        crc.update(json);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            ZipEntry e = new ZipEntry("user_data.json");
            e.setMethod(ZipEntry.STORED);
            e.setSize(json.length);
            e.setCrc(crc.getValue());
            zip.putNextEntry(e);
            zip.write(json);
        }
        eq(3, read(out.toByteArray(), store()).added);
    }

    void importsTheSameFileOnlyOnce() throws Exception {
        TikTokStore s = store();
        eq(6, read(fixture("tiktok-current.json"), s).added);
        TikTokImport.Result again = read(zip("user_data_tiktok.json", fixture("tiktok-current.json")), s);
        eq("0 6", again.added + " " + again.known);
        eq(6, s.size());
        eq(6, store().size());
    }

    void aLaterExportAddsWhatIsNew() throws Exception {
        TikTokStore s = store();
        read(utf8(likes(video(1), video(2))), s);
        String later = likes(video(2), video(3)).replace("2024-01-01", "2024-02-02");
        TikTokImport.Result r = read(utf8(later), s);
        eq("1 1", r.added + " " + r.known);
        eq(3, s.size());
        eq(utc("2024-02-02T00:00:00Z"), s.get("video:7300000000000000002").likedAt);
        // An older file doesn't turn the date back.
        read(utf8(likes(video(2))), s);
        eq(utc("2024-02-02T00:00:00Z"), s.get("video:7300000000000000002").likedAt);
    }

    void songsStayWhenImportedAgain() throws Exception {
        TikTokStore s = store();
        read(fixture("tiktok-current.json"), s);
        s.setSong("video:7100000000000000001", "Made Up Song", "Nobody");
        s.setCategory("video:7100000000000000001", Category.DANCE);
        s.remove("video:7100000000000000003");
        TikTokImport.Result r = read(fixture("tiktok-current.json"), s);
        eq("0 5 2", r.added + " " + r.known + " " + r.skipped);
        for (TikTokStore t : new TikTokStore[]{s, store()}) {
            TikTokItem i = t.get("video:7100000000000000001");
            eq("Made Up Song", i.title);
            eq("Nobody", i.artist);
            eq(TikTokItem.BY_USER, i.identifiedBy);
            eq(Category.DANCE, i.category());
            eq(null, t.get("video:7100000000000000003"));
        }
    }

    void nothingElseIsStored() throws Exception {
        for (String name : new String[]{"tiktok-current.json", "tiktok-2025.json", "tiktok-older.json"}) {
            String source = new String(fixture(name), "UTF-8");
            yes(source.contains("PRIVATE") && source.contains("192.0.2.") && source.contains("79000000000000000"));
            TikTokStore s = store();
            read(fixture(name), s);
            for (File f : new File(dir, "tiktok").listFiles()) {
                String stored = text(f);
                // Neither what the file says about people, nor the videos that were only watched, shared, or sent.
                for (String no : new String[]{"PRIVATE", "192.0.2.", "79000000000000000", "example_user", "Android 13", "example.com", "comment", "Chat"}) no(stored.contains(no));
                for (String line : stored.split("\n")) yes(line.matches("\\{\"key\":\"(video|sound):\\d+\"(,\"url\":\"https:[^\"]+\")?(,\"(liked|favorited)\":\\d+){1,2}\\}"));
            }
            for (TikTokItem i : s.items(null, 0, 100)) {
                no(i.isIdentified());
                eq("", i.caption);
                eq(Category.UNKNOWN, i.category());
            }
            s.clear();
        }
    }

    void aFileThatBreaksOffChangesNothing() throws Exception {
        TikTokStore s = store();
        read(utf8(likes(video(9))), s);
        String before = text(new File(dir, "tiktok/items.jsonl"));
        byte[] json = fixture("tiktok-current.json"), zip = zip("a/readme.txt", utf8("x"), "a/user_data_tiktok.json", json, "a/z.bin", new byte[500]);
        for (int n = 60; n < json.length - 2; n += 37) {
            byte[] part = Arrays.copyOf(json, n);
            fails(MusicException.DAMAGED, () -> read(part, s));
        }
        int local = new String(zip, "ISO-8859-1").indexOf("PK\u0001\u0002");
        for (int n = 60; n < local - 1; n += 37) {
            byte[] part = Arrays.copyOf(zip, n);
            try {
                read(part, s);
                // The JSON file can be complete although the archive isn't.
                yes(n > local - 600);
                s.clear();
                read(utf8(likes(video(9))), s);
            } catch (MusicException e) {
                yes(e.code.equals(MusicException.DAMAGED) || e.code.equals(MusicException.NOT_AN_EXPORT));
            }
        }
        eq(before, text(new File(dir, "tiktok/items.jsonl")));
        eq("video9", keys(s));
    }

    void aDamagedZipChangesNothing() throws Exception {
        TikTokStore s = store();
        byte[] zip = zip("user_data_tiktok.json", fixture("tiktok-current.json"));
        for (int at = 60; at < 700; at += 23) {
            byte[] broken = zip.clone();
            broken[at] ^= 0x55;
            fails(MusicException.DAMAGED, () -> read(broken, s));
        }
        eq(0, s.size());
    }

    void malformedJsonIsRefused() throws Exception {
        TikTokStore s = store();
        String good = likes(video(1));
        for (String bad : new String[]{good + "x", good + good, good.replace("}]", "]"), good.replace("\"Link\":", "\"Link\""), good.replace("[{", "[{,"), "{\"a\":nope}", "{"})
            fails(MusicException.DAMAGED, () -> read(utf8(bad), s));
        fails(MusicException.DAMAGED, () -> read(utf8("{\"Like List\":" + String.join("", Collections.nCopies(100_000, "[")) + "1"), s));
        eq(0, s.size());
    }

    void otherFilesAreRefused() throws Exception {
        TikTokStore s = store();
        fails(MusicException.NOT_AN_EXPORT, () -> read(new byte[0], s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(utf8("Date: 2024-01-01 00:00:00 UTC\nLink: " + video(1)), s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(utf8("\"text\""), s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10}, s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(zip("Likes and Favorites/Like List.txt", utf8("Date: 2024-01-01\nLink: " + video(1))), s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(zip("inner.zip", zip("user_data.json", fixture("tiktok-older.json"))), s));
        fails(MusicException.NOT_AN_EXPORT, () -> read(zip("user_data.json", utf8("Date: 2024-01-01")), s));
        eq(0, s.size());
    }

    void aLockedZipSaysWhatToDo() throws Exception {
        byte[] zip = zip("user_data.json", fixture("tiktok-older.json"));
        zip[6] |= 1;
        yes(fails(MusicException.NOT_AN_EXPORT, () -> read(zip, store())).getMessage().contains("Unzip it"));
    }

    void aFileWithoutLikesSaysSo() throws Exception {
        for (String json : new String[]{"{}", "[]", "{\"Activity\":{\"Like List\":{\"ItemFavoriteList\":null},\"Favorite Videos\":{\"FavoriteVideoList\":[]}}}",
                "{\"Your Activity\":{\"Watch History\":{\"VideoList\":[{\"Date\":\"2024-01-01 00:00:00\",\"Link\":\"" + video(1) + "\"}]}}}",
                likes("https://www.example.com/", "https://www.tiktok.com/@someone")}) fails(MusicException.NOTHING_FOUND, () -> read(utf8(json), store()));
        fails(MusicException.NOTHING_FOUND, () -> read(zip("user_data.json", utf8("{\"Activity\":{}}")), store()));
    }

    void strangeEntriesAreSkipped() throws Exception {
        String json = "{\"Like List\":{\"ItemFavoriteList\":[null,1,\"x\",[],{},{\"Date\":\"2024-01-01 00:00:00\"},{\"Link\":null},{\"Link\":5},{\"Link\":{\"Link\":\"" + video(4) + "\"}},"
                + "{\"Date\":null,\"Link\":\"" + video(1) + "\"},{\"Date\":\"yesterday\",\"Link\":\"" + video(2) + "\",\"Extra\":[1,{\"a\":2}]},"
                + "{\"Link\":\"" + String.join("", Collections.nCopies(3000, "x")) + "\"}]}}";
        TikTokStore s = store();
        TikTokImport.Result r = read(utf8(json), s);
        eq(2, r.liked);
        eq(TikTokItem.NO_DATE, s.get("video:7300000000000000001").likedAt);
        eq(TikTokItem.NO_DATE, s.get("video:7300000000000000002").likedAt);
    }

    void datesAreUtc() {
        eq(utc("2024-05-02T18:04:05Z"), TikTokImport.date("2024-05-02 18:04:05"));
        eq(utc("2024-05-02T18:04:05Z"), TikTokImport.date(" 2024-05-02 18:04:05 UTC "));
        eq(utc("2024-05-02T18:04:05Z"), TikTokImport.date("2024-05-02T18:04:05.123Z"));
        eq(utc("2024-05-02T16:04:05Z"), TikTokImport.date("2024-05-02T18:04:05+02:00"));
        eq(utc("2024-05-02T00:00:00Z"), TikTokImport.date("2024-5-2"));
        for (String bad : new String[]{null, "", "N/A", "2024-13-01 00:00:00", "2024-02-30 00:00:00", "1970-01-01 00:00:00", "9999-01-01 00:00:00", "02/05/2024", "1714673045"})
            eq(TikTokItem.NO_DATE, TikTokImport.date(bad));
    }

    void aZipBombIsStopped() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("zeros.bin"));
            byte[] zeros = new byte[1 << 20];
            for (int i = 0; i < 64; i++) zip.write(zeros);
        }
        yes(out.size() < 100_000);
        TikTokStore s = store();
        fails(MusicException.TOO_LARGE, () -> TikTokImport.read(in(out.toByteArray()), s, null, 10 << 20, 1000));
        // The same in the JSON file itself.
        byte[] spaces = new byte[20 << 20];
        Arrays.fill(spaces, (byte) ' ');
        fails(MusicException.TOO_LARGE, () -> TikTokImport.read(in(zip("user_data.json", spaces)), s, null, 10 << 20, 1000));
        fails(MusicException.TOO_LARGE, () -> TikTokImport.read(in(spaces), s, null, 10 << 20, 1000));
        eq(0, s.size());
    }

    void tooManyFilesOrVideosAreStopped() throws Exception {
        TikTokStore s = store();
        Object[] files = new Object[2 * (TikTokImport.MAX_FILES + 1)];
        for (int i = 0; i < files.length; i += 2) {
            files[i] = i + ".txt";
            files[i + 1] = new byte[0];
        }
        byte[] zip = zip(files);
        fails(MusicException.TOO_LARGE, () -> read(zip, s));
        byte[] json = utf8(likes(video(1), video(2), video(3), video(3)));
        fails(MusicException.TOO_LARGE, () -> TikTokImport.read(in(json), s, null, 1 << 20, 2));
        eq(3, TikTokImport.read(in(json), s, null, 1 << 20, 3).added);
        // Together with what is already there, too.
        fails(MusicException.TOO_LARGE, () -> TikTokImport.read(in(utf8(likes(video(4)))), s, null, 1 << 20, 3));
        eq(3, s.size());
    }

    /** The tests run with little memory, so this fails when the file is kept in it. */
    void aHugeFileIsReadAsAStream() throws Exception {
        byte[] message = utf8("{\"Date\":\"2024-01-01 00:00:00\",\"From\":\"PRIVATE\",\"Content\":\"" + String.join("", Collections.nCopies(100_000, "PRIVATE ")) + "\"},");
        long size = 400L << 20;
        InputStream messages = new InputStream() {
            private long pos;

            @Override
            public int read() {
                return pos >= size / message.length * message.length ? -1 : message[(int) (pos++ % message.length)];
            }

            @Override
            public int read(byte[] b, int off, int len) {
                long left = size / message.length * message.length - pos;
                if (left == 0) return -1;
                int at = (int) (pos % message.length), n = (int) Math.min(left, Math.min(len, message.length - at));
                System.arraycopy(message, at, b, off, n);
                pos += n;
                return n;
            }
        };
        String after = likes(video(1), video(2));
        InputStream file = new SequenceInputStream(new SequenceInputStream(in(utf8("{\"Direct Messages\":{\"ChatHistory\":[")), messages), in(utf8("{}]}," + after.substring(1))));
        yes(Runtime.getRuntime().maxMemory() < size);
        List<Long> bytes = new ArrayList<>();
        TikTokStore s = store();
        TikTokImport.Result r = TikTokImport.read(file, s, (read, found) -> {
            bytes.add(read);
            return true;
        });
        eq(2, r.added);
        yes(bytes.get(bytes.size() - 1) > size - message.length);
    }

    void theUserCanStopIt() throws Exception {
        TikTokStore s = store();
        byte[] file = fixture("tiktok-current.json");
        fails(MusicException.CANCELLED, () -> TikTokImport.read(in(file), s, (bytes, found) -> false));
        Thread.currentThread().interrupt();
        fails(MusicException.CANCELLED, () -> read(file, s));
        yes(Thread.interrupted());

        // A stream may notice the interrupt before the import does.
        InputStream closed = new InputStream() {
            @Override
            public int read() throws IOException {
                Thread.currentThread().interrupt();
                throw new ClosedByInterruptException();
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return read();
            }
        };
        fails(MusicException.CANCELLED, () -> TikTokImport.read(closed, s, null));
        yes(Thread.interrupted());
        eq(0, s.size());
        no(new File(dir, "tiktok/items.jsonl").exists());
    }

    void readErrorsSaySo() throws Exception {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("/storage/emulated/0/private/path");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return read();
            }
        };
        MusicException e = fails(MusicException.STORAGE, () -> TikTokImport.read(new SequenceInputStream(in(utf8("{\"a\":")), broken), store(), null));
        no(e.getMessage().contains("/storage"));
    }

    void aFullDiskChangesNothing() throws Exception {
        File file = new File(dir, "tiktok");
        yes(file.createNewFile());
        TikTokStore s = store();
        fails(MusicException.STORAGE, () -> read(fixture("tiktok-current.json"), s));
        eq(0, s.size());
    }
}
