package dev.thorfiles.archive;

import dev.thorfiles.fs.FilePath;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Which files are archives, by their names. What a file really is shows in its first bytes. */
public final class Formats {
    private static final Set<String> ARCHIVES = new HashSet<>(Arrays.asList("zip", "zipx", "jar", "aar", "aab", "war", "cbz", "xpi", "whl", "ipa",
            "tar", "gz", "tgz", "xz", "txz", "bz2", "tbz", "tbz2", "tb2", "lzma", "tlz", "7z", "cb7", "cbt"));
    /** Packages of apps. They are archives as well, but a tap on one shows the app. */
    private static final Set<String> PACKAGES = new HashSet<>(Arrays.asList("apk", "apks", "xapk", "apkm"));
    /** Documents that are zips inside. */
    private static final Set<String> DOCUMENTS = new HashSet<>(Arrays.asList("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "kmz"));

    private Formats() {
    }

    /** Whether a tap on a file with this name should look inside it. */
    public static boolean looksLikeArchive(String name) {
        return ARCHIVES.contains(FilePath.ending(name));
    }

    /** Whether a file with this name is an archive, or a part of a split file. */
    public static boolean opens(String name) {
        if (looksLikeArchive(name)) return true;
        String whole = Parts.whole(name);
        return whole != null && (looksLikeArchive(whole) || isPackage(whole) || FilePath.ending(name).equals("001"));
    }

    /** Whether a file that begins with these bytes is an archive, whatever its name says. */
    static boolean fits(byte[] head) {
        return Zip.fits(head) || SevenZip.fits(head) || Gunzip.fits(head) || Bunzip.fits(head) || Xz.fits(head) || Tar.fits(head);
    }

    /** What a folder for everything in it is called: "photos" for "photos.tar.gz" and "photos.zip.001". */
    public static String stem(String name) {
        String whole = Parts.whole(name);
        return FilePath.stem(whole != null && opens(name) ? whole : name);
    }

    public static boolean isPackage(String name) {
        return PACKAGES.contains(FilePath.ending(name));
    }

    /** Whether it is worth offering to look inside, though a tap does something else. */
    public static boolean canLookInside(String name) {
        return opens(name) || isPackage(name) || DOCUMENTS.contains(FilePath.ending(name));
    }
}
