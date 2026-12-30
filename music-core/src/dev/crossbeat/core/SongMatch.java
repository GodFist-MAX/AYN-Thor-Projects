package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Finds the official video for a song among search results. */
final class SongMatch {
    /** A generated channel with an artist's releases. */
    private static final Pattern TOPIC = Pattern.compile("\\s+-\\s+Topic$");
    private static final Pattern VEVO = Pattern.compile("\\s*VEVO$");
    /** What artists add to their name for a channel. */
    private static final Pattern CHANNEL = Pattern.compile("(?: (?:official|music|channel|tv|band|youtube))+$");
    /** Words that stand alone in many titles, so a channel with such a name isn't an artist because of it. */
    private static final List<String> NO_NAMES = Arrays.asList("", "music", "official", "lyrics", "lyric video", "audio", "video", "songs", "mv");
    private static final Pattern BRACKET = Pattern.compile("[(\\[]");
    private static final Pattern BETWEEN_PARTS = Pattern.compile("\\s+[\\-\u2013\u2014|~]+\\s+|:\\s+");
    private static final Pattern BETWEEN_ARTISTS = Pattern.compile("(?i)\\s*[,;/+&\u00d7]\\s*|\\s+(?:x|vs\\.?|and|with|feat\\.?|ft\\.?|featuring)\\s+");

    /** With one of these it's someone else's recording, or not the song at all. */
    private static final String[] NOT_IT = {"cover", "covers", "covered", "karaoke", "instrumental", "reaction", "reacts", "reacting",
            "tutorial", "lesson", "how to play", "tribute", "parody", "teaser", "trailer", "snippet", "ringtone", "playthrough",
            "piano version", "music box", "8 bit", "1 hour", "10 hours", "10 hour", "1h", "10h",
            "\u30ab\u30d0\u30fc", "\u30ab\u30e9\u30aa\u30b1", "\u6b4c\u3063\u3066\u307f\u305f", "\u5f3e\u3044\u3066\u307f\u305f",
            "\ucee4\ubc84", "\ub178\ub798\ubc29", "\u7ffb\u5531", "\u4f34\u594f"};
    /** With one of these it's another version, for when there's nothing better. */
    private static final String[] OTHER = {"live", "remix", "remixed", "acoustic", "unplugged", "sped up", "speed up", "slowed", "nightcore",
            "8d", "bass boosted", "mashup", "loop", "looped", "extended", "demo", "concert", "reverb", "dance practice", "choreography"};

    private static final long LONG = 15 * 60_000, SHORT = 45_000;

    private SongMatch() {
    }

    /**
     * Whether a video comes from the artist, as far as names tell: from a Topic or VEVO channel, or from one that is
     * called like an artist in the video's title.
     *
     * @param licensed the video belongs to one of YouTube's partners. Then the query may name the artist as well.
     */
    static boolean official(String channel, String title, String query, boolean licensed) {
        if (TOPIC.matcher(channel).find() || VEVO.matcher(channel).find()) return true;
        String name = channelName(channel);
        if (NO_NAMES.contains(name)) return false;
        for (String part : BETWEEN_PARTS.split(title)) if (isOneOf(name, artists(part))) return true;
        return licensed && has(Words.plain(query), name);
    }

    /** The channel's name as an artist to show: a generated channel is called "Artist - Topic". */
    static String artist(String channel) {
        return TOPIC.matcher(channel).replaceFirst("");
    }

    /** The video that fits best, or null when none has this title and artist. */
    static YouTubeVideo best(List<YouTubeVideo> videos, String title, String artist) {
        YouTubeVideo best = null;
        int most = Integer.MIN_VALUE;
        for (int i = 0; i < videos.size(); i++) {
            YouTubeVideo v = videos.get(i);
            if (!isSong(v, title, artist)) continue;
            int score = score(v, title, artist) - i;
            if (score <= most) continue;
            most = score;
            best = v;
        }
        return best;
    }

    private static boolean isSong(YouTubeVideo v, String title, String artist) {
        String text = Words.plain(v.track.title), name = channelName(v.channel);
        if (!hasTitle(text, title) || hasNew(NOT_IT, text + " " + name, title, artist)) return false;
        List<String> artists = artists(artist);
        if (artists.isEmpty() || isOneOf(name, artists)) return true;
        for (String a : artists) if (has(text, a) || has(name, a)) return true;
        return false;
    }

    /** The title as it is, or what's before its brackets and then every other word somewhere, as in "Song (Remix)". */
    private static boolean hasTitle(String text, String title) {
        String plain = Song.plainTitle(title);
        if (has(text, plain)) return true;
        String before = BRACKET.split(title, 2)[0];
        if (before.equals(title) || !has(text, Words.plain(before))) return false;
        for (String word : plain.split(" ")) if (!has(text, word)) return false;
        return true;
    }

    private static int score(YouTubeVideo v, String title, String artist) {
        String text = Words.plain(v.track.title);
        boolean own = isOneOf(channelName(v.channel), artists(artist)), topic = TOPIC.matcher(v.channel).find();
        int score = !own ? topic ? 15 : 0 : topic ? 60 : VEVO.matcher(v.channel).find() ? 55 : 50;
        if (v.licensed) score += 10;
        if (Words.contains(text, "official")) score += 10;
        // The app's own player can't show it.
        if (!v.embeddable) score -= 15;
        if (hasNew(OTHER, text, title, artist)) score -= 40;
        long ms = v.track.durationMs;
        if (ms > LONG) score -= 40;
        // A clip isn't the song, no matter whose it is.
        if (ms > 0 && ms < SHORT) score -= 80;
        return score;
    }

    /** Whether one of the words is there that the song itself doesn't have. */
    private static boolean hasNew(String[] words, String text, String title, String artist) {
        String wanted = Words.plain(title + " " + artist);
        for (String w : words) if (has(text, w) && !has(wanted, w)) return true;
        return false;
    }

    /** Whole words, but anywhere in scripts that put no spaces between them. */
    private static boolean has(String text, String words) {
        return Words.contains(text, words) || !words.isEmpty() && words.charAt(0) >= '\u0e00' && joined(text).contains(joined(words));
    }

    /** The artist's name in a channel's name, in its plain form. */
    private static String channelName(String channel) {
        String name = Song.plainArtist(VEVO.matcher(TOPIC.matcher(channel).replaceFirst("")).replaceFirst(""));
        return CHANNEL.matcher(name).replaceFirst("");
    }

    /** The artists in a text such as "One &amp; Two feat. Three", in their plain form: all together, then each. */
    private static List<String> artists(String text) {
        List<String> out = new ArrayList<>();
        String all = Song.plainArtist(text);
        if (!all.isEmpty()) out.add(all);
        for (String part : BETWEEN_ARTISTS.split(text)) {
            String a = Song.plainArtist(part);
            if (a.length() > 1 && !out.contains(a)) out.add(a);
        }
        return out;
    }

    /** Compares without spaces, which VEVO channels leave out. Then a "The" is still part of the channel's name. */
    private static boolean isOneOf(String name, List<String> artists) {
        String channel = joined(name);
        for (String a : artists) if (channel.equals(joined(a)) || channel.equals("the" + joined(a))) return true;
        return false;
    }

    private static String joined(String plain) {
        return plain.replace(" ", "");
    }
}
