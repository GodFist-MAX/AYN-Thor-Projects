package dev.thorfiles.app;

import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A heading in the list of places and what stands below it, such as "Servers". */
public abstract class PlaceGroup {
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    public final String id, name;

    protected PlaceGroup(String id, String name) {
        this.id = id;
        this.name = name;
    }

    /** What is in it now. Answers at once. A group without places and without {@link #addLabel} doesn't show. */
    public abstract List<Place> places();

    /** The last entry, such as "Add a server", or null for none. */
    public String addLabel() {
        return null;
    }

    public void add() {
    }

    /** Call this when the places are different. From any thread. */
    public final void changed() {
        Work.main(() -> {
            for (Runnable r : listeners) r.run();
        });
    }

    public final Closeable listen(Runnable r) {
        listeners.add(r);
        return () -> listeners.remove(r);
    }
}
