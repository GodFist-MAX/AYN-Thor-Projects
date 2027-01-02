package dev.thorfiles.ops;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** Small files of the app's own that are written as a whole or not at all. */
final class SmallFile {
    /** Another form gets another number. The earlier ones have to stay readable, because tasks can be undone after an update too. */
    private static final int FORMAT = 1;

    interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private SmallFile() {
    }

    static void write(File f, Writer w) throws IOException {
        File temp = new File(f.getPath() + ".new");
        try (FileOutputStream file = new FileOutputStream(temp)) {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(file));
            out.writeInt(FORMAT);
            w.write(out);
            out.flush();
            file.getFD().sync();
        } catch (IOException e) {
            temp.delete();
            throw e;
        }
        if (!temp.renameTo(f)) throw new IOException("can't write " + f.getName());
    }

    static DataInputStream read(File f) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)));
        if (in.readInt() == FORMAT) return in;
        in.close();
        throw new IOException("unknown format");
    }

    static void delete(File folder) {
        File[] all = folder.listFiles();
        if (all != null) for (File f : all) f.delete();
        folder.delete();
    }

    /** An empty text stands for null. */
    static void text(DataOutputStream out, String s) throws IOException {
        out.writeUTF(s == null ? "" : s);
    }

    static String text(DataInputStream in) throws IOException {
        String s = in.readUTF();
        return s.isEmpty() ? null : s;
    }
}
