package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileSource;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** What the user asks for, what he is asked, and what comes out. */
public final class OpsTest {
    private final World w = new World();
    private final String a = w.a.id(), b = w.b.id();

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private Job done(Job job) throws InterruptedException {
        w.finish(job);
        Check.same(Job.State.DONE, job.state(), World.story(job));
        return job;
    }

    private void is(String files, String... bin) {
        Check.same(files, w.files(), World.story(w));
        Check.same(Arrays.asList(bin), w.bin(), World.story(w));
    }

    private void undo(Job job) throws InterruptedException {
        Check.that(job.canUndo(), "can be undone: " + World.story(job));
        done(w.ops.undo(job));
    }

    private static String show(Question.Side s) {
        return s.source + s.item.path + (s.item.folder ? "/" : " " + s.item.size) + " @" + s.item.modified;
    }

    private static List<Problem.Why> whys(Job job) {
        return job.problems().stream().map(p -> p.why).collect(Collectors.toList());
    }

    // Conflicts

    @Test
    public void asksWithBothSidesAndHowManyFollow() throws Exception {
        w.a.file("/in/x.txt", "new", 50_000).file("/in/y.txt", "newer", 60_000).file("/in/z.txt", "z", 1000).time("/in", 70_000);
        w.b.file("/out/in/x.txt", "old x", 30_000).file("/out/in/y.txt", "old y!", 40_000).time("/out/in", 80_000);
        w.user = q -> q.coming.item.folder ? Choice.MERGE : Choice.SKIP;
        done(w.ops.copy(a, list("/in"), b, "/out"));
        Check.same(3, w.asked.size());
        Check.same(a + "/in/ @70000", show(w.asked.get(0).coming));
        Check.same(b + "/out/in/ @80000", show(w.asked.get(0).there));
        Check.same(0, w.asked.get(0).more, "folders and files are asked about separately");
        Check.same(a + "/in/x.txt 3 @50000", show(w.asked.get(1).coming));
        Check.same(b + "/out/in/x.txt 5 @30000", show(w.asked.get(1).there));
        Check.same(1, w.asked.get(1).more);
        Check.same(a + "/in/y.txt 5 @60000", show(w.asked.get(2).coming));
        Check.same(0, w.asked.get(2).more);
        for (Question q : w.asked) {
            Check.same(Question.Kind.EXISTS, q.kind);
            Check.that(!q.forever, "what is replaced goes to the trash");
        }
        is("a/in/x.txt=new, a/in/y.txt=newer, a/in/z.txt=z, b/out/in/x.txt=old x, b/out/in/y.txt=old y!, b/out/in/z.txt=z");
        w.close();
    }

    private void answer(Choice c, String files, String... bin) throws Exception {
        World w = new World();
        w.a.file("/in/equal", "one", 50_000).file("/in/older", "two", 50_000).file("/in/newer", "three", 50_000);
        w.b.file("/out/equal", "eno", 51_000).file("/out/older", "2", 90_000).file("/out/newer", "3", 30_000);
        w.user = q -> c;
        w.all = true;
        Map<String, String> before = w.tree();
        Job job = w.finish(w.ops.copy(w.a.id(), list("/in/equal", "/in/older", "/in/newer"), w.b.id(), "/out"));
        Check.same(1, w.asked.size(), c + ": one answer for all");
        Check.same(2, w.asked.get(0).more, c.name());
        Check.same(files, w.files().substring(w.files().indexOf("b/")), c + World.story(w));
        Check.same(Arrays.asList(bin), w.bin(), c.name());
        if (job.canUndo()) w.finish(w.ops.undo(job));
        Check.same(before, w.tree(), c + " and undo");
        w.close();
    }

    @Test
    public void oneAnswerHoldsForAllTheOthers() throws Exception {
        answer(Choice.REPLACE, "b/out/equal=one, b/out/newer=three, b/out/older=two", "2", "3", "eno");
        answer(Choice.KEEP_BOTH, "b/out/equal=eno, b/out/equal (1)=one, b/out/newer=3, b/out/newer (1)=three, b/out/older=2, b/out/older (1)=two");
        answer(Choice.SKIP, "b/out/equal=eno, b/out/newer=3, b/out/older=2");
        answer(Choice.NEWER, "b/out/equal=eno, b/out/newer=three, b/out/older=2", "3");
        answer(Choice.DIFFERENT, "b/out/equal=eno, b/out/newer=three, b/out/older=two", "2", "3");
        answer(Choice.STOP, "b/out/equal=eno, b/out/newer=3, b/out/older=2");
    }

