package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;

import java.util.ArrayList;
import java.util.List;

/** What a rule would do right now. */
final class Plan {
    static final class Line {
        final FileItem item;
        /** Where it goes, and under which name. Null for a folder. */
        final String folder, name;
        /** Why it stays although it fits, or why the folder stays closed, in one sentence. Null: it goes. */
        final String why;
        /** It stays because the rule has taken it once, which the user can change. */
        boolean again;
        /** It isn't copied because of what has its name at the target. So the target falls behind. */
        boolean kept;
        /** The rule's own copy of an older version. It makes room for this one, or is what keeps it out. */
        FileItem old;
        /** The name that the new copy has until the old one has made room. */
        String beside;

        static Line closed(String folder, String why) {
            return new Line(FileItem.folder(folder, -1), null, null, why);
        }

        Line(FileItem item, String folder, String name, String why) {
            this.item = item;
            this.folder = folder;
            this.name = name;
            this.why = why;
        }

        String target() {
            return FilePath.join(folder, name);
        }
    }

    final List<Line> go = new ArrayList<>(), stay = new ArrayList<>();
    /** Files that are at the target already, from an earlier copy of somebody else. A copying rule needs no second one. */
    final List<FileItem> there = new ArrayList<>();
    /** Folders that nobody could look into. */
    final List<Line> closed = new ArrayList<>();
    /** How many files there were in all, how many of them were copied before, and how many are where they belong. */
    int looked, before, placed;
    long bytes;
    /** The room at the target, or -1 if that isn't known or if the files stay on their volume. */
    long free = -1;
}
