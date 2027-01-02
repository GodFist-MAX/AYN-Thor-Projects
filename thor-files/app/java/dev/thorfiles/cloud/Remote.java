package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * The files of one account as its service sees them: each has an ID, and there are no paths. {@link Branch} makes a tree
 * of them. What replaces or deletes something only gets called after a look at what is there.
 */
abstract class Remote {
    /** Whom an account belongs to. */
    static final class Who {
        /** Stays the same when the address changes. */
        final String id;
        /** What the user knows it by, normally an email address. */
        final String label;

        Who(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    final Api api;

    Remote(Api api) {
        this.api = api;
    }

    abstract Who who(Stop stop) throws IOException;

    /**
     * Takes back the permission that the user gave this app, so that nobody can use its token any more. False if the
     * service has no call for that. Microsoft's users find it at https://account.live.com/consent/Manage.
     */
    boolean revoke(String lasting, Stop stop) throws IOException {
        return false;
    }

    abstract Node root(Stop stop) throws IOException;

    abstract void list(Node folder, Consumer<Node> out, Stop stop) throws IOException;

    /** What has this name in the folder. Only Google Drive can have more than one. */
    abstract List<Node> named(Node folder, String name, Stop stop) throws IOException;

    /** Whether nothing is in the folder. */
    abstract boolean empty(Node folder, Stop stop) throws IOException;

    /** The content from one byte up to another, which isn't part of it. The answer's status is 206, or 200 for a whole file. */
    abstract Reply read(Node file, long from, long to, Stop stop) throws IOException;

    /** Replace: the file whose content it becomes, or null for a new one. Size -1: not known, if {@link #needsSize} allows it. */
    abstract Upload upload(Node folder, String name, Node replace, long size) throws IOException;

    abstract Node makeFolder(Node folder, String name, Stop stop) throws IOException;

    abstract Node move(Node item, Node folder, String name, Stop stop) throws IOException;

    /** Null if the service can't copy this one by itself. */
    abstract Node copy(Node item, Node folder, String name, Stop stop) throws IOException;

    /** Puts it into the service's own trash, a folder with all that is in it. */
    abstract void trash(Node item, Stop stop) throws IOException;

    /** Brings back what {@link #trash} took away. */
    abstract void restore(Node item, Stop stop) throws IOException;

    /** Whether {@link #restore} works for this one. Otherwise the user can do it on the service's website. */
    boolean restores(Node item, Stop stop) throws IOException {
        return true;
    }

    abstract Node setTime(Node file, long modified, Stop stop) throws IOException;

    abstract Space space(Stop stop) throws IOException;

    /** The page that shows the item in a browser, or null. */
    abstract String page(Node item, Stop stop) throws IOException;

    /** The kind of checksum that the service has of a file, or null if it has none. */
    String sumKind(Node file) {
        return file.sum == null ? null : file.sum.kind;
    }

    /** That checksum. pCloud only works it out when somebody asks. */
    Sum sum(Node file, Stop stop) throws IOException {
        return file.sum;
    }

    /** The kind that {@link Upload#last} needs. */
    abstract String uploadSum();

    /**
     * A folder on the way to something else, or null. A service that works with paths may take it for granted, because
     * it looks at the whole path later.
     */
    Node way(Node folder, String name, Stop stop) throws IOException {
        for (Node n : named(folder, name, stop)) if (n.folder) return n;
        return null;
    }

    /**
     * Whether something is in a folder whose list came back empty. A service can keep it to itself without an error, and
     * then a copy of the folder would be empty, and nobody would know.
     */
    boolean hides(Node folder, Stop stop) throws IOException {
        return false;
    }

    final SourceException hidden(Node folder) {
        return new SourceException(Kind.DENIED, api.service.name + " doesn't show what is in “" + folder.name + "”.");
    }

    /** Throws if something in there must not go into the trash. */
    void checkTrash(Node item, Stop stop) throws IOException {
    }

    /** Puts an empty folder into the trash. One that isn't empty stays and throws EXISTS. */
    void trashEmpty(Node folder, Stop stop) throws IOException {
        if (!empty(folder, stop)) throw new SourceException(Kind.EXISTS, "“" + folder.name + "” isn't empty.");
        trash(folder, stop);
    }

    /** The item with an ID from a link, or null if it isn't there for this account. */
    Node byId(String id, Stop stop) throws IOException {
        return null;
    }

    /** Google Drive: the folder for what others share with the user, which has no folder above it. */
    Node shared() {
        return null;
    }

    /** Whether a folder can have several items with the same name. */
    boolean twins() {
        return false;
    }

    /** Whether "a" and "A" are the same name. */
    boolean anyCase() {
        return false;
    }

    boolean same(Node a, Node b) {
        return a.id.equals(b.id);
    }

    boolean canSetTime() {
        return true;
    }

    /** Whether an upload has to say how long it is before it starts. */
    boolean needsSize() {
        return false;
    }

    /** What is wrong with a name for a new item, as one sentence, or null. */
    String badName(String name) {
        return null;
    }

    final SourceException no(Kind kind, String about) {
        return new SourceException(kind, api.service.sentence(kind, about));
    }
}
