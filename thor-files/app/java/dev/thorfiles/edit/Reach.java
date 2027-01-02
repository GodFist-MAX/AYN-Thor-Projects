package dev.thorfiles.edit;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.concurrent.Callable;

/**
 * Finds out whether a place is open before the app shows a name or a text that it keeps itself. A locked place still has
 * its source, and only a call to it fails. In the background.
 */
final class Reach {
    /** Has the user unlock a source if a call needs that, and then makes the call again. */
    interface Asker {
        <T> T ask(FileSource source, Callable<T> call, Stop stop) throws IOException;
    }

    private Reach() {
    }

    /**
     * Where the file of an unsaved text is, or null if that place isn't there any more, or if the file went to a private
     * place that isn't known. Throws what {@link #check} does.
     */
    static Spot of(EditFile.Left text, Asker asker, Stop stop) throws IOException {
        FileSource s;
        try {
            s = Sources.hold(text.source);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            return null;
        }
        try {
            Spot file = new Spot(s, text.path);
            if (text.hidden && !file.isPrivate()) return null;
            check(file, asker, stop);
            return file;
        } finally {
            Sources.release(s);
        }
    }

    /** Whether the app still has this place. */
    static boolean isKnown(String source) {
        try {
            Sources.release(Sources.hold(source));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Whether the text is private and nobody can say any more where its file is. */
    static boolean isLost(EditFile.Left text, Stop stop) throws StoppedException {
        try {
            return text.hidden && of(text, null, stop) == null;
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Throws LOCKED if the file lies in a private place that is locked, also if it is in an archive there. Other places
     * get no call, because that can take long. asker: null if nobody is to be asked.
     */
    static void check(Spot file, Asker asker, Stop stop) throws IOException {
        Spot in = null;
        for (Spot s = file; s != null; s = s.source.inside()) if (s.source.can().contains(Can.PRIVATE)) in = s;
        if (in == null) return;
        Spot last = in;
        if (asker == null) last.source.stat(last.path, stop);
        else asker.ask(last.source, () -> last.source.stat(last.path, stop), stop);
    }

    /**
     * Throws LOCKED if the file is in an archive whose password is missing. An archive that isn't there any more, or
     * doesn't have the file any more, says nothing: then the unsaved text is all that is left of it.
     */
    static void checkArchive(Spot file, Asker asker, Stop stop) throws IOException {
        if (file.source.inside() == null) return;
        try {
            asker.ask(file.source, () -> {
                file.source.open(file.path, stop).close();
                return null;
            }, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            if (SourceException.kind(e) == SourceException.Kind.LOCKED) throw e;
        }
    }
}
