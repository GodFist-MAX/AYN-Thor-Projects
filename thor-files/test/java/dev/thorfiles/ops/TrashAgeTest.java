package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** The days that things stay in the trash count with a clock that nobody can set. */
public final class TrashAgeTest {
    private static final long DAY = 24 * 3_600_000, NOW = 1_798_886_694_057L, MONTH = 30 * DAY;

    private static Trash.Item item(String bundle) {
        return new Trash.Item("card", new FileItem(Trash.home("/") + "/" + bundle + "/1/x", false, false, 1, 1000), "/x", Trash.time(bundle));
    }

    /** Right, ahead for a game, years ago after an empty battery, and something that no clock has made. */
    private static final List<Trash.Item> ALL = Arrays.asList(item("20270102T104454057Z-" + NOW), item("20370102T104454057Z-" + (NOW + 3650 * DAY)),
            item("19700101T000012000Z-12000"), item("something else"));

    private static int over(File folder, List<Trash.Item> all, long now) {
        return new TrashAge(folder).over("card", all, now, MONTH).size();
    }

    @Test
    public void countsFromTheFirstLook() {
        File folder = Lab.own();
        Check.same(0, over(folder, ALL, NOW));
        Check.same(0, over(folder, ALL, NOW + MONTH - 1));
        Check.same(4, over(folder, ALL, NOW + MONTH));
        Lab.drop(folder);
    }

    @Test
    public void whatCameLaterStaysLonger() {
        File folder = Lab.own();
        over(folder, ALL.subList(0, 2), NOW);
        over(folder, ALL, NOW + 10 * DAY);
        List<Trash.Item> over = new TrashAge(folder).over("card", ALL, NOW + MONTH, MONTH);
        Check.same(ALL.subList(0, 2), over);
        Check.same(4, over(folder, ALL, NOW + 10 * DAY + MONTH));
        Lab.drop(folder);
    }

    /** Another card changes nothing for one that isn't in. After a year, nobody remembers it any more. */
    @Test
    public void aCardThatIsAway() {
        File folder = Lab.own();
        over(folder, ALL, NOW);
        TrashAge age = new TrashAge(folder);
        for (int month = 1; month < 12; month++) {
            age.over("other", Collections.singletonList(item("20270102T104454057Z-" + month)), NOW + month * MONTH, MONTH);
        }
        Check.same(4, over(folder, ALL, NOW + 12 * MONTH));
        age.over("other", ALL, NOW + 13 * MONTH, MONTH);
        Check.same(0, over(folder, ALL, NOW + 13 * MONTH));
        Lab.drop(folder);
    }

    /** What nobody can read or write down counts anew. That is too long rather than too short. */
    @Test
    public void nothingIsKnown() throws Exception {
        File folder = Lab.own();
        over(folder, ALL, NOW);
        byte[] whole = Files.readAllBytes(new File(folder, "trash").toPath());
        Files.write(new File(folder, "trash").toPath(), Arrays.copyOf(whole, whole.length / 2));
        Check.same(0, over(folder, ALL, NOW + MONTH));
        Check.same(4, over(folder, ALL, NOW + 2 * MONTH));
        Lab.drop(folder);
        Check.same(0, over(new File(folder, "nowhere"), ALL, NOW));
    }

    @Test
    public void aTimeThatGoesBack() {
        File folder = Lab.own();
        over(folder, ALL, NOW + 365 * DAY);
        Check.same(0, over(folder, ALL, NOW));
        Check.same(4, over(folder, ALL, NOW + MONTH));
        Lab.drop(folder);
    }

    /** With a real trash: what was brought back is forgotten, and what expires is gone for good. */
    @Test
    public void inTheTrash() throws Exception {
        World w = new World();
        w.a.file("/a", "a", 1000).file("/b", "b", 1000);
        w.finish(w.ops.trash(w.a.id(), Collections.singletonList("/a")));
        Job b = w.finish(w.ops.trash(w.a.id(), Collections.singletonList("/b")));
        File folder = Lab.own();
        TrashAge age = new TrashAge(folder);
        List<Trash.Item> all = Trash.list(w.a, "/", Stop.NEVER);
        Check.same(0, age.over(w.a.id(), all, NOW, MONTH).size());
        w.finish(w.ops.undo(b));
        all = Trash.list(w.a, "/", Stop.NEVER);
        List<Trash.Item> over = age.over(w.a.id(), all, NOW + MONTH, MONTH);
        Check.same("[/a]", over.stream().map(i -> i.was).collect(Collectors.toList()).toString());
        w.finish(w.ops.expire(over));
        Check.same("a/b=b", w.files());
        Check.same("[]", w.bin().toString());
        Lab.drop(folder);
        w.close();
    }
}