    @Test
    public void aFileMeetsAFolder() throws Exception {
        for (Choice c : new Choice[] {Choice.KEEP_BOTH, Choice.SKIP, Choice.REPLACE}) {
            World w = new World();
            w.a.file("/in/x/inner", "1", 1000).file("/in/y", "2", 2000);
            w.b.file("/out/x", "file", 3000).file("/out/y/deep/inner", "folder", 4000);
            w.user = q -> c;
            Map<String, String> before = w.tree();
            Job job = w.finish(w.ops.move(w.a.id(), list("/in/x", "/in/y"), w.b.id(), "/out"));
            Check.same(2, w.asked.size());
            Check.that(!w.asked.get(0).choices.contains(Choice.MERGE), "a file can't be merged with a folder");
            Check.same(c == Choice.KEEP_BOTH ? "a/in/, b/out/x=file, b/out/x (1)/inner=1, b/out/y (1)=2, b/out/y/deep/inner=folder"
                    : c == Choice.SKIP ? "a/in/x/inner=1, a/in/y=2, b/out/x=file, b/out/y/deep/inner=folder"
                    : "a/in/, b/out/x/inner=1, b/out/y=2", w.files(), c + World.story(w));
            Check.same(c == Choice.REPLACE ? list("file", "folder") : list(), w.bin(), c.name());
            if (c != Choice.SKIP) w.finish(w.ops.undo(job));
            Check.same(before, w.tree(), c + " and undo");
            w.close();
        }
    }

    @Test
    public void wholeFoldersCanBeReplacedOrKeptBeside() throws Exception {
        w.a.file("/in/new", "1", 1000);
        w.b.file("/out/in/old", "2", 2000);
        w.user = q -> Choice.KEEP_BOTH;
        Job beside = done(w.ops.copy(a, list("/in"), b, "/out"));
        is("a/in/new=1, b/out/in (1)/new=1, b/out/in/old=2");
        undo(beside);
        w.user = q -> Choice.REPLACE;
        Job instead = done(w.ops.copy(a, list("/in"), b, "/out"));
        is("a/in/new=1, b/out/in/new=1", "2");
        undo(instead);
        is("a/in/new=1, b/out/in/old=2");
        w.close();
    }

    @Test
    public void nothingIsReplacedForGoodWithoutAWord() throws Exception {
        w.b.cannot(Can.MOVE);
        w.a.file("/in/x", "new", 5000).file("/in/f/y", "1", 1000);
        w.b.file("/out/x", "old", 3000).file("/out/f/z", "2", 2000);
        w.user = q -> {
            Check.that(q.forever, "it has to say that the old one is gone for good");
            if (!q.coming.item.folder) return Choice.REPLACE;
            Check.that(!q.choices.contains(Choice.REPLACE), "a whole folder is never replaced for good");
            return Choice.MERGE;
        };
        Job job = done(w.ops.copy(a, list("/in/x", "/in/f"), b, "/out"));
        is("a/in/f/y=1, a/in/x=new, b/out/f/y=1, b/out/f/z=2, b/out/x=new");
        undo(job);
        is("a/in/f/y=1, a/in/x=new, b/out/f/z=2");
        w.close();
    }

    @Test
    public void aFileThatComesMeanwhileIsKept() throws Exception {
        w.a.file("/in/x", "mine", 5000);
        w.b.folder("/out");
        w.ops.listen(new Ops.Listener() {
            @Override
            public void job(Job job) {
                if (job.state() == Job.State.RUNNING && !w.b.has("/out/x")) w.b.file("/out/x", "somebody else's", 6000);
            }
        });
        Job job = done(w.ops.copy(a, list("/in/x"), b, "/out"));
        is("a/in/x=mine, b/out/x=somebody else's, b/out/x (1)=mine");
        Check.same(list("KEPT_BOTH"), whys(job).stream().map(Enum::name).collect(Collectors.toList()));
        undo(job);
        is("a/in/x=mine, b/out/x=somebody else's");
        w.close();
    }

    // Where something can't go

