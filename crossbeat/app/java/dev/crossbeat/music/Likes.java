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
        if (i.isIdentified()) return i.artist;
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

    /** The day for the end of a row, unless the title has it. */
    static String end(TikTokItem i) {
        return i.isIdentified() && dated(i.lastDate()) ? day(i.lastDate(), "MMM") : "";
    }

    /** Whether the export said when. */
    private static boolean dated(long ms) {
        return ms > TikTokItem.NO_DATE;
    }

    /** 3 October, or 3 Oct 2025 for another year. */
    static String day(long ms) {
        return day(ms, "MMMM");
    }

    private static String day(long ms, String month) {
        return date(ms, "d" + (thisYear(ms) ? month : "MMMyyyy"));
    }

    private static boolean thisYear(long ms) {
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(ms);
        return then.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR);
    }

    private static String date(long ms, String form) {
        return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), form), ms).toString();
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
        String late = !dated(s.lastLikedAt) ? "" : days < 7 ? "this week" : days < 31 ? "this month" : "in " + date(s.lastLikedAt, "MMMMyyyy");
        if (late.isEmpty()) return often;
        return often.isEmpty() ? "Liked " + late : often + ", last " + late;
    }

    /** The same in a word or two, for the end of a row. */
    static String brief(Song s, long now) {
        if (s.likes > 1) return s.likes + " likes";
        if (!dated(s.lastLikedAt)) return "";
        long days = (now - s.lastLikedAt) / (24 * 60 * 60 * 1000L);
        return days < 7 ? "This week" : days < 31 ? "This month" : date(s.lastLikedAt, thisYear(s.lastLikedAt) ? "MMMM" : "MMMyyyy");
    }
}
