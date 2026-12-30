package dev.crossbeat.music;

import android.text.format.DateFormat;

import dev.crossbeat.core.Category;
import dev.crossbeat.core.Song;
import dev.crossbeat.core.TikTokItem;
import dev.crossbeat.core.TikTokLink;

import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** How TikTok likes are named on screen. An export only has dates and links, so those have to tell them apart. */
final class Likes {
    private Likes() {}

    static String title(TikTokItem i) {
        if (i.isIdentified()) return i.title;
        String what;
        switch (i.link.kind) {
            case SOUND: what = "Favorite sound"; break;
            case SHORT: what = "Shared link"; break;
            default: what = i.link.author != null ? "Video by @" + i.link.author : "Video";
        }
        return dated(i.lastDate()) ? what + " from " + day(i.lastDate()) : what;
    }

    static String sub(TikTokItem i) {
        if (i.isIdentified()) return Texts.join(i.artist, when(i));
        String said = i.caption.isEmpty() ? hashtags(i) : i.caption;
        if (!said.isEmpty()) return said;
        return dated(i.lastDate()) ? when(i) : Texts.join(when(i), "No. " + i.link.id);
    }

    static String hashtags(TikTokItem i) {
        StringBuilder b = new StringBuilder();
        for (String h : i.hashtags) b.append(b.length() == 0 ? "#" : " #").append(h);
        return b.toString();
    }

    /** Liked, saved, or shared, and when. */
    static String when(TikTokItem i) {
        long last = i.lastDate();
        String did = last == i.likedAt ? "Liked" : last == i.favoritedAt ? "Saved" : "Shared";
        if (!dated(last)) return did;
        return i.isIdentified() ? did + " " + day(last) : did + " at " + DateFormat.getTimeFormat(App.get).format(new Date(last));
    }

    /** Whether the export said when. */
    private static boolean dated(long ms) {
        return ms > TikTokItem.NO_DATE;
    }

    /** 3 May, or 3 May 2025 for another year. */
    static String day(long ms) {
        Calendar then = Calendar.getInstance(), now = Calendar.getInstance();
        then.setTimeInMillis(ms);
        String form = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) ? "dMMMM" : "dMMMyyyy";
        return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), form), then).toString();
    }

    static int icon(TikTokItem i) {
        switch (i.link.kind) {
            case SOUND: return R.drawable.ic_song;
            case SHORT: return R.drawable.ic_open;
            default: return R.drawable.ic_video;
        }
    }

    static int icon(Category c) {
        switch (c) {
            case SONG: return R.drawable.ic_song;
            case DANCE: return R.drawable.ic_dance;
            case AI_DANCE: return R.drawable.ic_spark;
            case OTHER: return R.drawable.ic_video;
            default: return 0;
        }
    }

    static String name(Category c) {
        switch (c) {
            case SONG: return "Song";
            case DANCE: return "Dance";
            case AI_DANCE: return "AI dance";
            case OTHER: return "Other";
            default: return null;
        }
    }

    /** Why the radio picked a song. */
    static String why(Song s, long now) {
        long days = (now - s.lastLikedAt) / (24 * 60 * 60 * 1000L);
        String often = s.likes > 1 ? "Liked " + s.likes + " times" : "";
        String late = !dated(s.lastLikedAt) ? "" : days < 7 ? "this week" : days < 31 ? "this month" : "in " + month(s.lastLikedAt);
        if (late.isEmpty()) return often;
        return often.isEmpty() ? "Liked " + late : often + ", last " + late;
    }

    private static String month(long ms) {
        return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMMyyyy"), ms).toString();
    }
}
