package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Names in the encodings that archives had before Unicode. */
public final class EncodingsTest {
    private static final String[][] NAMES = {
            {"Shift_JIS", "ja", "新しいフォルダ/日本語.txt", "写真/表紙.jpg", "ソフト能力表.doc", "第１話「はじまり」.mp4"},
            {"Shift_JIS", "ja", "資料/議事録.txt"},
            {"GB18030", "zh", "新建文件夹/测试.txt", "图片/风景.jpg", "第一集.mp4", "音乐/月亮.mp3"},
            {"GB18030", "zh", "我的照片.jpg"},
            {"Big5", "zh", "新增資料夾/測試.txt", "圖片/風景.jpg", "第一集.mp4", "音樂/月亮.mp3"},
            {"EUC-KR", "ko", "새 폴더/한글 문서.txt", "사진/여름.jpg", "음악/노래.mp3"},
            {"IBM866", "ru", "Новая папка/Привет мир.txt", "Фото/Лето.jpg", "МУЗЫКА/Песня.mp3"},
            {"windows-1251", "ru", "Новая папка/Привет мир.txt", "Фото/Лето.jpg", "МУЗЫКА/Песня.mp3"},
            {"IBM850", "de", "Übersicht/Grüße aus Köln.txt", "Straße.jpg"},
            {"windows-1252", "de", "Übersicht/Grüße aus Köln.txt", "Straße.jpg"},
            {"IBM850", "fr", "Été à la plage/Forêt.jpg", "garçon.txt"},
            {"windows-1252", "es", "Canción/El niño.mp3", "Año nuevo.txt"},
    };

    private static List<byte[]> bytes(String[] row) {
        List<byte[]> all = new ArrayList<>();
        for (int i = 2; i < row.length; i++) all.add(row[i].getBytes(Charset.forName(row[0])));
        return all;
    }

    private static List<String> read(List<byte[]> names, Charset c) {
        List<String> all = new ArrayList<>();
        for (byte[] n : names) all.add(new String(n, c));
        return all;
    }

    private static void check(String[] row, String language, boolean dos) {
        List<byte[]> names = bytes(row);
        Charset got = Encodings.guess(names, language, dos);
        // Two encodings can have the same letters in the same places. What counts is what the names look like.
        Check.same(read(names, Charset.forName(row[0])), read(names, got), row[0] + " read as " + got + " on a device in " + language);
    }

    @Test
    public void theDevicesOwnLanguage() {
        for (String[] row : NAMES) check(row, row[1], !row[0].startsWith("windows"));
    }

    @Test
    public void anotherLanguage() {
        for (String[] row : NAMES) check(row, "en", !row[0].startsWith("windows"));
    }

    @Test
    public void aWrongHint() {
        for (String[] row : NAMES) {
            if (row.length > 3) check(row, row[1].equals("de") ? "ru" : "de", row[0].startsWith("windows"));
        }
    }

    @Test
    public void centralEurope() {
        check(new String[] {"windows-1250", "pl", "Zażółć gęślą jaźń.txt", "Święta.jpg"}, "pl", false);
        check(new String[] {"IBM852", "cs", "Příliš žluťoučký kůň.txt", "Léto.jpg"}, "cs", true);
        check(new String[] {"windows-1253", "el", "Καλημέρα κόσμε.txt"}, "el", false);
    }

    /** Whatever the bytes are, there is an answer, and every choice exists. */
    @Test
    public void nonsense() {
        List<byte[]> names = new ArrayList<>();
        byte[] all = new byte[256];
        for (int i = 0; i < 256; i++) all[i] = (byte) i;
        names.add(all);
        names.add(new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0x81});
        names.add(new byte[0]);
        Check.that(Encodings.guess(names, "xx", true) != null, "an answer");
        Check.that(Encodings.guess(new ArrayList<>(), "en", false) != null, "an answer for no names");
        Check.that(Encodings.choices().size() > 15, "choices: " + Encodings.choices().size());
        Check.same(null, Encodings.utf8(new byte[] {(byte) 0xC0, (byte) 0x80}));
    }
}
