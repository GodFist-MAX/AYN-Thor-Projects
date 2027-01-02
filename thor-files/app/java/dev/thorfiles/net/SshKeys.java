package dev.thorfiles.net;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.KeyPair;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Finds the SSH keys in a folder by what is in its files, because their names and endings say little. */
final class SshKeys {
    /** One that this app can use. */
    static final class Found {
        final String name;
        /** Such as "ssh-ed25519". */
        final String type;
        /** Whether it has a password of its own. */
        final boolean locked;
        final byte[] file;

        Found(String name, String type, boolean locked, byte[] file) {
            this.name = name;
            this.type = type;
            this.locked = locked;
            this.file = file;
        }
    }

    /** No key is longer, and the app's store for secrets takes 64 KB. */
    private static final int LONGEST = 32 << 10;

    private SshKeys() {
    }

    static List<Found> in(FileSource source, String folder, Stop stop) throws IOException {
        List<FileItem> small = new ArrayList<>();
        source.list(folder, i -> {
            if (!i.folder && i.size > 40 && i.size <= LONGEST) small.add(i);
        }, stop);
        List<Found> keys = new ArrayList<>();
        for (FileItem i : small) {
            stop.check();
            byte[] file;
            try (SeekableByteChannel in = source.open(i.path, stop)) {
                if (!looksLikeOne(read(in, 40))) continue;
                in.position(0);
                file = read(in, LONGEST);
            } catch (IOException e) {
                stop.check();
                continue; // One that can't be read is none for the app.
            }
            Found f = look(i.name, file);
            if (f != null) keys.add(f);
        }
        keys.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return keys;
    }

    private static byte[] read(SeekableByteChannel in, int most) throws IOException {
        ByteBuffer b = ByteBuffer.allocate((int) Math.min(most, in.size()));
        while (b.hasRemaining() && in.read(b) >= 0) continue;
        byte[] out = new byte[b.position()];
        b.flip();
        b.get(out);
        return out;
    }

    private static boolean looksLikeOne(byte[] head) {
        String s = new String(head, StandardCharsets.ISO_8859_1);
        return s.startsWith("-----BEGIN ") && s.contains("PRIVATE") || s.startsWith("PuTTY-User-Key-File-");
    }

    /** Null if it is none, or one that this app can't use. */
    static Found look(String name, byte[] file) {
        try {
            KeyPair pair = KeyPair.load(new JSch(), file, null);
            String type = pair.getKeyTypeString();
            return new Found(name, type == null || type.isEmpty() || type.equals("UNKNOWN") ? "SSH key" : type, pair.isEncrypted(), file);
        } catch (JSchException | RuntimeException e) {
            return null;
        }
    }
}
