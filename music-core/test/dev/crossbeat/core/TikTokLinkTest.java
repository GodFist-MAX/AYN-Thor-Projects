package dev.crossbeat.core;

import java.util.Collections;

final class TikTokLinkTest extends Test {
    private static final String ID = "7100000000000000001";

    void everyFormOfAVideoLinkHasTheSameKey() {
        for (String url : new String[]{"https://www.tiktokv.com/share/video/" + ID + "/", "https://www.tiktok.com/@some.one_1/video/" + ID,
                "https://www.tiktok.com/@some.one_1/video/" + ID + "?is_from_webapp=1&sender_device=pc#x", "http://www.tiktok.com/@a/video/" + ID,
                "https://m.tiktok.com/v/" + ID + ".html?u_code=0", "tiktok.com/@a/photo/" + ID, "https://www.tiktok.com/embed/v2/" + ID,
                "https://m.tiktok.com/h5/share/video/" + ID + ".html", "HTTPS://WWW.TIKTOK.COM/@A/VIDEO/" + ID, " https://www.tiktokv.us/share/video/" + ID + " ",
                "https://www.tiktok.com/player/v1/" + ID, "https://www.tiktok.com:443/@a/video/" + ID + "/"}) {
            TikTokLink l = TikTokLink.parse(url);
            if (l == null) throw new AssertionError(url);
            eq("video:" + ID, l.key());
            eq(TikTokLink.Kind.VIDEO, l.kind);
        }
        eq("some.one_1", TikTokLink.parse("https://www.tiktok.com/@some.one_1/video/" + ID).author);
        eq("https://www.tiktok.com/@some.one_1/video/" + ID, TikTokLink.parse("https://www.tiktok.com/@some.one_1/video/" + ID + "?tracking=1").url());
    }

    void soundsKeepTheirOwnAddress() {
        TikTokLink l = TikTokLink.parse("https://m.tiktok.com/h5/share/music/6800000000000000001.html?share_id=5");
        eq("sound:6800000000000000001", l.key());
        eq("https://m.tiktok.com/h5/share/music/6800000000000000001.html", l.url());
        eq("sound:6800000000000000001", TikTokLink.parse("https://www.tiktok.com/music/Some-Song-1984-6800000000000000001").key());
        eq(TikTokLink.Kind.SOUND, l.kind);
    }

    void shortLinksStayUnderTheirCode() {
        eq("short:ZMabcDEF1", TikTokLink.parse("https://vm.tiktok.com/ZMabcDEF1/").key());
        eq("https://vt.tiktok.com/ZSxyz_12/", TikTokLink.parse("https://vt.tiktok.com/ZSxyz_12?k=1").url());
        eq("https://www.tiktok.com/t/ZTabc123/", TikTokLink.parse("https://www.tiktok.com/t/ZTabc123/").url());
        eq(TikTokLink.Kind.SHORT, TikTokLink.parse("https://www.tiktok.com/t/ZTabc123/").kind);
    }

    void otherAddressesAreNotLinks() {
        for (String url : new String[]{null, "", "hello", "https://www.tiktok.com/", "https://www.tiktok.com/tag/dance", "https://www.tiktok.com/@someone",
                "https://nottiktok.com/@a/video/" + ID, "https://www.tiktok.com.evil.example/@a/video/" + ID, "https://evil.example/https://www.tiktok.com/@a/video/" + ID,
                "https://someone@www.tiktok.com/@a/video/" + ID, "https://www.tiktok.com:8080/@a/video/" + ID, "ftp://www.tiktok.com/@a/video/" + ID,
                "https://www.tiktok.com/@a/video/12x4567", "https://www.tiktok.com/@a/video/123456789012345678901234", "https://www.tiktok.com/login?next=/video/" + ID,
                "https://www.tiktok.com/@a/video/" + ID + "/../../x", "file:///www.tiktok.com/@a/video/" + ID}) {
            eq(null, TikTokLink.parse(url));
        }
    }

    void findsTheLinkInSharedText() {
        eq("short:ZMabcDEF1", TikTokLink.find("Check this out! https://vm.tiktok.com/ZMabcDEF1/ #dance").key());
        eq("video:" + ID, TikTokLink.find("(https://www.tiktok.com/@a/video/" + ID + ").").key());
        eq("video:" + ID, TikTokLink.find("https://www.example.com/a and https://www.tiktok.com/@a, then https://www.tiktok.com/@a/video/" + ID).key());
        eq(null, TikTokLink.find("https://evil.example/www.tiktok.com/@a/video/" + ID));
        eq(null, TikTokLink.find("nothing here"));
        eq(null, TikTokLink.find(null));
        eq("Look  wow", TikTokLink.without("Look https://vm.tiktok.com/ZMabcDEF1/ wow").trim().replaceAll(" {3}", "  "));
    }

    void longTextIsQuickToSearch() {
        String dots = String.join("", Collections.nCopies(50_000, "a."));
        String slashes = "https://www.tiktok.com" + String.join("", Collections.nCopies(50_000, "/@a"));
        long start = System.nanoTime();
        eq(null, TikTokLink.find(dots));
        eq(null, TikTokLink.find(slashes));
        eq(null, TikTokLink.parse(slashes));
        eq(null, TikTokLink.find(String.join(" ", Collections.nCopies(5_000, "www.tiktok.com/x"))));
        between(0, 3e9, System.nanoTime() - start);
    }

    void theStoreGetsTheSameLinkBack() {
        for (String url : new String[]{"https://www.tiktok.com/@a/video/" + ID, "https://m.tiktok.com/h5/share/music/6800000000000000001.html", "https://vm.tiktok.com/ZMabcDEF1/"}) {
            TikTokLink l = TikTokLink.parse(url), again = TikTokLink.stored(l.key(), l.author, l.kind == TikTokLink.Kind.VIDEO ? null : l.url());
            eq(l, again);
            eq(l.url(), again.url());
        }
        eq(null, TikTokLink.stored("video:", null, null));
        eq(null, TikTokLink.stored("sound:5", null, null));
        eq(null, TikTokLink.stored("other:5", null, null));
    }
}
