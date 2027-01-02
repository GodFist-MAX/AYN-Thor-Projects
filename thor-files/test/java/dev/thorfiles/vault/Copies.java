package dev.thorfiles.vault;

import dev.thorfiles.Check;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Copies folders like a computer does it, which knows nothing about vaults. */
final class Copies {
    /** What becomes of a file when one with the same name is there already. */
    enum There { REPLACE, KEEP_BOTH, SKIP }

    private Copies() {
    }

    static void copy(File from, File to) throws IOException {
        Check.that(!to.exists(), to + " is there already");
        merge(from, to, There.SKIP);
    }

    static void merge(File from, File to, There there) throws IOException {
        if (from.isDirectory()) {
            Check.that(to.isDirectory() || to.mkdir(), to.getPath());
            for (File f : from.listFiles()) merge(f, new File(to, f.getName()), there);
        } else if (!to.exists() || there == There.REPLACE) {
            Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } else if (there == There.KEEP_BOTH) {
            String name = to.getName();
            int dot = name.lastIndexOf('.');
            Files.copy(from.toPath(), new File(to.getParentFile(), dot < 0 ? name + " (2)" : name.substring(0, dot) + " (2)" + name.substring(dot)).toPath());
        }
    }
}
