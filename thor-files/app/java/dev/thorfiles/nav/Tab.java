package dev.thorfiles.nav;

import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Work;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One tab of a pane: where it is, where it was, and what is marked. */
final class Tab {
    private static final int MOST_VISITS = 50;

    private static final class Visit {
        final Spot spot;
        final Lines.Place place;

        Visit(Spot spot, Lines.Place place) {
            this.spot = spot;
            this.place = place;
        }
    }

    private final Runnable changed;
    private final Deque<Visit> back = new ArrayDeque<>(), forward = new ArrayDeque<>();
    final Set<String> marked = new HashSet<>();
    /** Null while it shows the places. */
    private Spot spot;
    /** From before a restart, as {@link Spot#save} wrote it. It is opened once the tab is in front. */
    private String saved;
    private Listing listing;
    /** Where the list should be once its rows are there. */
    Lines.Place place;
    /** The path that should have the focus once it is there. */
    String wanted;

    Tab(Runnable changed) {
        this.changed = changed;
    }

    Spot spot() {
        return spot;
    }

    Listing listing() {
        return listing;
    }

    void restore(String s) {
        saved = s;
    }

    /** What to write down for the next start. */
    String save() {
        if (saved != null) return saved;
        if (spot == null) return "";
        // The vault's folders have names of their own. Its first level says nothing.
        return spot.source.can().contains(Can.PRIVATE) ? new Spot(spot.source, "/").save() : spot.save();
    }

    String title() {
        return spot == null ? saved == null || saved.isEmpty() ? "Places" : FilePath.name(saved) : spot.name();
    }

    /** The tab is in front: it reads its folder. */
    void wake() {
        if (saved != null) {
            String s = saved;
            saved = null;
            if (!s.isEmpty()) {
                Work.run(stop -> Spot.parse(s), found -> {
                    if (spot == null) show(found);
                }, e -> { });
            }
        } else if (listing != null) {
            listing.open();
        }
    }

    void close() {
        if (listing != null) listing.close();
        listing = null;
    }

    // Moving.

    private Visit now() {
        return new Visit(spot, place);
    }

    void go(Spot to, String item) {
        if (to.equals(spot)) {
            wanted = item;
            changed.run();
            return;
        }
        back.push(now());
        if (back.size() > MOST_VISITS) back.removeLast();
        forward.clear();
        place = null;
        wanted = item;
        show(to);
    }

    /** Null shows the places. */
    private void show(Spot to) {
        Listing old = listing;
        spot = to;
        marked.clear();
        listing = to == null ? null : new Listing(to, Views.order(to), Views.filter(to), changed);
        if (listing != null) listing.open();
        // Only now, so that an archive that both are in doesn't get closed in between.
        if (old != null) old.close();
        changed.run();
    }

    /** False at the very top. */
    boolean up() {
        if (spot == null) return false;
        Spot up = spot.up();
        if (up == null) {
            places();
            return true;
        }
        Spot from = FilePath.parent(spot.path) == null ? spot.source.inside() : spot;
        // Going up right after going down leads to where the list was.
        if (!back.isEmpty() && up.equals(back.peek().spot)) {
            back();
            wanted = from.path;
            return true;
        }
        go(up, from.path);
        return true;
    }

    void places() {
        if (spot == null) return;
        back.push(now());
        forward.clear();
        place = null;
        wanted = null;
        show(null);
    }

    boolean back() {
        return step(back, forward);
    }

    boolean forward() {
        return step(forward, back);
    }

    private boolean step(Deque<Visit> from, Deque<Visit> to) {
        if (from.isEmpty()) return false;
        to.push(now());
        Visit v = from.pop();
        place = v.place;
        wanted = null;
        show(v.spot);
        return true;
    }

    /** The source is locked now: everything that is known of it goes. */
    void forget() {
        back.clear();
        forward.clear();
        place = null;
        wanted = null;
        show(new Spot(spot.source, "/"));
    }

    // What is in it.

    List<FileItem> items() {
        return listing == null ? Collections.emptyList() : listing.shown();
    }

    List<FileItem> marked() {
        List<FileItem> all = new ArrayList<>();
        if (marked.isEmpty()) return all;
        for (FileItem i : items()) if (marked.contains(i.path)) all.add(i);
        return all;
    }

    void mark(FileItem i) {
        if (!marked.remove(i.path)) marked.add(i.path);
    }

    /** Marks that no longer stand for anything would count files that nobody sees. */
    void tidy() {
        if (marked.isEmpty() || listing == null || !listing.loaded()) return;
        Set<String> there = new HashSet<>();
        for (FileItem i : items()) there.add(i.path);
        marked.retainAll(there);
    }

    Pick pick(PaneModel pane, FileItem current, Spot other) {
        List<FileItem> chosen = marked();
        if (chosen.isEmpty() && current != null) chosen = Collections.singletonList(current);
        return new Pick(pane, listing.source(), spot.path, chosen, other);
    }
}
