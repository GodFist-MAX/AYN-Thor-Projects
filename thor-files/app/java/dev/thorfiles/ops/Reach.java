package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Space;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Single calls to a source. A stop ends them, also while they hang. */
final class Reach {
    private Reach() {
    }

    static FileItem stat(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            return s.stat(path, call);
        }
    }

    /** Everything in a folder except for unfinished files. */
    static List<FileItem> children(FileSource s, String folder, Halt halt) throws IOException {
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : all(s, folder, halt)) if (!FileSink.isPart(i.name)) all.add(i);
        return all;
    }

    static List<FileItem> all(FileSource s, String folder, Halt halt) throws IOException {
        List<FileItem> all = new ArrayList<>();
        try (Halt.Call call = halt.call()) {
            s.list(folder, all::add, call);
        }
        halt.rest();
        return all;
    }

    static void makeFolder(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            s.makeFolder(path, call);
        }
    }

    static void move(FileSource s, String from, String to, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            s.move(from, to, call);
        }
    }

    static void delete(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            s.delete(path, call);
        }
    }

    /** Into the trash that the source itself keeps. Returns what {@link #restore} needs, or null if only the source can bring it back. */
    static String trash(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            return s.trash(path, call);
        }
    }

    static void restore(FileSource s, String note, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            s.restore(note, call);
        }
    }

    static void setTime(FileSource s, String path, long modified, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            s.setTime(path, modified, call);
        }
    }

    static Space space(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            return s.space(path, call);
        }
    }
}
