package dev.crossbeat.core;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Files in the app's private storage. A crash leaves the old file or the new one, never half of one. */
final class Disk {
    private Disk() {
    }

    interface Content {
        void writeTo(OutputStream out) throws IOException;
    }

    static void write(File f, Content content) throws IOException {
        File dir = folder(f), tmp = new File(dir, f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp); BufferedOutputStream b = new BufferedOutputStream(out, 1 << 16)) {
            content.writeTo(b);
            b.flush();
            out.getFD().sync();
        } catch (IOException | RuntimeException e) {
            tmp.delete();
            throw e;
        }
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("not saved");
        }
    }

    static void write(File f, byte[] data) throws IOException {
        write(f, out -> out.write(data));
    }

    static void append(File f, byte[] data) throws IOException {
        folder(f);
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            out.write(data);
            out.getFD().sync();
        }
    }

    private static File folder(File f) throws IOException {
        File dir = f.getAbsoluteFile().getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("no folder");
        return dir;
    }

    /** The whole file, or null when there is none. */
    static byte[] read(File f, int max) throws IOException {
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            return read(in, max);
        }
    }

    /** Everything in the stream. Throws when it's more than max bytes. */
    static byte[] read(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) >= 0; ) {
            if (out.size() + n > max) throw new IOException("too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** Deletes a file, or a folder with everything in it. */
    static void delete(File f) throws IOException {
        File[] inside = f.listFiles();
        if (inside != null) for (File x : inside) delete(x);
        if (!f.delete() && f.exists()) throw new IOException("not deleted");
    }
}
