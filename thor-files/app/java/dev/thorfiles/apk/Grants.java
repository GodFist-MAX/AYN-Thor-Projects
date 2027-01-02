package dev.thorfiles.apk;

import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ServiceInfo;

import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What an app may do or wants to do, in Android's words and sorted by how much it matters. */
final class Grants {
    private static final Icon MICROPHONE = new Icon("M12 3.5a2.8 2.8 0 0 1 2.8 2.8v5a2.8 2.8 0 0 1-5.6 0v-5A2.8 2.8 0 0 1 12 3.5z M6.2 11a5.8 5.8 0 0 0 11.6 0 M12 16.8v3.7 M9 20.5h6"),
            PLACE = new Icon("M12 21c-4-4.5-6.5-7.7-6.5-11a6.5 6.5 0 0 1 13 0c0 3.3-2.5 6.5-6.5 11z M12 7.7a2.3 2.3 0 1 0 .01 0z"),
            PEOPLE = new Icon("M12 4.2a3.8 3.8 0 1 0 .01 0z M4.5 20c0-4 3.3-6.3 7.5-6.3s7.5 2.3 7.5 6.3"),
            CALENDAR = new Icon("M5.5 5.5h13A1.5 1.5 0 0 1 20 7v11.5a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5V7a1.5 1.5 0 0 1 1.5-1.5z M4 10h16 M8 3.5v4 M16 3.5v4"),
            PHONE = new Icon("M6.5 3.5h3l1.5 4-2 1.7a11.5 11.5 0 0 0 5.8 5.8l1.7-2 4 1.5v3a2 2 0 0 1-2.2 2A16 16 0 0 1 4.5 5.7a2 2 0 0 1 2-2.2z"),
            MESSAGE = new Icon("M5 4.5h14a1.5 1.5 0 0 1 1.5 1.5v9.5A1.5 1.5 0 0 1 19 17h-7l-4.5 3.5V17H5a1.5 1.5 0 0 1-1.5-1.5V6A1.5 1.5 0 0 1 5 4.5z M7.5 9h9 M7.5 12.5h6"),
            BELL = new Icon("M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15z M10 20.5h4"),
            WINDOW = new Icon("M8.5 4h10A1.5 1.5 0 0 1 20 5.5v10 M5.5 8h9A1.5 1.5 0 0 1 16 9.5v9a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 4 18.5v-9A1.5 1.5 0 0 1 5.5 8z");
    /** Parts of names and the icon for them. The first one that fits counts. */
    private static final Object[][] ICONS = {{"CAMERA", Icons.CAMERA}, {"RECORD_AUDIO", MICROPHONE}, {"LOCATION", PLACE}, {"CONTACTS", PEOPLE}, {"ACCOUNTS", PEOPLE}, {"CALENDAR", CALENDAR},
            {"SMS", MESSAGE}, {"MMS", MESSAGE}, {"WAP_PUSH", MESSAGE}, {"CALL", PHONE}, {"PHONE", PHONE}, {"SIP", PHONE}, {"NOTIFICATION", BELL}, {"ALARM", Icons.CLOCK}, {"ALERT_WINDOW", WINDOW},
            {"INSTALL_PACKAGES", Icons.APP}, {"DELETE_PACKAGES", Icons.APP}, {"QUERY_ALL_PACKAGES", Icons.APP}, {"STORAGE", Icons.STORAGE}, {"MEDIA_IMAGES", Icons.IMAGE}, {"MEDIA_VIDEO", Icons.VIDEO},
            {"MEDIA_VISUAL", Icons.IMAGE}, {"MEDIA_AUDIO", Icons.AUDIO}, {"BLUETOOTH", Icons.WIFI}, {"NEARBY", Icons.WIFI}, {"WIFI", Icons.WIFI}, {"INTERNET", Icons.WIFI}, {"NETWORK", Icons.WIFI},
            {"SETTINGS", Icons.SETTINGS}, {"USAGE_STATS", Icons.CHART}, {"BIOMETRIC", Icons.FINGERPRINT}, {"FINGERPRINT", Icons.FINGERPRINT}, {"BODY_SENSORS", Icons.CHART}, {"HEALTH", Icons.CHART},
            {"ACTIVITY_RECOGNITION", Icons.CHART}, {"BATTERY", Icons.BATTERY}};
    /** Services that an app can offer to Android. They reach further than most permissions. */
    private static final String[][] ROLES = {
            {"BIND_ACCESSIBILITY_SERVICE", "See and use the whole screen", "It can read everything on the screen and press buttons for you, once you turn it on under Accessibility."},
            {"BIND_DEVICE_ADMIN", "Look after this device", "It can lock the device and set rules for passwords, once you make it a device admin."},
            {"BIND_NOTIFICATION_LISTENER_SERVICE", "Read all notifications", "Messages and codes of other apps too, once you turn it on under Notifications."},
            {"BIND_VPN_SERVICE", "Be a VPN", "All of the device's network traffic can go through it, once you agree."},
            {"BIND_INPUT_METHOD", "Be a keyboard", "It sees what you type, once you choose it as keyboard."},
            {"BIND_AUTOFILL_SERVICE", "Fill in passwords", "It sees forms in other apps, once you choose it for that."},
            {"BIND_CREDENTIAL_PROVIDER_SERVICE", "Keep passwords", "Other apps ask it for your passwords, once you choose it for that."},
            {"BIND_CALL_REDIRECTION_SERVICE", "Redirect calls", "It can change where your calls go, once you choose it for that."},
            {"BIND_SCREENING_SERVICE", "Screen calls", "It sees who calls, once you choose it for that."},
            {"BIND_INCALL_SERVICE", "Be the phone app", "It can answer and make calls, once you choose it for that."},
            {"BIND_VOICE_INTERACTION", "Be the assistant", "It can hear you and see the screen when you call it, once you choose it for that."}};

