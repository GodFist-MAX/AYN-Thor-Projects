package dev.thorfiles.fs;

import java.util.HashMap;
import java.util.Map;

/** What a file is for, as its name says. What is really in it can differ, so viewers look at the first bytes as well. */
public enum Kind {
    FOLDER(""),
    IMAGE("jpg jpeg jpe jfif png apng gif webp bmp heic heif avif svg ico tif tiff psd xcf dng raw cr2 cr3 nef arw orf rw2 tga"),
    VIDEO("mp4 m4v mkv webm avi mov 3gp 3g2 m2ts mts mpg mpeg wmv flv f4v ogv vob divx"),
    AUDIO("mp3 flac ogg oga opus m4a m4b aac wav wma aif aiff mid midi amr ape mka wv tta xm mod it s3m nsf spc vgm"),
    TEXT("txt text log md markdown mdown rst adoc org nfo diz srt vtt ass ssa lrc readme"),
    CODE("java kt kts js mjs cjs jsx ts tsx json json5 jsonl xml html htm xhtml css scss sass less c h cc cpp cxx hpp hh m mm cs go rs "
            + "py pyw rb php pl pm lua swift dart scala groovy gradle sh bash zsh fish bat cmd ps1 sql yml yaml toml ini cfg conf "
            + "properties env plist cmake mk make patch diff tex vue svelte glsl vert frag asm s r jl ex exs erl hs clj lisp vb pas "
            + "csproj sln reg desktop service gitignore"),
    PDF("pdf"),
    DOCUMENT("doc docx dot dotx odt ott rtf pages wpd"),
    SHEET("xls xlsx xlsm ods csv tsv numbers"),
    SLIDES("ppt pptx pps ppsx odp key"),
    BOOK("epub mobi azw azw3 fb2 djvu djv cbz cbr cb7 cbt"),
    ARCHIVE("zip tar gz tgz xz txz bz2 tbz tbz2 7z rar zst tzst lz4 lz lzma z cab arj lha lzh cpio jar war ar deb rpm"),
    APP("apk apks xapk apkm aab"),
    GAME("nes fds sfc smc gb gbc gba nds dsi 3ds cia cci z64 n64 v64 gcm wad xci nsp nsz pce sms gg sg gen smd 32x ngp ngc ws wsc vb a26 a78 "
            + "lnx col int pbp sav srm state obb ips bps ups xdelta"),
    DISC("iso img cue chd cso ciso rvz wbfs wia gcz gdi cdi mds mdf nrg toast dmg vhd vhdx vmdk qcow2"),
    FONT("ttf otf ttc woff woff2"),
    DATABASE("db sqlite sqlite3 db3 mdb accdb"),
    OTHER("");

    private static final Map<String, Kind> BY_ENDING = new HashMap<>();
    /** A .ts file is a TypeScript text or a video stream. No text gets this big. */
    private static final long BIG_TEXT = 4_000_000;

    static {
        for (Kind k : values()) {
            for (String e : k.endings.split(" ")) {
                if (!e.isEmpty()) BY_ENDING.put(e, k);
            }
        }
    }

    private final String endings;

    Kind(String endings) {
        this.endings = endings;
    }

    public static Kind of(FileItem item) {
        if (item.folder) return FOLDER;
        Kind k = of(item.name);
        return k == CODE && item.size > BIG_TEXT && FilePath.ending(item.name).equals("ts") ? VIDEO : k;
    }

    public static Kind of(String name) {
        String e = FilePath.ending(name);
        Kind k = BY_ENDING.get(e);
        if (k != null) return k;
        // Pieces of a split archive: photos.zip.001, photos.z01, photos.r00.
        if (e.matches("[0-9]{3}|[zr][0-9]{2,3}")) return ARCHIVE;
        return OTHER;
    }
}
