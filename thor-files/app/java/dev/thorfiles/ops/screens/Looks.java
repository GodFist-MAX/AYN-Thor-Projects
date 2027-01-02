package dev.thorfiles.ops.screens;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

/** Pictures for jobs and files. */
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
}
