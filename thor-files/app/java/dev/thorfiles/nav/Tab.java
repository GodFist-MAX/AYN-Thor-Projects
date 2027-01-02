package dev.thorfiles.nav;

import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Say;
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
    interface Owner {
        /** What it shows is different. */
        void changed(Tab t);
    }

    private static final int MOST_VISITS = 50;

    private static final class Visit {
        final Spot spot;
        final Lines.Place place;

        Visit(Spot spot, Lines.Place place) {
            this.spot = spot;
            this.place = place;
        }

        boolean isIn(String source) {
            return spot != null && spot.isIn(source);
        }
    }

    /** The pane that it is in. Swapping the panes changes it. */
    Owner owner;
    private final Deque<Visit> back = new ArrayDeque<>(), forward = new ArrayDeque<>();
    final Set<String> marked = new HashSet<>();
    /** Null while it shows the places. */
    private Spot spot;
    /** A folder that is opened once the tab is in front, as {@link Spot#save} wrote it, and its name. */
    private String saved, savedName;
    /** Whether opening it may ask for a password. */
    private boolean savedAsks;
    private Listing listing;
    private ViewMode mode = ViewMode.NORMAL;
    /** Whether most of the files are pictures. Null until the first of them are there, and then it stays, or the list would jump. */
    private Boolean pictures;
    /** The one that was marked last, where a range of marks starts. Null for none. */
    String anchor;
    /** Where the list should be once its rows are there. */
    Lines.Place place;
    /** The path that should have the focus once it is there. */
    String wanted;
    /** A folder that was deleted while it was open. */
    private Spot gone;

    Tab(Owner owner) {
        this.owner = owner;
    }

    private void changed() {
        owner.changed(this);
    }

    /** News from the folder. */
    private void heard() {
        if (SourceException.kind(listing.problem()) == SourceException.Kind.NOT_FOUND && spot != gone) leave(spot);
        changed();
    }

    /** Somebody has deleted the folder. The nearest one above that is still there takes its place. */
    private void leave(Spot from) {
        gone = from;
        Work.run(stop -> {
            for (Spot s = Closed.up(from); s != null; s = Closed.up(s)) {
                Spot held = s.hold();
                try {
                    FileItem i = held.source.stat(held.path, stop);
                    if (i != null && i.folder) return s;
                } finally {
                    held.release();
                }
            }
            return null;
        }, up -> {
            if (up == null || spot != from) return;
            Say.it("“" + from.name() + "” isn't there any more.");
            place = null;
            wanted = null;
            show(up, true);
        }, e -> { });
    }

    Spot spot() {
        return spot;
    }

    Listing listing() {
        return listing;
    }

    void restore(String folder, String name, boolean asks) {
        saved = folder;
        savedName = name;
        savedAsks = asks;
    }

    /** What to write down for the next start, "" for the places. */
    String save() {
        if (saved != null) return saved;
        if (spot == null) return "";
        // The vault's folders have names of their own. Its first level says nothing.
        if (spot.source.can().contains(Can.PRIVATE)) return new Spot(spot.source, "/").save();
        // An archive in the vault has the vault's names in its own.
        return spot.isPrivate() ? "" : spot.save();
    }

    String title() {
        if (spot != null) return spot.name();
        return saved == null || saved.isEmpty() ? "Places" : savedName;
    }

    // How it looks.

    ViewMode mode() {
        return mode;
    }

    /** Looks up again how this folder is to be shown. True if it is different. */
    boolean lookAgain() {
        ViewMode now = spot == null ? ViewMode.NORMAL : Views.of(spot);
        if (now.equals(mode)) return false;
        mode = now;
        if (listing != null) listing.view(mode.order, mode.filter());
        return true;
    }

    boolean grid() {
        return mode.form == ViewMode.Form.GRID || mode.form == ViewMode.Form.AUTO && pictures != null && pictures;
    }

    private static boolean mostlyPictures(List<FileItem> items) {
        int pictures = 0;
        for (FileItem i : items) {
            Kind k = Kind.of(i);
            if (k == Kind.IMAGE || k == Kind.VIDEO) pictures++;
        }
        return pictures >= 3 && pictures * 10 >= items.size() * 7;
    }

    /** The tab is in front: it reads its folder. */
    void wake() {
        if (saved != null) {
            String s = saved;
            saved = null;
            if (!s.isEmpty()) {
                Work.run(stop -> Spot.parse(s), found -> {
                    if (spot == null) show(found, savedAsks);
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

    void go(Spot folder, String item) {
        Spot to = Closed.reach(folder);
        if (to.equals(spot)) {
            wanted = item;
            // What was made just now may not be in the list yet.
            if (item != null && !has(item)) listing.soon();
            changed();
            return;
        }
        back.push(now());
        if (back.size() > MOST_VISITS) back.removeLast();
        forward.clear();
        place = null;
        wanted = item;
        show(to, true);
    }

    /** A folder that Android keeps closed may be open now. */
    void tryClosed() {
        if (listing != null && listing.problem() != null && !Closed.reach(spot).equals(spot)) show(spot, true);
    }

    /** Null shows the places. */
    private void show(Spot folder, boolean asks) {
        Spot to = folder == null ? null : Closed.reach(folder);
        Listing old = listing;
        spot = to;
        marked.clear();
        anchor = null;
        pictures = null;
        mode = to == null ? ViewMode.NORMAL : Views.of(to);
        listing = to == null ? null : new Listing(to, asks, mode.order, mode.filter(), this::heard);
        if (listing != null) listing.open();
        // Only now, so that an archive that both are in doesn't get closed in between.
        if (old != null) old.close();
        changed();
    }

    /** False at the very top. */
    boolean up() {
        if (spot == null) return false;
        Spot up = Closed.up(spot);
        if (up == null) {
            places();
            return true;
        }
        String from = Closed.pathIn(up, FilePath.parent(spot.path) == null ? spot.source.inside() : spot);
        // Going up right after going down leads to where the list was.
        if (!back.isEmpty() && up.equals(back.peek().spot)) {
            back();
            wanted = from;
            return true;
        }
        go(up, from);
        return true;
    }

    void places() {
        if (spot == null) return;
        back.push(now());
        forward.clear();
        place = null;
        wanted = null;
        show(null, true);
    }

    boolean canGoBack() {
        return !back.isEmpty();
    }

    boolean canGoForward() {
        return !forward.isEmpty();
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
        show(v.spot, true);
        return true;
    }

    /**
     * The source is locked now, and everything that is known of it goes. A tab in it stays at its top folder. Whoever has
     * locked it doesn't want to be asked for the password at once.
     */
    void lock(String source) {
        back.removeIf(v -> v.isIn(source));
        forward.removeIf(v -> v.isIn(source));
        if (spot == null || !spot.isIn(source)) return;
        Spot in = spot;
        while (!in.source.id().equals(source)) in = in.source.inside();
        place = null;
        wanted = null;
        show(new Spot(in.source, "/"), false);
    }

    // What is in it.

    List<FileItem> items() {
        return listing == null ? Collections.emptyList() : listing.shown();
    }

    private boolean has(String path) {
        for (FileItem i : items()) if (i.path.equals(path)) return true;
        return false;
    }

    List<FileItem> marked() {
        List<FileItem> all = new ArrayList<>();
        if (marked.isEmpty()) return all;
        for (FileItem i : items()) if (marked.contains(i.path)) all.add(i);
        return all;
    }

    void mark(FileItem i) {
        if (!marked.remove(i.path)) marked.add(i.path);
        anchor = i.path;
    }

    void mark(FileItem i, boolean on) {
        if (on) marked.add(i.path);
        else marked.remove(i.path);
        anchor = i.path;
    }

    /** Marks everything from the last marked one to this one. */
    void markUpTo(FileItem i) {
        List<FileItem> all = items();
        int from = -1, to = all.indexOf(i);
        for (int n = 0; n < all.size(); n++) if (all.get(n).path.equals(anchor)) from = n;
        if (from < 0 || to < 0) {
            mark(i, true);
            return;
        }
        for (int n = Math.min(from, to); n <= Math.max(from, to); n++) marked.add(all.get(n).path);
        anchor = i.path;
    }

    void markAll() {
        for (FileItem i : items()) marked.add(i.path);
    }

    void markOthers() {
        Set<String> others = new HashSet<>();
        for (FileItem i : items()) if (!marked.contains(i.path)) others.add(i.path);
        marked.clear();
        marked.addAll(others);
    }

    /** What follows from news in the folder. Marks that no longer stand for anything would count files that nobody sees. */
    void tidy() {
        if (pictures == null && !items().isEmpty()) pictures = mostlyPictures(items());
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
