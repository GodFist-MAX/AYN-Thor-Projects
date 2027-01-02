package dev.thorfiles.ops;

import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;

/** The place that the other tests work with has to behave like a real one. */
public final class MemorySourceTest {
    @Test
    public void behavesLikeARealPlace() throws Exception {
        SourceContract.writing(new MemorySource("m", new Script()), "/");
        MemorySource card = new MemorySource("m", new Script()).folder("/a");
        card.noCase = card.coarse = true;
        SourceContract.writing(card, "/a");
    }
}
