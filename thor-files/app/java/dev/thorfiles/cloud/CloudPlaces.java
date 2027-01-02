package dev.thorfiles.cloud;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.fs.Events;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;

/** The accounts in the list of places. */
final class CloudPlaces extends PlaceGroup {
    private boolean loading;
    /** Why the accounts can't be read, or null. */
    private String why;

    CloudPlaces() {
        super("cloud", "Cloud storage");
        Cloud.ACCOUNTS.watch(this::news);
        Cloud.ACCOUNTS.whenUsed(a -> Rooms.look(a, this::news));
    }

    private void news() {
        changed();
        // The folders at the top show the accounts' names and how full they are.
        Events.changed(CloudSource.ID, "/");
    }

    private void load() {
        if (loading || Cloud.ACCOUNTS.loaded()) return;
        loading = true;
        Work.run(stop -> {
            Cloud.ACCOUNTS.load();
            Rooms.clean(Cloud.ACCOUNTS);
            return null;
        }, x -> loading = false, e -> {
            loading = false;
            why = Say.why(e);
            changed();
        });
    }

    @Override
    public List<Place> places() {
        List<Place> places = new ArrayList<>();
        if (!Cloud.ACCOUNTS.loaded()) {
            if (why == null) load();
            else places.add(new Place("closed", "Accounts", Icons.WARNING).warning(why).run(() -> {
                why = null;
                changed();
            }));
            return places;
        }
        List<Account> all = Cloud.all();
        if (all.size() > 1) places.add(new Place("all", "All accounts", Icons.CLOUD).at(CloudSource.ID, "/"));
        for (Account a : all) {
            Place p = new Place(a.id, a.name, Icons.CLOUD).at(CloudSource.ID, "/" + a.name).menu(m -> Cloud.fill(m, a));
            places.add(a.signedIn() ? p.note(Cloud.note(a)).used(Rooms.used(a)) : p.warning("Sign in again"));
        }
        return places;
    }

    @Override
    public String addLabel() {
        return "Add cloud storage";
    }

    @Override
    public void add() {
        Cloud.look(() -> {
            Menu m = new Menu("Add cloud storage").icon(Icons.CLOUD, 0);
            m.view(k -> services(k, m)).show();
        });
    }

    private static View services(Kit k, Menu m) {
        LinearLayout l = k.column();
        for (Service s : Service.all()) {
            Row r = k.row(Icons.CLOUD, s.name, Cloud.state(s));
            l.addView(r.run(() -> {
                m.close();
                if (Cloud.ready(s)) SignInScreen.begin(s, null, null);
                else Deck.open(new ServiceScreen(s));
            }));
        }
        return l;
    }
}
