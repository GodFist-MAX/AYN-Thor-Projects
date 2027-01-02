package dev.thorfiles.net;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The servers in the list of places. */
final class ServerPlaces extends PlaceGroup {
    ServerPlaces() {
        super("servers", "Servers");
    }

    @Override
    public List<Place> places() {
        List<Server> servers = ServerStore.all();
        List<Place> all = new ArrayList<>();
        for (Server s : servers) {
            boolean alone = servers.stream().filter(o -> o.label().equals(s.label())).count() == 1;
            all.add(new Place(s.id, s.label(), Icons.SERVER).note(note(s, alone))
                .at(s.id, s.start.isEmpty() ? "/" : s.start).menu(m -> menu(m, s.id)));
        }
        return all;
    }

    /** Several servers with the same name show what tells them apart. */
    private static String note(Server s, boolean alone) {
        String note = s.kind.title + (s.name.isEmpty() ? "" : ", " + s.host);
        if (alone) return note;
        return note + ", port " + s.realPort() + (s.user.isEmpty() ? "" : ", " + s.user);
    }

    @Override
    public String addLabel() {
        return "Add a server";
    }

    @Override
    public void add() {
        ServerScreen.add();
    }

    private static void menu(Menu m, String id) {
        m.add(Icons.EDIT, "Edit", () -> {
            Server s = ServerStore.find(id);
            if (s != null) ServerScreen.edit(s, null);
        });
        ServerSource source = ServerStore.open(id);
        if (source != null && source.connected()) {
            m.add(Icons.PLUG, "Disconnect", () -> {
                source.disconnect();
                Say.it("Disconnected. Opening one of its folders connects again.");
            });
        }
        m.danger(Icons.TRASH, "Remove", null, () -> remove(id));
    }

    private static void remove(String id) {
        Server s = ServerStore.find(id);
        if (s == null) return;
        new Ask("Remove “" + s.label() + "” from the list?").icon(Icons.SERVER)
            .text("The app forgets its address, its password and its key. The files on the server stay as they are.")
            .danger("Remove", () -> {
                leave(Deck.first(), id);
                leave(Deck.second(), id);
                ServerStore.remove(id);
            }).cancel("Keep it").show();
    }

    /** A pane that shows one of its folders goes back to the device. */
    private static void leave(Pane pane, String id) {
        Spot at = pane == null ? null : pane.spot();
        if (at == null || !at.source.id().equals(id)) return;
        try {
            pane.go(new Spot(Sources.get(Volumes.INTERNAL), "/"));
        } catch (IOException e) {
            // Then the pane says that the server is gone.
        }
    }
}
