package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads folders, hands over what is in each of them, and goes on with the folders that it gets back. Links are only
 * items, so it can't run in circles.
 *
 * <p>The folder that was found last is read first. That way only few of them wait, however big the tree is.
 */
abstract class Walker<T> extends Crew<T> {
    /**
     * Threads for places on this device, and for those where each look goes over a network. On Android's shared storage,
     * three are the fastest. More of them only wait for each other there.
     */
    static final int HERE = 3, FAR = 2;

    Walker(String name, int threads) {
        super(name, threads);
    }

    static int threads(Iterable<Spot> places) {
        for (Spot s : places) if (s.source.can().contains(Can.FAR)) return FAR;
        return HERE;
    }

    protected abstract Spot spot(T folder);

    /** What is in the folder. Comes on several threads, for different folders at once. Gives back the folders to read next. */
    protected abstract List<T> found(T folder, List<FileItem> items);

    /** Whether unfinished files are handed over as well. */
    protected boolean parts() {
        return false;
    }

    @Override
    protected String place(T folder) {
        return spot(folder).source.id();
    }

    @Override
    protected final Collection<T> work(T folder, Held held, Stop stop) throws IOException {
        Spot s = spot(folder);
        return found(folder, read(held.get(s.source), s.path, parts(), stop));
    }

    /** What is in a folder. An item that came twice is in it once, the way it came last. */
    static List<FileItem> read(FileSource s, String folder, boolean parts, Stop stop) throws IOException {
        Map<String, FileItem> all = new LinkedHashMap<>();
        s.list(folder, i -> {
            if (parts || !FileSink.isPart(i.name)) all.put(i.name, i);
        }, stop);
        stop.check();
        return new ArrayList<>(all.values());
    }
}
