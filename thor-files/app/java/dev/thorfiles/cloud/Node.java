package dev.thorfiles.cloud;

/** A file or a folder as its service knows it: by its ID. */
final class Node {
    /** The service's own ID. For Dropbox, which also works with paths, its path there. */
    final String id, name;
    final boolean folder;
    /** The ID of the folder that it is in, or "" if the service doesn't say. */
    String parent = "";
    /** OneDrive: the drive that the ID belongs to, which is another one for a folder that somebody shares. */
    String drive = "";
    /** OneDrive: the entry in the user's own drive that leads to a shared folder. It is what gets renamed or deleted. */
    Node entry;
    long size = -1, modified = -1;
    Sum sum;
    /** pCloud: its path there, because one name in a folder can't be asked for in any other way. */
    String path = "";
    /** This state of the content, for a service that can be asked for exactly that one. */
    String version = "";
    /** For a link: the ID of what it leads to. */
    String target = "";
    /** For a document that only exists on the service's own pages: what kind it is, such as "application/vnd.google-apps.form". */
    String type = "";
    /** The ending that such a document gets here, because it is turned into a file when it is read. Its name there has none. */
    String extra = "";
    /** False for a folder that nobody has looked for yet, see {@link Remote#way}. */
    boolean sure = true;
    /** pCloud: encrypted, and only its own app has the key. What is deleted there can't be brought back either, so this app leaves it alone. */
    boolean sealed;
    /** OneDrive: how many items are in this folder, also those that it doesn't show, or -1. */
    long items = -1;
    /** An address that gives out the content for a while. */
    volatile String ready;

    Node(String id, String name, boolean folder) {
        this.id = id;
        this.name = name;
        this.folder = folder;
    }

    boolean link() {
        return !target.isEmpty();
    }

    /** What the user can delete and rename, which for a shared folder isn't the folder itself. */
    Node own() {
        return entry == null ? this : entry;
    }

    @Override
    public String toString() {
        return name + " (" + id + ")";
    }
}
