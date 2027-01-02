package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.ui.Texts;

import java.io.IOException;

/** A job in words: what it does, how far it is, what came of it. Nothing of a secret job has a name in here. */
public final class Phrases {
    private Phrases() {
    }

    /** "Copying 3 items to “Movies”", or "3 items copied to “Movies”" once all of that is done. */
    public static String title(Job j) {
        return j.state() == Job.State.DONE && j.failed() == 0 ? past(j) : now(j, what(j));
    }

    /** One line while it isn't over: "Copying 12 of 40 items to “Movies” · 2 minutes left". */
    public static String line(Job j) {
        Progress.Now p = j.progress();
        if (j.stopping()) return "Stopping: " + title(j);
        switch (j.state()) {
            case QUEUED: return title(j) + " · after an earlier task";
            case COUNTING: return title(j) + " · " + (p.allItems == 0 ? "counting" : Texts.number(p.allItems) + " counted");
            case ASKING: return "A question: " + title(j);
            case WAITING: return title(j) + " · waits for its turn";
            case PAUSED: return "Paused: " + title(j);
            case OFFLINE: return "Waits for a place that is gone: " + title(j);
            case INTERRUPTED: return "Interrupted: " + title(j);
            case RUNNING: return now(j, p.allItems > 1 && p.items < p.allItems ? Texts.number(p.items) + " of " + items(p.allItems) : what(j)) + left(p);
            default: return title(j);
        }
    }

    private static String left(Progress.Now p) {
        return p.secondsLeft < 0 ? "" : " · " + Texts.about(p.secondsLeft * 1000) + " left";
    }

    /** What to tell the user when it is over, or null if nothing has to be said. */
    public static String end(Job j) {
        int failed = j.failed();
        if (j.state() == Job.State.INTERRUPTED) return now(j, what(j)) + " was interrupted. Nothing is lost.";
        if (j.state() == Job.State.STOPPED) return j.worked || j.canUndo() ? "Stopped. " + (j.canUndo() ? "What is done can be undone." : "What is done stays done.") : null;
        if (failed == 0) return past(j) + (j.notes() > 0 ? ". There is something to know about " + (j.notes() == 1 ? "it" : "them") + "." : "");
        Problem first = first(j);
        if (failed == 1 && first != null) return (first.path == null || j.secret() ? "" : name(first.path) + ": ") + why(first);
        return items(failed) + " couldn't be " + done(j) + ".";
    }

    private static Problem first(Job j) {
        for (Problem p : j.problems()) if (!p.why.note()) return p;
        return null;
    }

    // What it works on, and where

    private static String items(long n) {
        return Texts.count(n, "item", "items");
    }

    private static String name(String path) {
        return "“" + FilePath.name(path) + "”";
    }

    private static String what(Job j) {
        return j.count() != 1 || j.secret() || j.first() == null ? items(j.count()) : name(j.first());
    }

    /** A folder as somebody would call it: "“Movies”", or the name of the whole place for its top folder. */
    public static String place(String source, String folder) {
        if (folder != null && FilePath.parent(folder) != null) return name(folder);
        try {
            return Sources.get(source).name();
        } catch (IOException e) {
            return "a place that is gone";
        }
    }

    private static String to(Job j) {
        if (j.toFolder() == null) return "";
        if (j.secret()) return secretPlace(j.toSource()) ? " into a private place" : " out of a private place";
        return " to " + place(j.toSource(), j.toFolder());
    }

    private static boolean secretPlace(String source) {
        try {
            return Ground.secret(Sources.get(source));
        } catch (IOException e) {
            return true;
        }
    }

    private static String from(Job j) {
        return j.secret() || j.first() == null || FilePath.parent(j.first()) == null ? "" : " to " + place(j.fromSource(), FilePath.parent(j.first()));
    }

    /** It makes a second copy next to the first one. */
    private static boolean beside(Job j) {
        return !j.secret() && j.first() != null && j.toFolder() != null && j.fromSource().equals(j.toSource()) && j.toFolder().equals(FilePath.parent(j.first()));
    }

    // What it does

    private static String now(Job j, String what) {
        if (j.kind == Job.Kind.WORK) return j.title();
        if (j.kind == Job.Kind.UNDO && !j.redo()) return back(j, what);
        String again = j.kind == Job.Kind.UNDO ? " again" : "";
        switch (j.of()) {
            case COPY: return (beside(j) ? "Making a copy of " + what : "Copying " + what + to(j)) + again;
            case MOVE: return "Moving " + what + to(j) + again;
            case RENAME: return "Renaming " + what + again;
            case NEW_FOLDER: return "Making a folder" + again;
            case NEW_FILE: return "Making a file" + again;
            case TRASH: return (j.forGood ? "Deleting " + what : "Moving " + what + " into the trash") + again;
            case DELETE: return "Deleting " + what;
            case RESTORE: return "Bringing back " + what + again;
            default: return "Working on " + what;
        }
    }

