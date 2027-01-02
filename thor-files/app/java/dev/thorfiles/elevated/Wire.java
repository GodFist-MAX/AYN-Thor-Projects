package dev.thorfiles.elevated;

import dev.thorfiles.fs.FileItem;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/** How calls and answers are written. Both ends come from the same build of the app, so they always fit together. */
final class Wire {
    /** The most of a file in one message. Android has room for 1 MB in all messages that are on their way at once. */
    static final int PIECE = 128 * 1024;

    // What a call starts with.
    static final int STAT = 1, LIST = 2, OPEN = 3, READ = 4, WRITE = 5, PUT = 6, TIME_OF_NEW = 7, COMMIT = 8, CLOSE = 9,
            MAKE_FOLDER = 10, MOVE = 11, DELETE = 12, SET_TIME = 13, SPACE = 14, FOLLOW = 15;

    /** What an answer starts with. ASK has the part of the device and the path that the user has to agree to first. */
    static final int DONE = 0, FAILED = 1, ASK = 2, STOPPED = 3;

    interface Body {
        void to(DataOutputStream out) throws IOException;
    }

    private Wire() {
    }

    static byte[] message(int what, Body body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(what);
        body.to(out);
        return bytes.toByteArray();
    }

    static void texts(DataOutputStream out, Collection<String> all) throws IOException {
        out.writeInt(all.size());
        for (String s : all) out.writeUTF(s);
    }

    static Set<String> texts(DataInputStream in) throws IOException {
        Set<String> all = new LinkedHashSet<>();
        for (int n = in.readInt(); n > 0; n--) all.add(in.readUTF());
        return all;
    }

    /** Without its path, which both ends know. */
    static void item(DataOutputStream out, FileItem i) throws IOException {
        out.writeByte((i.folder ? 1 : 0) | (i.link ? 2 : 0));
        out.writeLong(i.size);
        out.writeLong(i.modified);
    }

    static FileItem item(DataInputStream in, String path) throws IOException {
        int is = in.readByte();
        long size = in.readLong(), modified = in.readLong();
        return new FileItem(path, (is & 1) != 0, (is & 2) != 0, size, modified);
    }
}
