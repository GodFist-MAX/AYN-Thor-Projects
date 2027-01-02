package dev.thorfiles.apk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What decides which parts of an app fit a device. */
final class Device {
    /** The version of Android as a number: 33 is Android 13. */
    final int sdk;
    /** Such as "arm64-v8a", the best one first. */
    final List<String> processors;
    /** In dots per inch. */
    final int density;
    /** Such as "de-DE", the user's first one first. */
    final List<String> languages;
    /** Formats for textures that the graphics chip knows, in the words of app packages: "astc", "etc2". */
    final Set<String> textures;

    Device(int sdk, List<String> processors, int density, List<String> languages, Set<String> textures) {
        this.sdk = sdk;
        this.processors = Collections.unmodifiableList(new ArrayList<>(processors));
        this.density = density;
        this.languages = Collections.unmodifiableList(new ArrayList<>(languages));
        this.textures = Collections.unmodifiableSet(new HashSet<>(textures));
    }

    Config.Want want() {
        return new Config.Want(languages, density, sdk);
    }

    /** Android doesn't install apps that were made for a version before this one, because those got around its protection. */
    int oldestTarget() {
        return sdk >= 35 ? 24 : sdk == 34 ? 23 : 0;
    }

    /** Such as "Android 13". */
    static String android(int sdk) {
        String[] old = {"4.4", "4.4W", "5.0", "5.1", "6", "7.0", "7.1", "8.0", "8.1", "9", "10", "11", "12", "12L", "13"};
        if (sdk < 19) return "an old Android";
        if (sdk - 19 < old.length) return "Android " + old[sdk - 19];
        return sdk <= 40 ? "Android " + (sdk - 20) : sdk == Apk.UNFINISHED ? "a test version of Android" : "a newer Android (API level " + sdk + ")";
    }
}
