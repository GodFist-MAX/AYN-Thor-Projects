package dev.thorfiles.ops.screens;

import dev.thorfiles.app.Deck;
import dev.thorfiles.ops.Choice;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Question;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Overlay;

/** All questions of a job but the one about two files with the same name, which has {@link ConflictBox}. */
final class Questions {
    private Questions() {
    }

    static Overlay box(Board board, Job j, Question q) {
        boolean[] all = {false};
        // Before the work begins, leaving the question means not to do it. In the middle of it, the job waits.
        boolean before = q.kind == Question.Kind.FOREVER || q.kind == Question.Kind.ROOM || q.kind == Question.Kind.TOO_BIG;
        Ask a = new Ask(Phrases.title(q)).icon(icon(q)).text(Phrases.text(j, q));
        if (q.choices.contains(Choice.SKIP)) {
            a.toggle(q.kind == Question.Kind.FULL ? "The same for everything else that doesn't fit" : "The same for everything else that is locked", false, b -> all[0] = b);
        }
        for (Choice c : q.choices) {
            Runnable run = () -> board.answer(j, q, c, all[0]);
            switch (c) {
                case GO_ON:
                    if (q.kind == Question.Kind.FOREVER && q.why != Question.Why.INTO_PRIVATE) a.danger(goOn(j, q), run);
                    else a.main(goOn(j, q), run);
                    break;
                case RETRY: a.main("Try again", run); break;
                case SKIP: a.button("Leave it out", run); break;
                case STOP: if (!before) a.button("Stop", run); break;
                default:
            }
        }
        if (q.kind == Question.Kind.ROOM || q.kind == Question.Kind.FULL) a.button("Open the trash", () -> Deck.openTool(Bin.ID));
        if (before && q.kind != Question.Kind.ROOM) a.cancel("Cancel").onCancel(() -> board.answer(j, q, Choice.STOP, false));
        else if (before) a.button("Cancel", () -> board.answer(j, q, Choice.STOP, false)).cancel("Later");
        else a.cancel("Later");
        return a.onClose(() -> board.gone(j, q));
    }

    private static Icon icon(Question q) {
        switch (q.kind) {
            case FOREVER: return q.why == Question.Why.INTO_PRIVATE ? Icons.LOCK : Icons.TRASH;
            case UNLOCK: return Icons.LOCK;
            case ROOM: case TOO_BIG: case FULL: return Icons.STORAGE;
            default: return Icons.WARNING;
        }
    }

    private static String goOn(Job j, Question q) {
        switch (q.kind) {
            case FOREVER: return q.why == Question.Why.INTO_PRIVATE ? "Move them" : q.why == Question.Why.OWN_TRASH ? "Delete" : "Delete for good";
            case ROOM: return "Begin anyway";
            case TOO_BIG: return j.count() == 1 && q.count == 1 ? "Go on without it" : "Leave them out";
            default: return "Go on";
        }
    }
}