    @Test
    public void copiesBesideItself() throws Exception {
        w.a.file("/in/photo.jpg", "p", 1000).file("/in/f/x", "x", 2000);
        Job one = done(w.ops.copy(a, list("/in/photo.jpg", "/in/f"), a, "/in"));
        done(w.ops.copy(a, list("/in/photo.jpg"), a, "/in"));
        Check.same(0, w.asked.size(), "nobody asks about that");
        is("a/in/f (1)/x=x, a/in/f/x=x, a/in/photo (1).jpg=p, a/in/photo (2).jpg=p, a/in/photo.jpg=p");
        undo(one);
        is("a/in/f/x=x, a/in/photo (2).jpg=p, a/in/photo.jpg=p");
        Job nothing = done(w.ops.move(a, list("/in/photo.jpg"), a, "/in"));
        Check.same(0, nothing.failed(), "moving it to where it is does nothing");
        is("a/in/f/x=x, a/in/photo (2).jpg=p, a/in/photo.jpg=p");
        w.close();
    }

    @Test
    public void notIntoItself() throws Exception {
        w.a.file("/in/f/x", "x", 1000).folder("/in/f/g");
        for (Job job : Arrays.asList(w.ops.copy(a, list("/in/f"), a, "/in/f"), w.ops.move(a, list("/in/f"), a, "/in/f/g"),
                w.ops.rename(a, Collections.singletonMap("/in/f", "/in/f/g/f")))) {
            w.finish(job);
            Check.same(Job.State.FAILED, job.state());
            Check.same(Collections.singletonList(Problem.Why.INTO_ITSELF), whys(job));
        }
        is("a/in/f/g/, a/in/f/x=x");
        Check.same(0, w.ops.move(a, list("/in/f"), a, "/in").problems().size());
        w.close();
    }

    @Test
    public void oneBadItemDoesNotStopTheOthers() throws Exception {
        w.a.file("/in/1", "1", 1000).file("/in/2", "2", 2000).file("/in/3/x", "3", 3000).file("/in/3/y", "4", 3000).file("/in/4/z", "5", 5000).folder("/out");
        w.a.unreadable.addAll(list("/in/2", "/in/3/x", "/in/4"));
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in/1", "/in/2", "/in/3", "/in/4", "/in/gone"), b, "/"));
        is("a/in/2=2, a/in/3/x=3, a/in/4/z=5, a/out/, b/1=1, b/3/y=4");
        Check.same("[DENIED /in/2, DENIED /in/3/x, DENIED /in/4, NOT_FOUND /in/gone]",
                job.problems().stream().map(p -> p.why + " " + p.path).sorted().collect(Collectors.toList()).toString());
        Check.same(4, job.failed());
        w.a.unreadable.clear();
        Job again = done(w.ops.retry(job));
        is("a/in/, a/out/, b/1=1, b/2=2, b/3/x=3, b/3/y=4, b/4/z=5");
        Check.same(1, again.failed(), "what isn't there can't come");
        undo(again);
        undo(job);
        Check.same(before, w.tree());
        w.close();
    }

    // Delete and restore

    @Test
    public void restoresFromTheTrash() throws Exception {
        w.a.file("/in/f/x", "x", 1000).file("/in/f/y", "y", 2000).file("/in/z", "z", 3000);
        done(w.ops.trash(a, list("/in/f/x")));
        done(w.ops.trash(a, list("/in/f")));
        done(w.ops.trash(a, list("/in/z")));
        w.a.file("/in/z", "new z", 9000);
        is("a/in/z=new z", "x", "y", "z");
        List<Trash.Item> items = trash(w.a);
        Check.same("[/in/f, /in/f/x, /in/z]", items.stream().map(i -> i.was).sorted().collect(Collectors.toList()).toString());
        for (Trash.Item i : items) Check.that(Math.abs(i.deleted - System.currentTimeMillis()) < 60_000, "knows when it was deleted");
        w.user = q -> Choice.KEEP_BOTH;
        Job back = done(w.ops.restore(items));
        Check.same(1, w.asked.size(), "only about the name that is taken");
        is("a/in/f/x=x, a/in/f/y=y, a/in/z=new z, a/in/z (1)=z");
        Check.that(w.trash().isEmpty(), "nothing stays in the trash: " + w.trash());
        undo(back);
        is("a/in/z=new z", "x", "y", "z");
        Check.same(3, trash(w.a).size());
        w.close();
    }

    private static List<Trash.Item> trash(FileSource s) throws Exception {
        return Trash.list(s, "/", new Halt());
    }

