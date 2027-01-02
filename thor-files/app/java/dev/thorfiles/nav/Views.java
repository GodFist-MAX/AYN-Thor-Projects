package dev.thorfiles.nav;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;

import java.util.function.Predicate;

/** How each folder is shown. */
final class Views {
    private Views() {
    }

    static Order order(Spot folder) {
        return Order.NORMAL;
    }

    static Predicate<FileItem> filter(Spot folder) {
        return i -> !i.hidden();
    }
}
