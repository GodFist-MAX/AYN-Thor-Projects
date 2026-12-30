package dev.crossbeat.core;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class TikTokStoreTest extends Test {
    private static final String KEY = "video:7100000000000000001", OTHER = "video:7100000000000000003";

    private TikTokStore store() {
        return new TikTokStore(dir);
    }

    private TikTokStore filled() throws Exception {
        TikTokStore s = store();
        TikTokImport.read(new ByteArrayInputStream(fixture("tiktok-current.json")), s, null);
        return s;
    }

    void theUsersSongIsSavedAndCorrected() throws Exception {
        TikTokStore s = filled();
        no(s.get(KEY).isIdentified());
        TikTokItem i = s.setSong(KEY, "  Made  Up\nSong ", "Nobody");
        eq("Made Up Song", i.title);
        eq(i, s.get(KEY));
        s.setSong(KEY, "Another Song", "Somebody");
        eq("Another Song", store().get(KEY).title);
        eq(1, store().count(TikTokItem::isIdentified));
        s.setSong(KEY, "", "ignored");
        no(store().get(KEY).isIdentified());
        eq("", store().get(KEY).artist);
        eq(null, store().get(KEY).identifiedBy);
        // The dates of the like stay.
        yes(store().get(KEY).likedAt > TikTokItem.NO_DATE);
    }

    void anExtensionNeverOverwritesTheUser() throws Exception {
        TikTokStore s = filled();
        Identification found = new Identification("Found Song", "Found Artist", "Dance with me #dance #ai", null, null);
        TikTokItem i = s.setIdentification(KEY, found);
        eq("Found Song", i.title);
        eq(TikTokItem.BY_EXTENSION, i.identifiedBy);
        eq(Arrays.asList("dance", "ai"), i.hashtags);
        eq(Category.AI_DANCE, i.category());
        s.setIdentification(KEY, new Identification("Better Song", "Found Artist", "", null, null));
        eq("Better Song", s.get(KEY).title);
        eq("Dance with me #dance #ai", s.get(KEY).caption);
        s.setSong(KEY, "My Song", "Me");
        s.setIdentification(KEY, found);
        eq("My Song", store().get(KEY).title);
        eq(TikTokItem.BY_USER, store().get(KEY).identifiedBy);
        s.setIdentification(OTHER, new Identification("", "", "", Arrays.asList("#", "song"), true));
        no(s.get(OTHER).isIdentified());
        eq(true, store().get(OTHER).isAi);
    }

    void theUsersCategoryWins() throws Exception {
        TikTokStore s = filled();
        s.setIdentification(KEY, new Identification("", "", "a song", null, null));
        eq(Category.SONG, s.get(KEY).category());
        s.setCategory(KEY, Category.AI_DANCE);
        eq(Category.AI_DANCE, store().get(KEY).category());
        s.setCategory(KEY, null);
        eq(Category.SONG, store().get(KEY).category());
    }

    void sharedLinksCarryTheirText() throws Exception {
        TikTokStore s = store();
        TikTokItem i = s.addShared("Look at this #dance #歌ってみた https://www.tiktok.com/@some.one/video/7100000000000000001?x=1", "A video", 5000);
        eq(KEY, i.key);
        eq(5000L, i.sharedAt);
        eq(0L, i.likedAt);
        eq("A video Look at this #dance #歌ってみた", i.caption);
        eq(Arrays.asList("dance", "歌ってみた"), i.hashtags);
        eq(Category.DANCE, i.category());
        eq("some.one", store().get(KEY).link.author);
        eq(i.caption, store().get(KEY).caption);
        fails(MusicException.NO_LINK, () -> s.addShared("no link", "either", 1));
        fails(MusicException.NO_LINK, () -> s.addShared(null, null, 1));
        eq(KEY, s.addShared(null, "https://www.tiktok.com/@some.one/video/7100000000000000001", 6000).key);
        eq(1, s.size());
        eq(6000L, s.get(KEY).sharedAt);
        eq("A video Look at this #dance #歌ってみた", s.get(KEY).caption);
    }

    void sharingAKnownVideoKeepsItsSong() throws Exception {
        TikTokStore s = filled();
        s.setSong(KEY, "My Song", "Me");
        TikTokItem i = s.addShared("https://www.tiktok.com/@a/video/7100000000000000001 #singing", null, 9000);
        eq("My Song", i.title);
        eq("a", i.link.author);
        yes(i.likedAt > TikTokItem.NO_DATE);
        eq(6, s.size());
        eq(9000L, store().get(KEY).sharedAt);
    }

    void shortLinksHaveNoVideoId() throws Exception {
        TikTokStore s = filled();
        TikTokItem i = s.addShared("https://vm.tiktok.com/ZMabcDEF1/", null, 1);
        eq("short:ZMabcDEF1", i.key);
        eq("https://vm.tiktok.com/ZMabcDEF1/", store().get("short:ZMabcDEF1").link.url());
        s.addShared("https://vm.tiktok.com/ZMabcDEF1", null, 2);
        eq(7, s.size());
    }

    void removedVideosStayAway() throws Exception {
        TikTokStore s = filled();
        s.remove(KEY);
        s.remove("video:1");
        eq(5, s.size());
        eq(5, store().size());
        TikTokImport.read(new ByteArrayInputStream(fixture("tiktok-current.json")), s, null);
        eq(null, store().get(KEY));
        s.addShared("https://www.tiktok.com/@a/video/7100000000000000001", null, 1);
        eq(6, store().size());
        TikTokImport.read(new ByteArrayInputStream(fixture("tiktok-current.json")), s, null);
        yes(store().get(KEY).likedAt > 0);
    }

    void listsAreSortedAndPaged() throws Exception {
        TikTokStore s = filled();
        List<TikTokItem> all = s.items(null, 0, 100);
        for (int i = 1; i < all.size(); i++) yes(all.get(i - 1).lastDate() >= all.get(i).lastDate());
        eq(all.subList(2, 4), s.items(null, 2, 2));
        eq(Collections.emptyList(), s.items(null, 6, 5));
        s.setSong(OTHER, "Song", "");
        eq(1, s.items(TikTokItem::isIdentified, 0, 10).size());
        eq(5, s.count(i -> !i.isIdentified()));
        eq(2, s.count(i -> i.link.kind == TikTokLink.Kind.SOUND));
    }

    void aCrashWhileSavingLosesOnlyThatEdit() throws Exception {
        TikTokStore s = filled();
        s.setSong(KEY, "First", "A");
        File f = new File(dir, "items.jsonl");
        Files.write(f.toPath(), utf8("\n{\"key\":\"video:7100000000000000003\",\"title\":\"Hal"), StandardOpenOption.APPEND);
        TikTokStore again = store();
        eq("First", again.get(KEY).title);
        no(again.get(OTHER).isIdentified());
        again.setSong(OTHER, "Second", "B");
        eq("Second", store().get(OTHER).title);
        eq("First", store().get(KEY).title);
        eq(6, store().size());
    }

    void strangeLinesAreIgnored() throws Exception {
        Files.write(new File(dir, "items.jsonl").toPath(), utf8("[]\n5\n\n{}\n{\"key\":5}\n{\"key\":\"video:\"}\n{\"key\":\"sound:1\"}\n{\"removed\":\"x\"}\n"
                + "{\"key\":\"video:7100000000000000001\",\"liked\":\"soon\",\"favorited\":-4,\"hashtags\":[1,null,\"ok\"],\"category\":\"none\",\"title\":\"T\",\"by\":\"them\"}\n"));
        TikTokStore s = store();
        eq(1, s.size());
        TikTokItem i = s.get(KEY);
        eq(0L, i.likedAt + i.favoritedAt);
        eq(Collections.singletonList("ok"), i.hashtags);
        eq(TikTokItem.BY_USER, i.identifiedBy);
        eq(null, i.chosenCategory);
    }

    void theFileDoesntGrowForever() throws Exception {
        TikTokStore s = filled();
        for (int i = 0; i < TikTokStore.SPARE_LINES + 200; i++) s.setSong(KEY, "Song " + i, "A");
        File f = new File(dir, "items.jsonl");
        yes(text(f).split("\n+").length < 500);
        eq("Song " + (TikTokStore.SPARE_LINES + 199), store().get(KEY).title);
        eq(6, store().size());
    }

    void unknownItemsAreRefused() throws Exception {
        TikTokStore s = filled();
        fails(MusicException.INVALID, () -> s.setSong("video:5", "A", "B"));
        fails(MusicException.INVALID, () -> s.setCategory("nonsense", Category.SONG));
        fails(MusicException.INVALID, () -> s.setIdentification(null, new Identification("A", "B", "", null, null)));
    }

    void clearDeletesEverything() throws Exception {
        TikTokStore s = filled();
        s.remove(KEY);
        s.clear();
        eq(0, s.size());
        eq(0, dir.listFiles().length);
        eq(6, new Object() {
            int again() throws Exception {
                return filled().size();
            }
        }.again());
    }

    void anUnreadableFileIsNeverOverwritten() throws Exception {
        yes(new File(dir, "items.jsonl").mkdir());
        TikTokStore s = store();
        eq(0, s.size());
        eq(null, s.get(KEY));
        fails(MusicException.STORAGE, () -> s.addShared("https://www.tiktok.com/@a/video/7100000000000000001", null, 1));
        fails(MusicException.STORAGE, () -> s.setSong(KEY, "A", "B"));
        yes(new File(dir, "items.jsonl").isDirectory());
    }

    void itemsHaveAJsonForm() throws Exception {
        TikTokStore s = filled();
        s.setSong(KEY, "Song", "Artist");
        String json = s.get(KEY).toJson().toString();
        yes(json.contains("\"title\":\"Song\"") && json.contains("\"category\":\"unknown\""));
    }
}