    private static String back(Job j, String what) {
        switch (j.of()) {
            case COPY: return "Undo: removing the copy of " + what;
            case MOVE: return "Undo: moving " + what + " back" + from(j);
            case RENAME: return "Undo: giving " + what + " the old name";
            case TRASH: return "Undo: bringing back " + what;
            case RESTORE: return "Undo: moving " + what + " into the trash";
            default: return "Undo: " + what;
        }
    }

    private static String past(Job j) {
        if (j.kind == Job.Kind.WORK) return j.title();
        String what = what(j);
        boolean several = j.count() != 1;
        if (j.kind == Job.Kind.UNDO && !j.redo()) {
            switch (j.of()) {
                case COPY: {
                    String where = j.binned > 0 && j.erased == 0 ? " in the trash" : " gone" + left(j);
                    return "Undone: the " + (several ? "copies of " + what + " are" : "copy of " + what + " is") + where;
                }
                case MOVE: return "Undone: " + what + (several ? " are back" : " is back") + left(j);
                case TRASH: return "Undone: " + what + (several ? " are back" : " is back");
                case RENAME: return "Undone: " + what + (several ? " have their old names" : " has its old name") + " again";
                case RESTORE: return "Undone: " + what + (several ? " are" : " is") + " in the trash again";
                default: return "Undone: " + what + (several ? " are gone" : " is gone");
            }
        }
        String again = j.kind == Job.Kind.UNDO ? " again" : "";
        switch (j.of()) {
            case COPY: return (beside(j) ? "A copy of " + what + " made" : what + " copied" + to(j)) + again;
            case MOVE: return what + " moved" + to(j) + again;
            case RENAME: return several || j.secret() || j.firstTarget() == null ? what + " renamed" + again : what + " is now " + name(j.firstTarget()) + again;
            case NEW_FOLDER: return (j.secret() ? "Folder" : "Folder " + what) + " made" + again;
            case NEW_FILE: return (j.secret() ? "File" : "File " + what) + " made" + again;
            case TRASH: return what + (j.canUndo() || j.undone() ? " moved into the trash" + again : " deleted");
            case DELETE: return what + " deleted for good";
            case RESTORE: return what + " brought back" + again;
            default: return what + " done";
        }
    }

    /** Undo: the copies that are in the trash and not gone. */
    private static String left(Job j) {
        return j.binned == 0 ? "" : ". " + Texts.count(j.binned, "copy is", "copies are") + " in the trash";
    }

    /** "3 items couldn't be …" */
    private static String done(Job j) {
        if (j.kind == Job.Kind.UNDO && !j.redo()) return "undone";
        switch (j.of()) {
            case COPY: return "copied";
            case MOVE: return "moved";
            case RENAME: return "renamed";
            case NEW_FOLDER: case NEW_FILE: return "made";
            case TRASH: case DELETE: return "deleted";
            case RESTORE: return "brought back";
            default: return "done";
        }
    }

    // What it asks

    /** The question itself, in one line. */
    public static String title(Question q) {
        switch (q.kind) {
            case EXISTS:
                boolean comes = q.coming.item.folder, there = q.there.item.folder;
                return (comes == there ? "" : there ? "A folder called " : "A file called ") + "“" + q.there.item.name + "” is already there";
            case FOREVER: return q.why == Question.Why.INTO_PRIVATE ? "Nothing stays behind" : q.why == Question.Why.OWN_TRASH ? "This app can't undo that" : "Delete for good?";
            case ROOM: return "There isn't enough room";
            case TOO_BIG: return q.count == 1 ? "One file is too big" : Texts.number(q.count) + " files are too big";
            case FULL: return at(q) + " is full";
            case UNLOCK: return at(q) + " needs you";
            default: return "This doesn't work out";
        }
    }

    /** What there is to know before the answer. */
    public static String text(Job j, Question q) {
        String what = q.count == 1 && q.first != null ? name(q.first) : items(q.count);
        switch (q.kind) {
            case EXISTS: return replaced(q);
            case FOREVER: return forever(q, what, q.count == 1);
            case ROOM:
                return at(q) + " has " + Texts.size(q.free) + " free, and " + Texts.size(q.need) + " are needed. What doesn't fit stays where it is, and nothing is left half done.";
            case TOO_BIG:
                return at(q) + " can't hold a file of more than " + Texts.size(q.free) + ". " + name(q.first)
                        + (q.count == 1 ? "" : " and " + Texts.number(q.count - 1) + " more") + " would be left out.";
            case FULL:
                return (q.need > 0 && q.first != null ? name(q.first) + " needs " + Texts.size(q.need) + ", and " : "")
                        + (q.free >= 0 ? Texts.size(q.free) + " are free" : q.need > 0 && q.first != null ? "there is no room left" : "There is no room left") + ". Nothing is lost, and nothing is half done. Make some room, and it goes on from here.";
            case UNLOCK: return q.cause != null && q.cause.getMessage() != null ? q.cause.getMessage() : "The place is locked.";
            default: return Texts.count(q.count, "item", "items") + " in a row couldn't be " + done(j) + ". Something bigger may be wrong with the place.";
        }
    }

    private static String at(Question q) {
        return placeName(q.source);
    }

