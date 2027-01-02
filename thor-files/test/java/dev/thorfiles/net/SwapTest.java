package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;

import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException.Kind;
import java.io.IOException;
import java.net.SocketException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;

/** How a finished upload takes the place of an older file, on servers that don't rename over one. */
public final class SwapTest {
    /** A server's files by their paths, with what is in them. */
    private static class Files implements NetSource.Mover {
        final Map<String, String> files = new ConcurrentSkipListMap<>(Map.of("/part", "new"));

        @Override
        public boolean there(String path) throws IOException {
            return files.containsKey(path);
        }

        @Override
        public void move(String from, String to) throws IOException {
            if (files.containsKey(to) || !files.containsKey(from)) throw new IOException("550 No");
            files.put(to, files.remove(from));
        }

        @Override
        public void remove(String path) throws IOException {
            if (files.remove(path) == null) throw new IOException("550 No");
        }

        void have(Map<String, String> wanted) throws InterruptedException {
            // What is left is tidied up in the background.
            for (int i = 0; i < 100 && !files.equals(wanted); i++) Thread.sleep(50);
            same(new TreeMap<>(wanted), new TreeMap<>(files));
        }
    }

    private final NetSource source = new FtpSource(Server.create(Server.Kind.FTP), Servers.LOGINS);

    @Test
    public void aNewFile() throws Exception {
        Files s = new Files();
        source.swap("/part", "/a", false, s);
        s.have(Map.of("/a", "new"));
    }

    @Test
    public void aFileThatSomebodyElseMadeMeanwhile() throws Exception {
        Files s = new Files() {
            @Override
            public void move(String from, String to) throws IOException {
                files.put("/a", "other");
                super.move(from, to);
            }
        };
        fails(Kind.EXISTS, () -> source.swap("/part", "/a", false, s));
        s.have(Map.of("/a", "other", "/part", "new"));
        fails(Kind.EXISTS, () -> source.swap("/part", "/a", false, s));
        s.have(Map.of("/a", "other", "/part", "new"));
    }

    @Test
    public void theOldOneGoes() throws Exception {
        Files s = new Files();
        s.files.put("/a", "old");
        s.files.put("/a (old)", "the user's own");
        source.swap("/part", "/a", true, s);
        s.have(Map.of("/a", "new", "/a (old)", "the user's own"));
    }

    @Test
    public void theOldOneComesBack() throws Exception {
        Files s = new Files() {
            @Override
            public void move(String from, String to) throws IOException {
                if (from.equals("/part")) throw new IOException("550 No");
                super.move(from, to);
            }
        };
        s.files.put("/a", "old");
        fails(IOException.class, () -> source.swap("/part", "/a", true, s));
        s.have(Map.of("/a", "old", "/part", "new"));
    }

    /** The line breaks between the two steps and is back a moment later. */
    @Test
    public void theOldOneComesBackAfterABreak() throws Exception {
        Files s = new Files() {
            private int fails;

            private void line() throws IOException {
                if (fails > 0 && fails-- > 0) throw new SocketException("Connection reset");
            }

            @Override
            public boolean there(String path) throws IOException {
                line();
                return super.there(path);
            }

            @Override
            public void move(String from, String to) throws IOException {
                if (from.equals("/part")) fails = 3;
                line();
                super.move(from, to);
            }
        };
        s.files.put("/a", "old");
        fails(SocketException.class, () -> source.swap("/part", "/a", true, s));
        s.have(Map.of("/a", "old", "/part", "new"));
    }
}
