package dev.thorfiles.net;

import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.ui.Work;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The servers that the user has added. Their passwords and keys are not here but in the {@link StoredLogins}. */
final class ServerStore {
    private static final Prefs PREFS = Prefs.of("net");
    private static final String SERVER = "server ", ORDER = "order";
    private static final Logins LOGINS = new StoredLogins();
    static final ServerPlaces PLACES = new ServerPlaces();

    private ServerStore() {
    }

    /** Null if there is none any more. */
    static Server find(String id) {
        String text = PREFS.text(SERVER + id, null);
        return text == null ? null : Server.read(text);
    }

    private static List<String> order() {
        String all = PREFS.text(ORDER, "");
        return new ArrayList<>(all.isEmpty() ? List.of() : Arrays.asList(all.split(" ")));
    }

    /** In the order in which they were added. */
    static List<Server> all() {
        List<Server> all = new ArrayList<>();
        for (String id : order()) {
            Server s = find(id);
            if (s != null) all.add(s);
        }
        return all;
    }

    /** Adds a server or changes it. Its source takes the new settings with its next call. */
    static void save(Server s) {
        List<String> order = order();
        if (!order.contains(s.id)) {
            order.add(s.id);
            PREFS.put(ORDER, String.join(" ", order));
        }
        synchronized (PREFS) {
            PREFS.put(SERVER + s.id, s.write());
        }
        ServerSource source = open(s.id);
        if (source != null) source.use(s);
        PLACES.changed();
    }

    /** Writes down where it opens, which changes nothing for its source. */
    static void opensAt(String id, String folder) {
        synchronized (PREFS) {
            Server s = find(id);
            if (s == null) return;
            s.start = folder;
            PREFS.put(SERVER + id, s.write());
        }
        PLACES.changed();
    }

    /** A server still opens the same folder after that got another path in the app. */
    static void listen() {
        Events.listen(new Events.Listener() {
            @Override
            public void moved(String source, String from, String toSource, String to) {
                Server s = find(source);
                if (s == null || !FilePath.isIn(from, s.start)) return;
                opensAt(source, source.equals(toSource) ? to + s.start.substring(from.length()) : "");
            }

            @Override
            public void forget(String source, String path) {
                Server s = find(source);
                if (s != null && FilePath.isIn(path, s.start)) opensAt(source, "");
            }
        });
    }

    /** With its password and its key. Everything that still runs on it ends. */
    static void remove(String id) {
        List<String> order = order();
        order.remove(id);
        PREFS.put(ORDER, String.join(" ", order));
        PREFS.remove(SERVER + id);
        Sources.drop(id);
        PLACES.changed();
        String secrets = new Server(id, Server.Kind.SMB).secrets();
        StoredLogins.forget(secrets);
        Work.run(() -> Secrets.removeAll(secrets));
    }

    /** For {@link Sources}. Opens no connection. */
    static FileSource source(String id) {
        Server s = find(id);
        return s == null ? null : new ServerSource(s, LOGINS);
    }

    /** Null while nobody uses it. */
    static ServerSource open(String id) {
        for (FileSource s : Sources.open()) if (s.id().equals(id) && s instanceof ServerSource) return (ServerSource) s;
        return null;
    }
}
