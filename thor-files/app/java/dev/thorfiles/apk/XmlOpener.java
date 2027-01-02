package dev.thorfiles.apk;

import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/** The .xml files inside of an app, which are no text. */
final class XmlOpener implements Opener {
    @Override
    public String id() {
        return "apk.xml";
    }

    @Override
    public String name() {
        return "Android XML";
    }

    @Override
    public Icon icon() {
        return Icons.CODE;
    }

    @Override
    public int fits(FileItem file, byte[] head) {
        if (head != null) return Xml.fits(head) ? 90 : 0;
        if (!FilePath.ending(file.name).equals("xml")) return 0;
        return file.name.equals(Apk.MANIFEST) || file.path.startsWith("/res/") ? 90 : 10;
    }

    @Override
    public Screen open(Opening what) {
        FileSource s = what.file.source;
        return new XmlPage(what.item.name, what.file, stop -> XmlPage.text(all(s, what.file.path, Apk.LARGEST_MANIFEST, stop), s.inside() == null ? null : all(s, "/" + Looks.TABLE, Looks.LARGEST_TABLE, stop)));
    }

    private static byte[] all(FileSource s, String path, int most, Stop stop) throws IOException {
        if (s.stat(path, stop) == null) return null;
        try (SeekableByteChannel c = s.open(path, stop)) {
            if (c.size() > most) throw new SourceException(SourceException.Kind.TOO_BIG, "This file is too long to be shown as text.");
            ByteBuffer b = ByteBuffer.allocate((int) c.size());
            while (b.hasRemaining() && c.read(b) >= 0) stop.check();
            return b.array();
        }
    }
}