    @Test
    public void deletesForGoodOnlyAfterAWord() throws Exception {
        w.a.file("/in/x", "x", 1000).file("/in/y", "y", 1000).file("/in/z", "z", 1000);
        w.b.cannot(Can.MOVE).file("/x", "b", 1000);
        w.user = q -> Choice.STOP;
        w.finish(w.ops.delete(a, list("/in/x", "/in/y"), false));
        w.finish(w.ops.trash(b, list("/x")));
        is("a/in/x=x, a/in/y=y, a/in/z=z, b/x=b");
        Check.same("[FOREVER ASKED 2 /in/x, FOREVER NO_TRASH 1 /x]",
                w.asked.stream().map(q -> q.kind + " " + q.why + " " + q.count + " " + q.first).collect(Collectors.toList()).toString());
        Check.same(0, w.ops.jobs().size(), "jobs that did nothing aren't kept");
        w.user = q -> Choice.GO_ON;
        Job job = done(w.ops.delete(a, list("/in/x", "/in/y"), false));
        Check.that(!job.canUndo(), "and it can't be undone");
        done(w.ops.trash(b, list("/x")));
        w.asked.clear();
        done(w.ops.delete(a, list("/in/z"), true));
        Check.same(0, w.asked.size(), "asks only once");
        is("a/in/");
        w.close();
    }

    @Test
    public void emptiesTheTrash() throws Exception {
        w.a.file("/in/x", "x", 1000).file("/in/f/y", "y", 1000);
        done(w.ops.trash(a, list("/in/x", "/in/f")));
        w.user = q -> Choice.GO_ON;
        List<String> paths = trash(w.a).stream().map(i -> i.item.path).collect(Collectors.toList());
        Job job = done(w.ops.delete(a, paths, false));
        Check.same(Question.Why.IN_TRASH, w.asked.get(0).why);
        Check.that(!job.canUndo(), "what was in the trash is gone for good");
        is("a/in/");
        Check.that(w.trash().isEmpty(), "nothing stays behind: " + w.trash());
        w.close();
    }

    @Test
    public void theTrashItselfStays() throws Exception {
        w.a.file("/in/x", "x", 1000);
        done(w.ops.trash(a, list("/in/x")));
        Job job = w.finish(w.ops.trash(a, list("/.thorfiles")));
        Check.same(Collections.singletonList(Problem.Why.HOLDS_TRASH), whys(job));
        is("a/in/", "x");
        w.close();
    }

    // Names

    @Test
    public void renamesManyAtOnce() throws Exception {
        w.a.file("/r/1", "one", 1000).file("/r/2", "two", 2000).file("/r/3", "three", 3000).file("/r/4", "four", 4000).file("/r/5", "five", 5000);
        Map<String, String> names = new LinkedHashMap<>();
        names.put("/r/1", "/r/2");
        names.put("/r/2", "/r/1");
        names.put("/r/3", "/r/4");
        names.put("/r/4", "/r/new/6");
        w.user = q -> Choice.KEEP_BOTH;
        Map<String, String> before = w.tree();
        Job job = done(w.ops.rename(a, names));
        Check.same(0, w.asked.size(), "a name that is given away in the same step is free");
        is("a/r/1=two, a/r/2=one, a/r/4=three, a/r/5=five, a/r/new/6=four");
        undo(job);
        Check.same(before, w.tree());
        Job taken = done(w.ops.rename(a, Collections.singletonMap("/r/1", "/r/5")));
        Check.same(1, w.asked.size(), "a name that somebody has is asked about");
        is("a/r/2=two, a/r/3=three, a/r/4=four, a/r/5=five, a/r/5 (1)=one");
        undo(taken);
        Check.same(before, w.tree());
        w.close();
    }

    @Test
    public void makesNewThings() throws Exception {
        w.a.folder("/in");
        Job folder = done(w.ops.newFolder(a, "/in/new/deep"));
        Job file = done(w.ops.newFile(a, "/in/new/note.txt"));
        is("a/in/new/deep/, a/in/new/note.txt=");
        Job second = w.finish(w.ops.newFile(a, "/in/new/note.txt"));
        Check.same(Collections.singletonList(Problem.Why.EXISTS), whys(second));
        w.a.file("/in/new/note.txt", "written since", 5000);
        undo(file);
        is("a/in/new/deep/, a/in/new/note.txt=written since");
        undo(folder);
        is("a/in/new/note.txt=written since");
        w.close();
    }
}
