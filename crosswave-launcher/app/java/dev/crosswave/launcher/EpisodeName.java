package dev.crosswave.launcher;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The show, season and episode in a downloaded file's name: fansub ("[Group] Show E05 [1080p]",
 * "[Group] Show S2 - 05 (1080p)"), scene ("Show.Name.S01E05.Title.1080p.WEB-DL-GRP") and library
 * ("Show (2000) - S01E05 - Title [WEBDL-1080p]") styles. Names without a clear episode number (movies,
 * game clips) give null, so they're left where they are. Plain Java, so it can be tested off the device.
 */
final class EpisodeName {
    final String show;
    /** 0 when the name has none. */
    final int year;
    final int season, episode, lastEpisode;
    /** The episode's own title when the name carries one, else "". */
    final String title;

    private EpisodeName(String show, int year, int season, int episode, int lastEpisode, String title) {
        this.show = show;
        this.year = year;
        this.season = season;
        this.episode = episode;
        this.lastEpisode = lastEpisode;
        this.title = title;
    }

    /** Like "S01E05", or "S01E05-E06" for a double episode. */
    String code() {
        String c = String.format(Locale.ROOT, "S%02dE%s", season, pad(episode));
        return lastEpisode > episode ? c + "-E" + pad(lastEpisode) : c;
    }

    private static String pad(int n) {
        return String.format(Locale.ROOT, n >= 100 ? "%03d" : "%02d", n);
    }

