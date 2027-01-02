package dev.thorfiles.apk;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;

/**
 * All permissions that Android gives or offers to an app. Those are more than its manifest names: some permissions were divided
 * later, and apps from before that get the new ones with the old one.
 */
final class Wants {
    private static final String FIRST = "android.permission.";
    private static final File LIST = new File("/system/etc/permissions/platform.xml");
    private static final int ALWAYS = Apk.UNFINISHED + 1;
    /** What Android 13 has in its list. */
    private static final String[][] USUAL = {
            {"ACCESS_FINE_LOCATION", "", "ACCESS_COARSE_LOCATION"}, {"WRITE_EXTERNAL_STORAGE", "", "READ_EXTERNAL_STORAGE"}, {"READ_CONTACTS", "16", "READ_CALL_LOG"}, {"WRITE_CONTACTS", "16", "WRITE_CALL_LOG"},
            {"ACCESS_FINE_LOCATION", "29", "ACCESS_BACKGROUND_LOCATION"}, {"ACCESS_COARSE_LOCATION", "29", "ACCESS_BACKGROUND_LOCATION"}, {"READ_EXTERNAL_STORAGE", "29", "ACCESS_MEDIA_LOCATION"},
            {"BLUETOOTH", "31", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE"}, {"BLUETOOTH_ADMIN", "31", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE"},
            {"BODY_SENSORS", "33", "BODY_SENSORS_BACKGROUND"}, {"READ_EXTERNAL_STORAGE", "33", "READ_MEDIA_AUDIO", "READ_MEDIA_VIDEO", "READ_MEDIA_IMAGES"}};
    private static List<Split> here;

    /** Whoever wants this permission and was made for a version before that one gets another one too. */
    static final class Split {
        final String of, more;
        final int before;

        private Split(String of, String before, String more) {
            this.of = of;
            this.before = before == null || before.isEmpty() ? ALWAYS : Integer.parseInt(before);
            this.more = more;
        }
    }

    private Wants() {
    }

    /** The list of this device. */
    static synchronized List<Split> splits() {
        if (here != null) return here;
        try (InputStream in = new FileInputStream(LIST)) {
            here = read(in);
        } catch (IOException e) {
            here = Collections.emptyList();
        }
        if (here.isEmpty()) here = usual();
        return here;
    }

    static List<Split> usual() {
        List<Split> all = new ArrayList<>();
        for (String[] s : USUAL) for (int i = 2; i < s.length; i++) all.add(new Split(FIRST + s[0], s[1], FIRST + s[i]));
        return all;
    }

    static List<Split> read(InputStream list) throws IOException {
        List<Split> all = new ArrayList<>();
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(list, new DefaultHandler() {
                private String of, before;

                @Override
                public void startElement(String space, String local, String name, Attributes a) {
                    if (name.equals("split-permission")) {
                        of = a.getValue("name");
                        before = a.getValue("targetSdk");
                    } else if (name.equals("new-permission") && of != null && a.getValue("name") != null) {
                        try {
                            all.add(new Split(of, before, a.getValue("name")));
                        } catch (NumberFormatException e) {
                            // Android passes over it too.
                        }
                    }
                }

                @Override
                public void endElement(String space, String local, String name) {
                    if (name.equals("split-permission")) of = null;
                }
            });
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException(e);
        }
        return all;
    }

    /**
     * Each permission by its name, and for those that the app doesn't ask for itself the one that they come with, or "" if it is
     * only for the app's age. What others come with stands in front of them.
     */
    static Map<String, String> all(Apk a, int sdk, List<Split> splits) {
        Map<String, String> all = new LinkedHashMap<>();
        for (Apk.Permission p : a.permissions) if (p.until >= sdk) all.put(p.name, null);
        if (a.target < 33) add(all, FIRST + "POST_NOTIFICATIONS", "");
        if (a.target < 4) {
            add(all, FIRST + "WRITE_EXTERNAL_STORAGE", "");
            add(all, FIRST + "READ_PHONE_STATE", "");
        }
        for (Split s : splits) if (a.target < s.before && all.containsKey(s.of)) add(all, s.more, s.of);
        return all;
    }

    private static void add(Map<String, String> all, String name, String from) {
        // Not putIfAbsent, which takes those that the app asks for itself for missing.
        if (!all.containsKey(name)) all.put(name, from);
    }
}
