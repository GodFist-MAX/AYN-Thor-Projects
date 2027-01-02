package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class PhrasesTest {
    private final World w = new World();

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private void says(String title, String undone, Job job) throws Exception {
        w.finish(job);
        Check.same(title, Phrases.title(job));
        Check.same(title, Phrases.end(job));
        if (undone == null) return;
        Job undo = w.finish(w.ops.undo(job));
        Check.same(undone, Phrases.title(undo));
        Check.same(title + " again", Phrases.title(w.finish(w.ops.undo(undo))));
    }

    @Test
    public void whatCameOfIt() throws Exception {
        String a = w.a.id(), b = w.b.id();
        w.a.file("/in/one.txt", "1", 1000).file("/in/two.txt", "2", 2000);
        w.b.folder("/Movies");
        says("“one.txt” copied to “Movies”", "Undone: the copy of “one.txt” is gone", w.ops.copy(a, list("/in/one.txt"), b, "/Movies"));
        says("2 items copied to " + w.b.name(), "Undone: the copies of 2 items are gone", w.ops.copy(a, list("/in/one.txt", "/in/two.txt"), b, "/"));
        says("“two.txt” moved to “Movies”", "Undone: “two.txt” is back", w.ops.move(a, list("/in/two.txt"), b, "/Movies"));
        says("“one.txt” is now “uno.txt”", "Undone: “one.txt” has its old name again", w.ops.rename(a, Collections.singletonMap("/in/one.txt", "/in/uno.txt")));
        says("Folder “new” made", "Undone: “new” is gone", w.ops.newFolder(a, "/in/new"));
        says("“uno.txt” moved into the trash", "Undone: “uno.txt” is back", w.ops.trash(a, list("/in/uno.txt")));
        w.user = q -> Choice.GO_ON;
        says("“new” deleted for good", null, w.ops.delete(a, list("/in/new"), false));
        w.close();
    }

    @Test
    public void aCopyBesideItsOriginal() throws Exception {
        w.a.file("/in/one.txt", "1", 1000);
        says("A copy of “one.txt” made", "Undone: the copy of “one.txt” is gone", w.ops.copy(w.a.id(), list("/in/one.txt"), w.a.id(), "/in"));
        w.close();
    }

    @Test
    public void whatWentWrong() throws Exception {
        w.a.file("/in/one.txt", "1", 1000).file("/in/two.txt", "2", 2000);
        w.b.folder("/out");
        w.b.broken.add("one.txt");
        Job one = w.finish(w.ops.move(w.a.id(), list("/in/one.txt"), w.b.id(), "/out"));
        Check.same("“one.txt”: The copy wasn't the same as the original, so it was deleted again. The original is still there.", Phrases.end(one));
        w.b.broken.add("two.txt");
        Job both = w.finish(w.ops.move(w.a.id(), list("/in/one.txt", "/in/two.txt"), w.b.id(), "/out"));
        Check.same("2 items couldn't be moved.", Phrases.end(both));
        Job itself = w.finish(w.ops.copy(w.a.id(), list("/in"), w.a.id(), "/in"));
        Check.same("“in”: A folder can't go into itself.", Phrases.end(itself));
        w.close();
    }

    @Test
    public void whatOnlyBeganDoesNotCountAsDone() throws Exception {
        w.a.file("/in/one.txt", "12345", 1000);
        w.b.folder("/out");
        w.room(2);
        w.user = q -> q.kind == Question.Kind.ROOM ? Choice.GO_ON : Choice.STOP;
        Job full = w.finish(w.ops.copy(w.a.id(), list("/in"), w.b.id(), "/out"));
        Check.same(Job.State.STOPPED, full.state());
        Check.same("Copying “in” to “out”", Phrases.title(full));
        Check.same("Stopped. What is done can be undone.", Phrases.end(full), "the folder is there");
        Check.same("Undone: the copy of “in” is gone", Phrases.end(w.finish(w.ops.undo(full))));
        Check.that(!w.b.has("/out/in"), "the folder is gone again");
        w.b.broken.add("one.txt");
        w.b.room = 1L << 40;
        Job one = w.finish(w.ops.move(w.a.id(), list("/in/one.txt"), w.b.id(), "/out"));
        Check.same("Moving “one.txt” to “out”", Phrases.title(one));
        w.close();
    }

    @Test
    public void noNamesFromAPrivatePlace() throws Exception {
        w.a.file("/in/diary.txt", "1", 1000);
        w.b.folder("/secret").can(Can.PRIVATE);
        w.user = q -> Choice.GO_ON;
        Job in = w.finish(w.ops.copy(w.a.id(), list("/in/diary.txt"), w.b.id(), "/secret"));
        Check.same("1 item copied into a private place", Phrases.end(in));
        Job out = w.finish(w.ops.copy(w.b.id(), list("/secret/diary.txt"), w.a.id(), "/"));
        Check.same("1 item copied out of a private place", Phrases.end(out));
        Check.same("1 item renamed", Phrases.end(w.finish(w.ops.rename(w.b.id(), Collections.singletonMap("/secret/diary.txt", "/secret/mine.txt")))));
        Check.same("Folder made", Phrases.end(w.finish(w.ops.newFolder(w.b.id(), "/secret/new"))));
        w.b.cannot(Can.WRITE);
        for (Job j : w.ops.jobs()) {
            Check.that(j.secret(), "it says itself that it is secret");
            for (String s : list("diary", "mine", "secret", "new")) Check.that(!Phrases.line(j).contains(s) && !Phrases.title(j).contains("“" + s), Phrases.line(j));
        }
        w.close();
    }
}
