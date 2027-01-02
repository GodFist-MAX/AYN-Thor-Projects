package dev.thorfiles.scan;

import dev.thorfiles.fs.Kind;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/** What people call their files, in the order in which the storage overview and the filters of the search show it. */
public enum Group {
    GAMES("Games", Kind.GAME, Kind.DISC),
    VIDEOS("Videos", Kind.VIDEO),
    PICTURES("Pictures", Kind.IMAGE),
    MUSIC("Music", Kind.AUDIO),
    DOCUMENTS("Documents", Kind.TEXT, Kind.PDF, Kind.DOCUMENT, Kind.SHEET, Kind.SLIDES, Kind.BOOK),
    ARCHIVES("Archives", Kind.ARCHIVE),
    APPS("Apps", Kind.APP),
    OTHER("Other files", Kind.CODE, Kind.FONT, Kind.DATABASE, Kind.OTHER, Kind.FOLDER);

    /** In a folder of games, these are games as well: zipped ones, and the many endings that only an emulator knows. */
    private static final Set<Kind> IN_GAMES = EnumSet.of(Kind.ARCHIVE, Kind.OTHER);
    private static final Set<String> FOLDERS = new HashSet<>(Arrays.asList(("rom roms romset romsets game games isos emulation emulators "
            + "arcade mame fbneo fba neogeo cps1 cps2 cps3 atomiswave naomi nes famicom fds snes sfc n64 gc gamecube wii wiiu switch gb gbc gba "
            + "nds ds 3ds n3ds virtualboy pokemini ps1 psx psone ps2 ps3 psp psvita vita xbox xbox360 megadrive genesis mastersystem gamegear "
            + "segacd megacd sega32x saturn dreamcast dc sg1000 atari2600 atari5200 atari7800 atarijaguar atarilynx lynx pcengine pcenginecd "
            + "tg16 turbografx16 pcfx ngp ngpc wonderswan wonderswancolor wswan colecovision intellivision vectrex amiga c64 msx msx2 "
            + "zxspectrum amstradcpc dos scummvm easyrpg doom pico8").split(" ")));
    private static final Group[] OF = new Group[Kind.values().length];

    static {
        for (Group g : values()) for (Kind k : g.kinds) OF[k.ordinal()] = g;
    }

    public final String label;
    private final Kind[] kinds;

    Group(String label, Kind... kinds) {
        this.label = label;
        this.kinds = kinds;
    }

    static Group of(Kind kind, boolean inGames) {
        return inGames && IN_GAMES.contains(kind) ? GAMES : OF[kind.ordinal()];
    }

    /** Whether people keep games in folders with this name. */
    static boolean isGames(String folder) {
        return folder.length() < 16 && FOLDERS.contains(Fold.of(folder).replace(" ", "").replace("-", "").replace("_", ""));
    }
}
