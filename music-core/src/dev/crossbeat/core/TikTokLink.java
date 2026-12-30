package dev.crossbeat.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A link to one TikTok video, photo post, or sound. Only the link's text is read; nothing is ever requested from
 * TikTok. That's why a short link stays under its own code: which video it leads to isn't in its text.
 */
public final class TikTokLink {
    public enum Kind {
        /** A video or photo post. */
        VIDEO,
        SOUND,
        /** A short link from the share menu. What it leads to can't be told without opening it. */
        SHORT
    }

    private static final int MAX_LINK = 2048, MAX_SHARED = 20_000;
    private static final Pattern URL = Pattern.compile("(?i)(?:https?://)?"
            + "((?:[a-z0-9-]{1,63}+\\.){0,4}(?:tiktok\\.com|tiktokv\\.(?:com|us|eu)))(?::(?:80|443))?(/[^\\s\"'<>\\\\]*+)");
    private static final Pattern VIDEO = Pattern.compile("(?i)((?:/[^/?#]{0,80}){0,3})"
            + "/(?:video|photo|item|v|embed|embed/v\\d|player/v\\d)/(\\d{5,20})(?:\\.html)?/?(?:[?#&].*)?");
    private static final Pattern SOUND = Pattern.compile("(?i)((?:/[^/?#]{0,80}){0,3}/music/(?:[^/?#]{0,300}-)?(\\d{5,20})(?:\\.html)?/?)(?:[?#&].*)?");
    private static final Pattern SHORT_CODE = Pattern.compile("/(?:t/)?([A-Za-z0-9_-]{4,32})/?(?:[?#].*)?");
    private static final Pattern AUTHOR = Pattern.compile("(?i)/@([a-z0-9._]{1,64})");
    private static final Pattern TAIL = Pattern.compile("[.,;:!)\\]}]+$");

    public final Kind kind;
    /** A video's or sound's ID in digits, or a short link's code. */
    public final String id;
    /** The {@code @name} in a shared video link, without the @, or null. */
    public final String author;
    private final String address;

    private TikTokLink(Kind kind, String id, String author, String address) {
        this.kind = kind;
        this.id = id;
        this.author = author;
        this.address = address;
    }

    /** A link from the store by its {@link #key}. Only sounds and short links have an address of their own there. */
    static TikTokLink stored(String key, String author, String url) {
        for (Kind k : Kind.values()) {
            String start = k.name().toLowerCase(Locale.ROOT) + ":";
            if (!key.startsWith(start) || key.length() == start.length()) continue;
            if (k != Kind.VIDEO && url == null) return null;
            return new TikTokLink(k, key.substring(start.length()), author, k == Kind.VIDEO ? null : url);
        }
        return null;
    }

    /** The link in this address, or null when it isn't one to a TikTok video or sound. */
    public static TikTokLink parse(String url) {
        if (url == null || url.length() > MAX_LINK) return null;
        Matcher m = URL.matcher(url.trim());
        return m.matches() ? of(m.group(1), m.group(2)) : null;
    }

    /** The first link to a TikTok video or sound in shared text, or null when there is none. */
    public static TikTokLink find(String text) {
        Matcher m = matcher(text);
        while (m.find()) {
            TikTokLink link = found(text, m);
            if (link != null) return link;
        }
        return null;
    }

    /** The text without the links that {@link #find} would find. */
    static String without(String text) {
        Matcher m = matcher(text);
        StringBuilder rest = new StringBuilder();
        int from = 0;
        while (m.find()) {
            if (found(text, m) == null) continue;
            rest.append(text, from, m.start()).append(' ');
            from = m.end();
        }
        return rest.append(text, from, text.length()).toString();
    }

    private static Matcher matcher(String text) {
        return URL.matcher(text == null ? "" : text.length() > MAX_SHARED ? text.substring(0, MAX_SHARED) : text);
    }

    private static TikTokLink found(String text, Matcher m) {
        // Not the tail of another address, such as nottiktok.com or example.com/www.tiktok.com.
        char before = m.start() == 0 ? ' ' : text.charAt(m.start() - 1);
        if (Character.isLetterOrDigit(before) || "._-@/:=&%".indexOf(before) >= 0) return null;
        if (m.end() - m.start() > MAX_LINK) return null;
        return of(m.group(1), TAIL.matcher(m.group(2)).replaceFirst(""));
    }

    private static TikTokLink of(String host, String path) {
        host = host.toLowerCase(Locale.ROOT);
        Matcher m = VIDEO.matcher(path);
        if (m.matches()) {
            Matcher author = AUTHOR.matcher(m.group(1));
            return new TikTokLink(Kind.VIDEO, m.group(2), author.matches() ? author.group(1) : null, null);
        }
        m = SOUND.matcher(path);
        if (m.matches()) return new TikTokLink(Kind.SOUND, m.group(2), null, "https://" + host + m.group(1));
        boolean shortHost = host.equals("vm.tiktok.com") || host.equals("vt.tiktok.com");
        m = SHORT_CODE.matcher(path);
        if (!m.matches() || !shortHost && !path.startsWith("/t/")) return null;
        return new TikTokLink(Kind.SHORT, m.group(1), null, "https://" + host + (shortHost ? "/" : "/t/") + m.group(1) + "/");
    }

    /** {@code video:<id>}, {@code sound:<id>}, or {@code short:<code>}: the same for every way to write the link. */
    public String key() {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + id;
    }

    /** The address to open in TikTok or a browser, without the tracking that shared links carry. */
    public String url() {
        if (address != null) return address;
        return author != null ? "https://www.tiktok.com/@" + author + "/video/" + id : "https://www.tiktokv.com/share/video/" + id + "/";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TikTokLink && key().equals(((TikTokLink) other).key());
    }

    @Override
    public int hashCode() {
        return key().hashCode();
    }

    @Override
    public String toString() {
        return url();
    }
}
