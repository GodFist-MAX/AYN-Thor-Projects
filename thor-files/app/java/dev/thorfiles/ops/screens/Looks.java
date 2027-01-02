package dev.thorfiles.ops.screens;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;

/** Pictures for jobs and files, and how much room the text needs. */
final class Looks {
    private Looks() {
    }

    static Icon icon(Job j) {
        switch (j.kind == Job.Kind.UNDO && !j.redo() ? Job.Kind.UNDO : j.of()) {
            case COPY: return Icons.COPY;
            case MOVE: return Icons.MOVE;
            case RENAME: return Icons.RENAME;
            case NEW_FOLDER: return Icons.NEW_FOLDER;
            case NEW_FILE: return Icons.NEW_FILE;
            case TRASH: case DELETE: return Icons.TRASH;
            case RESTORE: case UNDO: return Icons.UNDO;
            default: return Icons.TOOLS;
        }
    }

    static Icon icon(FileItem i) {
        return Icons.of(Kind.of(i));
    }

    /** How much larger the text is than usual, from 1 on, by Android's setting and the app's own. */
    static float scale(Kit k) {
        return Math.max(1, Type.BODY.size(k.context) / k.dp(15));
    }

    /** With text of this size, a screen leaves out what matters least. */
    static boolean large(Kit k) {
        return scale(k) > 1.25f;
    }

    /** The height of a heading in a list. */
    static int headHeight(Kit k) {
        return Math.max(k.dp(38), k.dp(22) + (int) Math.ceil(Type.HEAD.size(k.context) * 1.25f));
    }
}