    private static String placeName(String source) {
        try {
            return Sources.get(source).name();
        } catch (IOException e) {
            return "The place";
        }
    }

    private static String forever(Question q, String what, boolean one) {
        switch (q.why) {
            case INTO_PRIVATE:
                return "The files are encrypted in the vault and checked there. Then they are deleted here for good, without the trash. Flash storage can keep remains of deleted files for a while, which special tools may find.";
            case OWN_TRASH: return at(q) + " has a trash of its own, and " + what + (one ? " goes" : " go") + " there. Only " + at(q) + " itself can bring " + (one ? "it" : "them") + " back.";
            case IN_TRASH: return what + (one ? " is" : " are") + " in the trash already. Deleted there, nothing can bring " + (one ? "it" : "them") + " back.";
            case NO_TRASH: return at(q) + " has no trash. " + what + " would be gone for good, and nothing can bring " + (one ? "it" : "them") + " back.";
            default: return what + " would be gone for good, and nothing can bring " + (one ? "it" : "them") + " back.";
        }
    }

    /** What happens with the one that is there if the other one takes its place. */
    private static String replaced(Question q) {
        if (q.forever) {
            return q.why == Question.Why.OWN_TRASH ? "If you replace it, the old one goes to the trash of " + at(q) + ", and this app can't bring it back."
                    : "If you replace it, the old one is gone for good, because there is no trash.";
        }
        return "If you replace it, the old one goes into the trash, and undo brings it back.";
    }

    // What went wrong

    /** One sentence about one item, for the user. */
    public static String why(Problem p) {
        if (p.why == Problem.Why.FOLDERS_STAY) {
            return placeName(p.source) + " has damaged spots. Its folders stay, because they may hold files that it no longer shows. Copying from there is safer than moving.";
        }
        return why(p.why, p.to, p.detail);
    }

    /** The same about what became of an item, or null if there is nothing to say. */
    public static String why(Ops.Result r) {
        return r.why == null && r.done ? null : why(r.why == null ? Problem.Why.EXISTS : r.why, r.to, r.detail);
    }

    private static String why(Problem.Why why, String to, String detail) {
        // What a place says about its own trouble is made for the user.
        if (detail != null && why.ordinal() <= Problem.Why.UNSUPPORTED.ordinal()) return detail;
        switch (why) {
            case NOT_FOUND: return "It isn't there any more.";
            case DENIED: return "That isn't allowed in this place.";
            case LOCKED: return "The place is locked.";
            case EXISTS: return "Something with this name is already there.";
            case NO_SPACE: return "There isn't enough room.";
            case TOO_BIG: return "The place can't hold a file this big.";
            case BAD_NAME: return "The place doesn't take this name.";
            case OFFLINE: return "The place can't be reached.";
            case SIGN_IN: return "The place wants you to sign in again.";
            case DAMAGED: return "The file is damaged.";
            case UNSUPPORTED: return "The place can't do that.";
            case CHANGED: return "It was changed in the meantime, so it stays as it is.";
            case CHECK_FAILED: return "The copy wasn't the same as the original, so it was deleted again. The original is still there.";
            case INTO_ITSELF: return "A folder can't go into itself.";
            case LINK: return "It is a link, and a link can't go to another place.";
            case LAST_COPY: return "Maybe no other copy is left, so this one stays.";
            case ORIGINAL_STAYS: return "It was copied, but the original couldn't be deleted. Both are there now.";
            case HOLDS_TRASH: return "The trash lies in this folder, so it stays.";
            case TOO_DEEP: return "It lies in too many folders inside each other.";
            case NO_TRASH: return "There is no trash in this place, so it stays.";
            case NO_FOLDER: return "The folder that it was in isn't there any more, so it stays in the trash.";
            case NOT_WHOLE: return "Not everything in the folder could be copied, so all of it is still there.";
            case NOT_LISTED: return "It wasn't in the list when the task began, so it wasn't copied. Try again to copy it.";
            case KEPT_BOTH: return "Something else has this name now, so both are there.";
            case KEPT_CHANGED: return "It was changed since then, or its original was, so it stays as it is.";
            case ALREADY_GONE: return "It wasn't there any more.";
            case NEW_NAME: return to == null ? "The place doesn't take its name, so it got the closest one." : "The place doesn't take its name, so it is now " + name(to) + ".";
            case NOT_EMPTY: return "Something new came into the folder in the meantime, so the folder is still there.";
            case SAME_FILE: return "Both paths lead to the same file, so there was nothing to do.";
            case OWN_TRASH: return "It is in the trash of the place itself. Only the place's own app can bring it back.";
            case LEFT_OUT: return "Some of it was left out, so the folder is still there.";
            case STILL_IN_TRASH: return "The originals are in the trash of the place that they came from. To be rid of them, empty it there.";
            case WAS_CHANGING: return "Something wrote to it all the time, so the copy may be damaged. Copy it again when it is at rest.";
            case NOT_SAME: return "The original may not be the same any more, so this copy is in the trash.";
            case UNREAD: return "This copy is in the trash. Comparing it with the original first would have taken long.";
            default: return detail != null ? detail : "That didn't work.";
        }
    }
}
