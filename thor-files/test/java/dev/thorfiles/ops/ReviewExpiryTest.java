package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;

/** Written for the review: from when on something counts as being in the trash, if the clock was wrong when it came there. */
public final class ReviewExpiryTest {
    private static final long DAY = 24 * 3_600_000, NOW = 1_798_886_694_057L;

    private static Trash.Item item(String bundle) {
        return new Trash.Item("a", new FileItem(Trash.home("/") + "/" + bundle + "/1/x", false, false, 1, 1000), "/x", Trash.time(bundle));
    }

    /** After an empty battery the clock is years behind until the device finds a network. The numbers of the jobs go on. */
    @Test
    public void deletedWhileTheClockWasBehind() {
        Trash.Item i = item("20230101T000012000Z-" + NOW);
        Check.same(NOW, i.since(), "what was deleted a moment ago counts as " + (NOW - i.since()) / DAY + " days old");
        Check.same(1_672_531_212_000L, i.deleted, "the date that the trash shows");
    }

    /** The numbers stay ahead for good. Nobody wants to see a date in the future because of that. */
    @Test
    public void deletedAfterTheClockWasAhead() {
        Trash.Item i = item("20270102T104454057Z-" + (NOW + 400 * DAY));
        Check.same(NOW, i.deleted, "the date that the trash shows");
        Check.same(NOW + 400 * DAY, i.since(), "it stays too long rather than too short");
    }

    @Test
    public void deletedWithTheRightClock() {
        Check.same(NOW, item("20270102T104454057Z-" + (NOW - 5)).since(), "the time of its folder");
        Check.same(-1L, item("something else").since(), "no time");
        Check.same(-1L, item("something-" + NOW).since(), "only a number");
    }
}
