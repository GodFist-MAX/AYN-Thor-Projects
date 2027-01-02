package dev.thorfiles.view;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** What the addresses in a page lead to, if pictures can only come from the page itself and from files next to it. */
abstract class Near implements Html.Addresses {
    private static final int MOST = 100 << 20;
    /** The pictures that are written into the page. */
    final Map<String, byte[]> written;
    private final Map<String, String> names = new HashMap<>();
    private long all;

    Near() {
        this(new HashMap<>());
    }

    /** written: pictures of other pages of the same book, which keep their names. */
    Near(Map<String, byte[]> written) {
        this.written = written;
    }

    /** The name of a picture next to the page; null if it isn't there or may not be read. */
    abstract String file(String address);

    @Override
    public String picture(String address) {
        if (!address.regionMatches(true, 0, "data:", 0, 5)) return file(address);
        String known = names.get(address);
        if (known != null) return known;
        int comma = address.indexOf(',');
        if (comma < 0 || !address.regionMatches(true, 5, "image/", 0, 6)) return null;
        byte[] b;
        try {
            String data = address.substring(comma + 1);
            b = address.substring(0, comma).toLowerCase(Locale.ROOT).contains(";base64") ? Base64.getMimeDecoder().decode(Parts.decoded(data)) : Parts.decoded(data).getBytes(StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        all += b.length;
        if (all > MOST) return null;
        String name = "written-" + written.size();
        written.put(name, b);
        names.put(address, name);
        return name;
    }

    @Override
    public String link(String address) {
        return address.startsWith("#") || Parts.follows(address) ? address : null;
    }

    @Override
    public String sheet(String address) throws IOException {
        return null;
    }
}
