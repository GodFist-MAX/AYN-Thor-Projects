package dev.thorfiles.vault;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;
import dev.thorfiles.vault.VaultList.Known;

import java.util.ArrayList;
import java.util.List;

/** The vaults in the list of places. */
final class VaultPlaces extends PlaceGroup {
    private final Vaults vaults;

    VaultPlaces(Vaults vaults) {
        super("vault", "Vaults");
        this.vaults = vaults;
        vaults.onChange(this::changed);
    }

    @Override
    public List<Place> places() {
        List<Place> all = new ArrayList<>();
        for (Known k : vaults.all()) {
            Place p = new Place(k.id, k.folder.getName(), Icons.SAFE).at(k.id, "/").menu(m -> fill(m, k));
            Spot s = Volumes.spot(k.folder);
            if (s == null) p.warning("Its card isn't in the device");
            else p.note(vaults.says(k.id) + (s.source.id().equals(Volumes.INTERNAL) ? "" : ", " + s.source.name()));
            all.add(p);
        }
        return all;
    }

    private void fill(Menu m, Known k) {
        if (vaults.isUnlocked(k.id)) m.add(Icons.LOCK, "Lock", () -> vaults.with(k.id, Vaults::lock));
        m.add(Icons.SETTINGS, "Password, fingerprint and check", () -> vaults.with(k.id, v -> VaultPage.open(vaults, v)));
    }

    @Override
    public String addLabel() {
        return "Add a vault";
    }

    @Override
    public void add() {
        new Menu("Add a vault").icon(Icons.SAFE, 0)
                .add(Icons.PLUS, "Make a new one", () -> Deck.open(new NewVault(vaults, null)))
                .add(Icons.FOLDER, "Open one that is there already", () -> openOther(vaults)).show();
    }

    static void openOther(Vaults vaults) {
        Deck.chooseFolder("In which folder is the vault?", null, folder -> Work.run(stop -> vaults.find(folder), id -> vaults.with(id, v -> Deck.show(new Spot(v, "/"))), Say::failed));
    }
}