    /** One of them. */
    static final class Grant {
        /** As in the manifest. */
        final String name;
        final String title, note;
        final Icon icon;
        /** Whether the installed version didn't want it yet. */
        boolean added;
        /** Whether the installed app has it, as far as that is known. */
        boolean allowed, known;

        private Grant(String name, String title, String note, Icon icon) {
            this.name = name;
            this.title = title;
            this.note = note;
            this.icon = icon;
        }
    }

    /** What the user turns on in Android's settings, what the app asks for while it runs, what each app gets, and what it won't get. */
    final List<Grant> powers = new ArrayList<>(), asks = new ArrayList<>(), gets = new ArrayList<>(), others = new ArrayList<>();
    final boolean update;

    /** @param installed the same app as it is on the device now, or null */
    Grants(Apk a, PackageInfo installed, int sdk) {
        PackageManager pm = Phone.apps();
        Set<String> before = new HashSet<>(), allowed = new HashSet<>();
        if (installed != null && installed.requestedPermissions != null) {
            for (int i = 0; i < installed.requestedPermissions.length; i++) {
                before.add(installed.requestedPermissions[i]);
                boolean granted = (installed.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                if (Phone.has(installed, installed.requestedPermissions[i], granted)) allowed.add(installed.requestedPermissions[i]);
            }
        }
        if (installed != null && installed.services != null) for (ServiceInfo s : installed.services) before.add(s.permission);
        if (installed != null && installed.receivers != null) for (ActivityInfo r : installed.receivers) before.add(r.permission);
        update = installed != null;
        for (String[] r : ROLES) {
            if (!a.guards.contains("android.permission." + r[0])) continue;
            Grant g = new Grant("android.permission." + r[0], r[1], r[2], r[0].contains("NOTIFICATION") ? BELL : r[0].contains("INPUT") ? Icons.KEYBOARD : r[0].contains("CALL") ? PHONE
                    : r[0].contains("VPN") ? Icons.WIFI : r[0].contains("FILL") || r[0].contains("CREDENTIAL") ? Icons.KEY : Icons.EYE);
            g.added = update && !before.contains(g.name);
            powers.add(g);
        }
        for (Apk.Permission p : a.permissions) {
            if (p.until < sdk) continue;
            PermissionInfo i = null;
            try {
                i = pm.getPermissionInfo(p.name, 0);
            } catch (PackageManager.NameNotFoundException e) {
                // One of another app, or of a newer Android.
            }
            CharSequence label = i == null ? null : i.loadLabel(pm), more = i == null ? null : i.loadDescription(pm);
            String last = p.name.substring(p.name.lastIndexOf('.') + 1), title = label == null || label.toString().equals(p.name) ? last : Looks.plain(label.toString());
            if (!title.isEmpty()) title = title.substring(0, 1).toUpperCase() + title.substring(1);
            Grant g = new Grant(p.name, title, more == null ? null : Looks.plain(more.toString()), icon(last));
            g.added = update && !before.contains(p.name);
            g.allowed = allowed.contains(p.name);
            g.known = update && !g.added;
            int kind = i == null ? -1 : i.getProtection(), flags = i == null ? 0 : i.getProtectionFlags();
            // Another app can have any name for its permission. Only Android's own words are to be trusted here.
            boolean own = i != null && "android".equals(i.packageName);
            if (own && (flags & PermissionInfo.PROTECTION_FLAG_APPOP) != 0) powers.add(g);
            else if (kind == PermissionInfo.PROTECTION_DANGEROUS) asks.add(g);
            else if (kind == PermissionInfo.PROTECTION_NORMAL) gets.add(g);
            else others.add(g);
        }
    }

    private static Icon icon(String name) {
        for (Object[] i : ICONS) if (name.contains((String) i[0])) return (Icon) i[1];
        return Icons.SHIELD;
    }

    /** Whether it wants more than before. */
    int added() {
        int n = 0;
        for (Grant g : powers) if (g.added) n++;
        for (Grant g : asks) if (g.added) n++;
        return n;
    }
}