    private static final String TAGS = "2160p|1080p|720p|576p|480p|4k|uhd|x26[45]|h\\.?26[45]|hevc|avc|blu-?ray|bdrip|brrip|web-?dl|web-?rip|webdl|web|hdtv|dvdrip|remux|10bit|8bit|aac|flac|opus|e?ac-?3|dts|ddp\\d?|atmos|proper|repack|multi|dual[ .-]?audio|uncensored";
    private static final Pattern LEADING_TAG = Pattern.compile("^\\s*[\\[【(][^\\]】)]*[\\]】)]\\s*");
    private static final Pattern TRAILING_TAG = Pattern.compile("\\s*([\\[({【])([^\\])}】]*)[\\])}】]\\s*$");
    private static final Pattern RELEASE_WORD = Pattern.compile("(?i)\\b(" + TAGS + ")\\b");
    private static final Pattern CRC = Pattern.compile("[0-9A-Fa-f]{8}");
    /** A bracket holding release details, and everything after it. */
    private static final Pattern TAG_TAIL = Pattern.compile("\\s*[\\[({][^\\])}]*\\b(" + TAGS + ")\\b[^\\])}]*[\\])}].*$", Pattern.CASE_INSENSITIVE);
    /** Release words in a scene name, and everything after them. */
    private static final Pattern TAG_WORDS = Pattern.compile("(^|\\s)(" + TAGS + ")\\b.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR_ONLY = Pattern.compile("(19|20)\\d\\d");

    private static final Pattern SXXEYY = Pattern.compile("(?i)(?<![a-z0-9])S(\\d{1,2})[ ._-]?E(\\d{1,4})(?:v\\d)?(?:[ ._-]?(?:-E?|E)(\\d{1,4}))?(?![a-z0-9])");
    private static final Pattern NXNN = Pattern.compile("(?i)(?<![a-z0-9])(\\d{1,2})x(\\d{2,3})(?![a-z0-9])");
    private static final Pattern SEASON_EPISODE = Pattern.compile("(?i)(?<![a-z0-9])season[ ._-]?(\\d{1,2})[ ._-]*(?:episode|ep)[ ._-]?(\\d{1,4})(?![a-z0-9])");
    /** Fansub style: "Show - 05", "Show - 05v2". The last such dash wins, since show names can have dashes too. */
    private static final Pattern DASH_NUMBER = Pattern.compile("\\s[-–—]\\s(\\d{1,4})(?:v\\d)?(?=\\s|$)");
    private static final Pattern EP_WORD = Pattern.compile("(?i)(?:^|\\s)(?:e|ep|eps|episode|#)[ .]?(\\d{1,4})(?:v\\d)?(?=\\s|$)");
    /** A season named at the end of the show part: "Show S2", "Show Season 2", "Show 2nd Season". */
    private static final Pattern SHOW_SEASON = Pattern.compile("(?i)\\s+(?:s(\\d{1,2})|season\\s?(\\d{1,2})|(\\d{1,2})(?:st|nd|rd|th)\\s+season)$");
    private static final Pattern SHOW_YEAR = Pattern.compile("\\s*[(\\[]?((?:19|20)\\d\\d)[)\\]]?$");
    private static final Pattern EDGE_SEPARATORS = Pattern.compile("^[\\s\\-–—:·._~|,]+|[\\s\\-–—:·._~|,]+$");

    static EpisodeName parse(String fileName) {
        if (fileName == null) return null;
        String s = fileName.trim();
        int dot = s.lastIndexOf('.');
        if (dot > 0 && s.length() - dot <= 5 && s.substring(dot + 1).matches("[A-Za-z0-9]+")) s = s.substring(0, dot);
        boolean scene = !s.contains(" ") && (s.contains(".") || s.contains("_"));
        s = scene ? s.replaceAll("[._]+", " ") : s.replace('_', ' ');

        Matcher m;
        while ((m = LEADING_TAG.matcher(s)).find() && m.end() < s.length()) s = s.substring(m.end());
        // Square brackets at the end are release tags; parentheses can be part of a title ("Rebirth (1)"),
        // so those go only when they hold release details, a checksum or a year.
        int year = 0;
        while ((m = TRAILING_TAG.matcher(s)).find() && m.start() > 0) {
            String inside = m.group(2).trim();
            boolean isYear = YEAR_ONLY.matcher(inside).matches();
            if (m.group(1).equals("(") && !isYear && !CRC.matcher(inside).matches() && !RELEASE_WORD.matcher(inside).find()) break;
            if (isYear) year = Integer.parseInt(inside);
            s = s.substring(0, m.start());
        }
        s = s.replaceAll("\\s+", " ").trim();

        int season = -1, episode, last = 0, start, end;
        boolean titled;
        if ((m = SXXEYY.matcher(s)).find()) {
            season = Integer.parseInt(m.group(1));
            episode = Integer.parseInt(m.group(2));
            if (m.group(3) != null) last = Integer.parseInt(m.group(3));
            titled = true;
        } else if ((m = NXNN.matcher(s)).find()) {
            season = Integer.parseInt(m.group(1));
            episode = Integer.parseInt(m.group(2));
            titled = true;
        } else if ((m = SEASON_EPISODE.matcher(s)).find()) {
            season = Integer.parseInt(m.group(1));
            episode = Integer.parseInt(m.group(2));
            titled = true;
        } else {
            Matcher d = DASH_NUMBER.matcher(s);
            int at = -1;
            while (d.find()) at = d.start();
            if (at >= 0) {
                m = DASH_NUMBER.matcher(s);
                m.find(at);
            } else {
                m = EP_WORD.matcher(s);
                if (!m.find()) return null;
            }
            episode = Integer.parseInt(m.group(1));
            titled = false;
        }
        start = m.start();
        end = m.end();

        String show = s.substring(0, start).trim();
        Matcher ss = SHOW_SEASON.matcher(show);
        if (ss.find()) {
            String n = ss.group(1) != null ? ss.group(1) : ss.group(2) != null ? ss.group(2) : ss.group(3);
            if (season < 0) season = Integer.parseInt(n);
            show = show.substring(0, ss.start());
        }
        show = EDGE_SEPARATORS.matcher(show).replaceAll("");
        Matcher sy = SHOW_YEAR.matcher(show);
        if (sy.find() && sy.start() > 0) {
            year = Integer.parseInt(sy.group(1));
            show = show.substring(0, sy.start());
        }
        show = EDGE_SEPARATORS.matcher(show).replaceAll("").replaceAll("\\s+", " ");
        if (show.isEmpty() || show.matches("[\\d\\s]+")) return null;
        if (scene || show.equals(show.toLowerCase(Locale.ROOT))) show = titleCase(show);

        if (season < 0) season = 1;
        if (episode < 1 || episode > 3000 || season > 99) return null;
        // "Show - 2019" is a year, not episode 2019.
        if (!titled && YEAR_ONLY.matcher(String.valueOf(episode)).matches()) return null;
        if (last <= episode) last = episode;

        String title = "";
        if (titled) {
            String t = s.substring(end);
            t = TAG_TAIL.matcher(t).replaceAll("");
            if (scene) t = TAG_WORDS.matcher(t).replaceAll("");
            t = t.replaceAll("\\s-[A-Za-z0-9]+$", "");
            t = EDGE_SEPARATORS.matcher(t).replaceAll("").replaceAll("\\s+", " ");
            if (scene) t = titleCase(t);
            title = t;
        }
        return new EpisodeName(show, year, season, episode, last, title);
    }

    private static String titleCase(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean up = true;
        for (char ch : s.toCharArray()) {
            b.append(up ? Character.toUpperCase(ch) : ch);
            up = ch == ' ';
        }
        return b.toString();
    }

    /** For comparing show names: lowercase letters and digits only, "&" as "and", no leading "the". */
    static String norm(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replace("&", " and ")
                .replaceAll("[^a-z0-9]+", " ").trim();
        return n.startsWith("the ") ? n.substring(4) : n;
    }
}
