package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Two places where a file goes for good, and nobody looks whether it is still the one that was meant. */
public final class ReviewLastLookTest {
    private static Way like(MemorySource s, String path) {
        return Way.of(s.id(), path).like(new FileItem(path, false, false, s.data(path).length, s.time(path)));
    }

    /**
     * Copies that the search has found go by the size and the date that they had then. An emulator that saves into a new file
     * and renames it over the old one leaves the old date, as Android does it, and its saves always have the same size.
     */
    @Test
    public void aCopyThatWasPlayedOnSince() throws Exception {
        World w = new World();
        w.a.cannot(Can.MOVE);
        w.a.file("/1.mcd", "level 1", 50_000).file("/2.mcd", "level 1", 50_000);
        Ops.Same same = new Ops.Same(Collections.singletonList(like(w.a, "/1.mcd")), Collections.singletonList(like(w.a, "/2.mcd")));
        w.a.file("/2.mcd", "level 9", 50_000);
        w.user = q -> Choice.GO_ON;
        Job job = w.finish(w.ops.dropCopies(Collections.singletonList(same)));
        Check.that(w.contents().contains("level 9"), "gone for good, and the job says that it was one of two same files: " + w.files() + World.story(job));
        w.close();
    }

    /** The card is pulled while an original is deleted that is in the vault now. Another device writes a new file with its name. */
    @Test
    public void somethingElseWithTheNameOfTheOriginal() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int point = 1; ; point++) {
            World w = new World();
            w.a.file("/in/diary.txt", "secret", 50_000);
            w.b.folder("/vault").can(Can.PRIVATE);
            // As the vault does it: a file loses its name before it loses its bytes.
            w.ops.remover((from, item, stop) -> {
                String half = FilePath.join(FilePath.parent(item.path), ".wiped-1");
                from.move(item.path, half, stop);
                from.delete(half, stop);
            });
            w.user = q -> Choice.GO_ON;
            boolean[] out = {false};
            w.script.at(point, () -> {
                out[0] = true;
                w.a.offline = true;
            });
            Job job = w.ops.move(w.a.id(), Collections.singletonList("/in/diary.txt"), w.b.id(), "/vault");
            w.until(() -> job.state() == Job.State.OFFLINE || job.state().ended());
            if (!out[0]) {
                w.close();
                break;
            }
            boolean free = !w.a.has("/in/diary.txt");
            if (w.a.has("/in/.wiped-1")) w.a.remove("/in/.wiped-1");
            w.a.file("/in/diary.txt", "a new one", 90_000);
            w.a.offline = false;
            w.ops.poke();
            w.rest();
            if (!w.contents().contains("a new one")) bad.add(point + (free ? "" : " (the old one was still there)"));
            w.close();
        }
        Check.same(Collections.emptyList(), bad, "points at which the new file is deleted for good");
    }
}
