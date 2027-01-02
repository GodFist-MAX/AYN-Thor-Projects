package dev.thorfiles.ui;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What a skin wishes for. {@link Look} makes colors from it that can be read, whatever the wishes are. */
public final class Skin {
    /** Skins that come with the app. The one from Android's own colors is made by {@link #material}. */
    public static final List<Skin> ALL = Collections.unmodifiableList(Arrays.asList(
            new Skin("ink", "Ink", true)
                    .surfaces(0xFF0D1014, 0xFF141920, 0xFF1A212A, 0xFF10151B, 0xFF1C242E, 0xFF2A3542)
                    .inks(0xFFF2F5F9, 0xFFA3AFBE).panes(0xFF4FD3E6, 0xFFFFB454).signals(0xFF6FDC8C, 0xFFFFD166, 0xFFFF8080),
            new Skin("paper", "Paper", false)
                    .surfaces(0xFFF7F3EA, 0xFFEFE9DB, 0xFFFFFDF8, 0xFFFFFFFF, 0xFFFFFEFB, 0xFFE6DDCA)
                    .inks(0xFF1E1B16, 0xFF5B5447).panes(0xFF006B7A, 0xFF9A4B00).signals(0xFF1E7A3A, 0xFF7A5600, 0xFFB3261E),
            new Skin("black", "Black", true)
                    .surfaces(0xFF000000, 0xFF0B0B0D, 0xFF141417, 0xFF0A0A0C, 0xFF17171B, 0xFF2A2A31)
                    .inks(0xFFFFFFFF, 0xFFABABB8).panes(0xFF54D8EA, 0xFFFFB84D).signals(0xFF6FDC8C, 0xFFFFD166, 0xFFFF8080),
            new Skin("cartridge", "Cartridge", true)
                    .surfaces(0xFF1B1730, 0xFF231D3D, 0xFF2C254B, 0xFF17132A, 0xFF2F2852, 0xFF3D3468)
                    .inks(0xFFF5F1FF, 0xFFB9AEDB).panes(0xFF7CE0C3, 0xFFFF9EC4).signals(0xFF8CE08C, 0xFFFFD98A, 0xFFFF8A8A),
            new Skin("pocket", "Pocket", false)
                    .surfaces(0xFFDDE6C4, 0xFFCFDBB0, 0xFFE8EFD5, 0xFFF1F6E3, 0xFFEAF1D8, 0xFFBFCF9A)
                    .inks(0xFF0F2415, 0xFF3A5240).panes(0xFF1F5B2E, 0xFF7A2E55).signals(0xFF1F6B2E, 0xFF6B5200, 0xFF9C1F1F),
            new Skin("terminal", "Terminal", true).mono()
                    .surfaces(0xFF050A06, 0xFF0A120B, 0xFF0E1910, 0xFF070D08, 0xFF101D12, 0xFF1C3320)
                    .inks(0xFFC4F7CB, 0xFF86C793).panes(0xFF5CFF8F, 0xFFFFD75E).signals(0xFF5CFF8F, 0xFFFFD75E, 0xFFFF8A7A),
            new Skin("contrast", "High contrast, dark", true).strict()
                    .surfaces(0xFF000000, 0xFF000000, 0xFF0A0A0A, 0xFF000000, 0xFF0A0A0A, 0xFF2B2B2B)
                    .inks(0xFFFFFFFF, 0xFFE6E6E6).panes(0xFF00E5FF, 0xFFFFD600).signals(0xFF7CFF9B, 0xFFFFE14D, 0xFFFF9C9C),
            new Skin("contrast-day", "High contrast, light", false).strict()
                    .surfaces(0xFFFFFFFF, 0xFFFFFFFF, 0xFFFAFAFA, 0xFFFFFFFF, 0xFFFAFAFA, 0xFFDADADA)
                    .inks(0xFF000000, 0xFF262626).panes(0xFF003F4A, 0xFF5A2A00).signals(0xFF00461A, 0xFF4A3600, 0xFF7A0000)));

    public static final String MATERIAL = "material";

    public final String id, name;
    public final boolean night;
    boolean mono, strict;
    int ground, bar, card, field, menu, press;
    int text, dim, a, b, good, warn, bad;

    private Skin(String id, String name, boolean night) {
        this.id = id;
        this.name = name;
        this.night = night;
    }

    private Skin mono() {
        mono = true;
        return this;
    }

    private Skin strict() {
        strict = true;
        return this;
    }

    private Skin surfaces(int ground, int bar, int card, int field, int menu, int press) {
        this.ground = ground;
        this.bar = bar;
        this.card = card;
        this.field = field;
        this.menu = menu;
        this.press = press;
        return this;
    }

    private Skin inks(int text, int dim) {
        this.text = text;
        this.dim = dim;
        return this;
    }

    private Skin panes(int a, int b) {
        this.a = a;
        this.b = b;
        return this;
    }

    private Skin signals(int good, int warn, int bad) {
        this.good = good;
        this.warn = warn;
        this.bad = bad;
        return this;
    }

    /** The skin with this id, or null. */
    public static Skin byId(String id) {
        for (Skin s : ALL) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }

    /**
     * A skin from Android's own colors: the tones of its gray, and of its first and third color, each from light to dark.
     * They come from the user's wallpaper, so they can be anything.
     */
    public static Skin material(boolean night, int gray50, int gray100, int gray800, int gray900, int gray200, int gray700,
            int first200, int first600, int third200, int third600) {
        Skin s = new Skin(MATERIAL, "Android's colors", night);
        if (night) {
            int ground = Colors.mix(gray900, 0xFF000000, 0.3);
            s.surfaces(ground, Colors.mix(ground, gray800, 0.35), Colors.mix(ground, gray800, 0.65), Colors.mix(ground, 0xFF000000, 0.25),
                    Colors.mix(ground, gray800, 0.8), Colors.mix(gray800, gray700, 0.5));
            s.inks(gray50, gray200).panes(first200, third200).signals(0xFF6FDC8C, 0xFFFFD166, 0xFFFF8080);
        } else {
            s.surfaces(gray50, gray100, Colors.mix(gray50, 0xFFFFFFFF, 0.7), 0xFFFFFFFF, Colors.mix(gray50, 0xFFFFFFFF, 0.8), Colors.mix(gray100, gray200, 0.7));
            s.inks(gray900, gray700).panes(first600, third600).signals(0xFF1E7A3A, 0xFF7A5600, 0xFFB3261E);
        }
        return s;
    }
}
