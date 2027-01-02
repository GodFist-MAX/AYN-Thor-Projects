package dev.thorfiles.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.view.View;

import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The version, what Android lets the app do and why, and the libraries in it with their licenses. */
final class AboutPage implements SettingsPage {
    private static final Map<String, String[]> WHY = new LinkedHashMap<>();

    static {
        why(Manifest.permission.MANAGE_EXTERNAL_STORAGE, "All files", "To show, copy, move and change them.");
        why(Manifest.permission.INTERNET, "Internet", "For servers and accounts that you add, and to share a folder.");
        why(Manifest.permission.REQUEST_INSTALL_PACKAGES, "Install apps", "From files that you open. Android asks you.");
        why(Manifest.permission.REQUEST_DELETE_PACKAGES, "Uninstall apps", "When you choose that. Android asks you.");
        why(Manifest.permission.QUERY_ALL_PACKAGES, "See the installed apps", "To list them, and to compare them with app files.");
        why(Manifest.permission.USE_BIOMETRIC, "Fingerprint", "To open the vault or the app, if you turn it on.");
        why(Manifest.permission.POST_NOTIFICATIONS, "Notifications", "How far a copy is while you do something else.");
        why(Manifest.permission.FOREGROUND_SERVICE, "Go on in the background", "So that a long copy isn't cut off and music plays on.");
        why(Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC, "Copy in the background", "Newer versions of Android ask what goes on there.");
        why(Manifest.permission.WAKE_LOCK, "Keep the device awake", "Until a copy is done, and while music plays.");
        why(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK, "Play in the background", "So that music plays on while you do something else, also with the displays off.");
        why(Manifest.permission.RECEIVE_BOOT_COMPLETED, "Start with the device", "So that your rules go on after a restart, without the app being opened first.");
        why("moe.shizuku.manager.permission.API_V23", "Shizuku", "To open folders that Android keeps closed, if you turn it on.");
    }

    private static void why(String permission, String name, String reason) {
        WHY.put(permission, new String[] {name, reason});
    }

    @Override
    public String id() {
        return "about";
    }

    @Override
    public String name() {
        return "About " + Deck.name();
    }

    @Override
    public String note() {
        return "Version, permissions, licenses";
    }

    @Override
    public Icon icon() {
        return Icons.INFO;
    }

    @Override
    public void build(Form f) {
        Context c = Deck.context();
        PackageInfo app = null;
        try {
            app = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
        } catch (PackageManager.NameNotFoundException e) {
            // Then the page is shorter.
        }
        String version = app == null ? "" : " " + app.versionName;
        f.status(() -> Deck.name() + version);
        f.text(Welcome.promise());

        f.head("What Android lets it do");
        f.link(Icons.STORAGE, WHY.get(Manifest.permission.MANAGE_EXTERNAL_STORAGE)[0],
                WHY.get(Manifest.permission.MANAGE_EXTERNAL_STORAGE)[1] + (Access.has() ? " Allowed." : " Not allowed yet."), Access::ask);
        List<String> asked = new ArrayList<>();
        if (app != null && app.requestedPermissions != null) asked = List.of(app.requestedPermissions);
        for (String permission : WHY.keySet()) {
            if (!asked.contains(permission) || permission.equals(Manifest.permission.MANAGE_EXTERNAL_STORAGE)) continue;
            f.view(f.k.row(Icons.CHECK, WHY.get(permission)[0], WHY.get(permission)[1]));
        }
        for (String permission : asked) {
            if (!WHY.containsKey(permission) && !permission.startsWith(c.getPackageName())) f.view(inAndroidsWords(f, c.getPackageManager(), permission));
        }

        List<String[]> libraries = libraries(c);
        if (libraries.isEmpty()) return;
        f.head("Libraries in it").text("Thanks to the people who wrote them and let others use them.");
        for (String[] l : libraries) f.link(Icons.CODE, l[0] + " " + l[1], l[2], () -> license(c, l));
    }

    /** No permission stays unsaid, not even one that somebody forgot to explain above. */
    private static View inAndroidsWords(Form f, PackageManager m, String permission) {
        try {
            PermissionInfo i = m.getPermissionInfo(permission, 0);
            CharSequence what = i.loadDescription(m);
            return f.k.row(Icons.CHECK, i.loadLabel(m).toString(), what == null ? permission : what.toString());
        } catch (PackageManager.NameNotFoundException e) {
            return f.k.row(Icons.CHECK, permission, null);
        }
    }

    /** Each with its name, version, license and the file of its text. */
    private static List<String[]> libraries(Context c) {
        List<String[]> all = new ArrayList<>();
        try (InputStream in = c.getAssets().open("libraries.txt"); BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] parts = line.split("\t");
                if (parts.length == 4) all.add(parts);
            }
        } catch (IOException e) {
            // This build has none.
        }
        return all;
    }

    private static void license(Context c, String[] library) {
        Work.run(stop -> {
            try (InputStream in = c.getAssets().open("licenses/" + library[3])) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }, text -> new Ask(library[0]).icon(Icons.TEXT).view(k -> k.text(Type.MONO, text)).main("Close", () -> { }).show(), Say::failed);
    }
}
