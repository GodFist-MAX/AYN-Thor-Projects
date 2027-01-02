package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

public final class EditFileTest {
    /** Stands in for the app's store of secrets. */
    static final class TestKeys implements Draft.Keys {
        final Map<String, byte[]> all = new ConcurrentHashMap<>();
        boolean gone;
        /** As with a full storage, where nothing can be written. */
        volatile boolean full;
        /** As with a full memory. */
        volatile boolean noMemory;
        /** The list can't be read, which looks as if it were empty. */
        boolean listGone;
        /** Happens while a draft is being written for the first time. */
        volatile Runnable meanwhile;

        TestKeys copy() {
            TestKeys k = new TestKeys();
            k.all.putAll(all);
            return k;
        }

        @Override
        public void put(String draft, byte[] key) throws IOException {
            if (full) throw new IOException("write failed: ENOSPC (No space left on device)");
            if (noMemory) throw new OutOfMemoryError("for the test");
            all.put(draft, key.clone());
            if (meanwhile != null) meanwhile.run();
        }

        @Override
        public byte[] get(String draft) throws IOException {
            if (gone) throw new IOException("locked");
            return all.get(draft);
        }

        @Override
        public void remove(String draft) {
            all.remove(draft);
        }

        @Override
        public List<String> drafts() {
            return listGone ? new ArrayList<>() : new ArrayList<>(all.keySet());
        }
    }

    private final Path root;
    private final File drafts;
    private final TestKeys keys = new TestKeys();
    private final MemorySource source = new MemorySource("test");

    public EditFileTest() {
        root = Check.folder().toPath();
        drafts = new File(root.toFile(), "drafts");
    }

    private EditFile open(String path) throws IOException {
        return EditFile.open(source, path, drafts, keys, null, null, null, Stop.NEVER);
    }

    private void put(String path, String text) {
        source.put(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private String text(String path) {
        return new String(source.get(path), StandardCharsets.UTF_8);
    }

    private static void save(EditFile f) throws IOException {
        EditFile.Saving s = f.saving();
        s.run(Stop.NEVER);
        s.done();
    }

    private List<EditFile.Left> left() {
        return EditFile.left(drafts, keys);
    }

    @Test
    public void openChangeSave() throws Exception {
        put("/a.txt", "one\r\ntwo\r\n");
        EditFile f = open("/a.txt");
        Check.same(false, f.doc.unsaved());
        Check.that(drafts.list() == null, "no draft before the first change");
        f.doc.replace(3, 3, "\nand a half", TextDoc.Kind.OTHER);
        Check.that(f.doc.unsaved(), "unsaved");
        Check.same("one\r\ntwo\r\n", text("/a.txt"));
        f.keep();
        Check.same(1, drafts.list().length);
        save(f);
        Check.same("one\r\nand a half\r\ntwo\r\n", text("/a.txt"));
        Check.same(false, f.doc.unsaved());
        f.doc.undo();
        Check.that(f.doc.unsaved(), "unsaved after undo");
        f.doc.redo();
        Check.same(false, f.doc.unsaved());
        f.close(true);
        Draft.settle();
        Check.same(0, drafts.list().length);
    }

    @Test
    public void unsavedTextComesBack() throws Exception {
        for (int size : new int[]{2000, EditFile.SMALL + 100_000}) {
            Random r = new Random(size);
            StringBuilder b = new StringBuilder();
            while (b.length() < size) b.append("line ").append(r.nextInt()).append(r.nextBoolean() ? "\n" : "\r\n");
            put("/b.txt", b.toString());
            EditFile f = open("/b.txt");
            for (int i = 0; i < 300; i++) {
                int n = f.doc.text().length(), from = r.nextInt(n + 1), to = Math.min(n, from + r.nextInt(20));
                from = TextDoc.snap(f.doc.text(), from);
                to = Math.max(from, TextDoc.snap(f.doc.text(), to));
                switch (r.nextInt(8)) {
                    case 0: f.doc.undo(); break;
                    case 1: f.doc.redo(); break;
                    case 2: f.doc.moveTo(from); break;
                    case 3: {
                        Edits e = new Edits();
                        for (int at = 10; at + 5 < n && e.count() < 100; at += 1 + r.nextInt(2000)) {
                            int k = TextDoc.snap(f.doc.text(), at);
                            if (e.count() == 0 || k >= e.to(e.count() - 1)) e.add(k, k, "#" + i);
                        }
                        f.doc.edit(e, 0, 0);
                        break;
                    }
                    default: f.doc.replace(from, to, RopeTest.random(r, r.nextInt(4)), r.nextBoolean() ? TextDoc.Kind.TYPE : TextDoc.Kind.DELETE);
                }
                if (i == 120) save(f);
                if (i == 150) f.doc.setEnd(LineEnd.CRLF);
                if (i == 200) f.doc.setEncoding(Encoding.UTF_16BE);
            }
            f.doc.select(7, 3);
            String want = f.doc.text().toString();
            f.keep();
            // The app is ended here. Nobody closes anything.
            File copy = new File(root.toFile(), "after" + size);
            copy(drafts, copy);
            List<EditFile.Left> left = EditFile.left(copy, keys.copy());
            Check.same(1, left.size());
            Check.same("/b.txt", left.get(0).path);
            Check.same("test", left.get(0).source);
            EditFile g = EditFile.restore(source, left.get(0), Stop.NEVER);
            Check.that(g.restored, "restored");
            Check.same(want, g.doc.text().toString());
            Check.same(f.doc.anchor(), g.doc.anchor());
            Check.same(f.doc.caret(), g.doc.caret());
            Check.same(Encoding.UTF_16BE, g.doc.encoding());
            Check.same(f.doc.end(), g.doc.end());
            Check.same(f.doc.saved().toString(), g.doc.saved().toString());
            Check.same(EditFile.Now.SAME, g.now(Stop.NEVER));
            // The steps to undo are the same ones too.
            while (f.doc.canUndo()) {
                f.doc.undo();
                g.doc.undo();
                Check.same(f.doc.text().toString(), g.doc.text().toString());
            }
            Check.same(false, g.doc.canUndo());
            while (f.doc.canRedo()) {
                f.doc.redo();
                g.doc.redo();
            }
            Check.same(f.doc.text().toString(), g.doc.text().toString());
            f.close(false);
            g.close(false);
            Draft.settle();
            Check.same(0, copy.list().length);
        }
    }

    private static void copy(File from, File to) throws IOException {
        if (from.isDirectory()) {
            to.mkdirs();
            for (File f : from.listFiles()) copy(f, new File(to, f.getName()));
        } else {
            Files.copy(from.toPath(), to.toPath());
        }
    }

    @Test
    public void aLogThatWasCutOffGivesWhatIsWhole() throws Exception {
        put("/c.txt", "start");
        EditFile f = open("/c.txt");
        for (int i = 0; i < 20; i++) {
            f.doc.replace(f.doc.text().length(), f.doc.text().length(), " " + i, TextDoc.Kind.OTHER);
            f.keep();
        }
        f.close(true);
        Draft.settle();
        byte[] log = Files.readAllBytes(new File(drafts.listFiles()[0], "log").toPath());
        Random r = new Random(4);
        int empty = 0;
        for (int i = 0; i < 60; i++) {
            File copy = new File(root.toFile(), "cut" + i);
            copy(drafts, copy);
            byte[] b = Arrays.copyOf(log, r.nextInt(log.length));
            if (i % 3 == 0 && b.length > 20) b[b.length - 1 - r.nextInt(15)] ^= 1;
            Files.write(new File(copy.listFiles()[0], "log").toPath(), b);
            List<EditFile.Left> left = EditFile.left(copy, keys.copy());
            if (left.isEmpty()) {
                // Cut off inside the first record or right behind it: nothing was unsaved, so it was cleared away.
                Check.that(b.length < 200, "nothing was there");
                Check.same(0, copy.list().length);
                empty++;
                continue;
            }
            EditFile g = EditFile.restore(source, left.get(0), Stop.NEVER);
            String s = g.doc.text().toString();
            StringBuilder want = new StringBuilder("start");
            for (int k = 0; want.length() < s.length(); k++) want.append(" ").append(k);
            Check.same(want.toString(), s);
            // And it goes on from there.
            g.doc.replace(0, 0, "go on ", TextDoc.Kind.OTHER);
            g.close(true);
            Draft.settle();
            g = EditFile.restore(source, EditFile.left(copy, keys.copy()).get(0), Stop.NEVER);
            Check.same("go on " + want, g.doc.text().toString());
            g.close(true);
        }
        Check.that(empty < 20, "most logs held something");
    }

    /** A huge change goes into the log in pieces. Without one of them it isn't there at all. */
    @Test
    public void aHugeChangeIsThereAsAWholeOrNotAtAll() throws Exception {
        put("/c.txt", "start");
        EditFile f = open("/c.txt");
        f.doc.replace(5, 5, " a", TextDoc.Kind.OTHER);
        f.keep();
        Random r = new Random(11);
        StringBuilder b = new StringBuilder();
        while (b.length() < 1_100_000) b.append(Character.toChars(r.nextInt(50) == 0 ? 0x1F600 + r.nextInt(50) : r.nextInt(9) == 0 ? 0xE4 : 'a' + r.nextInt(26)));
        String huge = b.toString();
        f.doc.replace(7, 7, huge, TextDoc.Kind.OTHER);
        f.keep();
        f.doc.replace(0, 0, "z ", TextDoc.Kind.OTHER);
        f.close(true);
        Draft.settle();
        List<String> wanted = Arrays.asList("start a", "start a" + huge, "z start a" + huge);
        byte[] log = Files.readAllBytes(new File(drafts.listFiles()[0], "log").toPath());
        int[] seen = new int[3];
        for (int i = 0; i < 40; i++) {
            File copy = new File(root.toFile(), "cut" + i);
            copy(drafts, copy);
            byte[] cut = i == 0 ? log : Arrays.copyOf(log, i < 8 ? log.length - i * 9 : 400 + r.nextInt(log.length - 400));
            if (i % 4 == 3) cut[cut.length - 1 - r.nextInt(20)] ^= 1;
            Files.write(new File(copy.listFiles()[0], "log").toPath(), cut);
            EditFile g = EditFile.restore(source, EditFile.left(copy, keys.copy()).get(0), Stop.NEVER);
            int which = wanted.indexOf(g.doc.text().toString());
            Check.that(which >= 0, "the text of one of the steps, " + cut.length + " of " + log.length + " bytes");
            seen[which]++;
            g.doc.replace(0, 0, "go on ", TextDoc.Kind.OTHER);
            g.close(true);
            Draft.settle();
            g = EditFile.restore(source, EditFile.left(copy, keys.copy()).get(0), Stop.NEVER);
            Check.that(("go on " + wanted.get(which)).contentEquals(g.doc.text()), "and it goes on from there");
            g.close(false);
        }
        Check.that(seen[0] > 5 && seen[1] > 0 && seen[2] > 0, "all of them: " + Arrays.toString(seen));
    }

    /** What couldn't be written for lack of memory isn't missing in front of what is typed later. */
    @Test
    public void whatFoundNoMemoryIsWrittenLater() throws Exception {
        put("/m.txt", "one two three\n");
        EditFile f = open("/m.txt");
        keys.noMemory = true;
        f.doc.replace(0, 0, "My own words come first. ", TextDoc.Kind.OTHER);
        f.keep();
        Check.that(f.problem() != null, "the app knows");
        int end = f.doc.text().length() - 1;
        f.doc.replace(end, end, " four", TextDoc.Kind.OTHER);
        keys.noMemory = false;
        f.keep();
        Check.same(null, f.problem());
        f.close(true);
        Draft.settle();
        EditFile g = EditFile.restore(source, left().get(0), Stop.NEVER);
        Check.same("My own words come first. one two three four\n", g.doc.text().toString());
        g.close(false);
    }

    /** Fills the memory, all but so many megabytes. */
    private static List<byte[]> fill(int free) {
        List<byte[]> full = new ArrayList<>();
        System.gc();
        try {
            while (true) full.add(new byte[1 << 20]);
        } catch (OutOfMemoryError e) {
            for (int i = 0; i < free; i++) full.remove(full.size() - 1);
        }
        return full;
    }

    /** Filling a memory that is larger than on the device takes too long. */
    private static boolean large() {
        return Runtime.getRuntime().maxMemory() > 600 << 20;
    }

    @Test
    public void aHugeChangeNeedsLittleMemoryToBeWritten() throws Exception {
        if (large()) return;
        put("/m.txt", "one two three\n");
        EditFile f = open("/m.txt");
        f.doc.replace(0, 0, "x".repeat(8 << 20), TextDoc.Kind.OTHER);
        List<byte[]> full = fill(4);
        f.keep();
        IOException why = f.problem();
        full.clear();
        Check.same(null, why);
        String typed = f.doc.text().toString();
        f.close(true);
        Draft.settle();
        EditFile g = EditFile.restore(source, left().get(0), Stop.NEVER);
        Check.that(typed.contentEquals(g.doc.text()), "all of it is there");
        g.close(false);
    }

    /** The text goes on, and what is kept of it ends in front of that change, instead of with a hole in the middle. */
    @Test
    public void aChangeWithoutRoomInTheMemoryEndsWhatIsKept() throws Exception {
        if (large()) return;
        put("/m.txt", "abcdefgh\n".repeat(200_000));
        EditFile f = open("/m.txt");
        f.doc.replace(0, 0, "one ", TextDoc.Kind.OTHER);
        f.keep();
        Edits many = new Edits();
        for (int i = 0; i < 1_600_000; i++) many.add(4 + i, 4 + i, i % 2 == 0 ? "x" : "y");
        Rope result = many.apply(f.doc.text());
        List<byte[]> full = fill(1);
        boolean taken = f.doc.adopt(f.doc.text(), result, many, 0, 0);
        full.clear();
        Check.that(taken, "the text has the change");
        Check.that(f.problem() != null, "the app knows that it can't be kept");
        f.doc.replace(f.doc.text().length(), f.doc.text().length(), " end", TextDoc.Kind.OTHER);
        f.keep();
        Check.that(f.problem() != null, "and still does");
        File copy = new File(root.toFile(), "copy");
        copy(drafts, copy);
        EditFile g = EditFile.restore(source, EditFile.left(copy, keys.copy()).get(0), Stop.NEVER);
        Check.that(("one " + text("/m.txt")).contentEquals(g.doc.text()), "the text before it comes back");
        g.close(false);
        save(f);
        f.keep();
        File saved = new File(root.toFile(), "saved");
        copy(drafts, saved);
        Check.same(0, EditFile.left(saved, keys.copy()).size());
        f.close(true);
    }

    @Test
    public void typingWhileSavingStaysUnsaved() throws Exception {
        put("/d.txt", "abc");
        EditFile f = open("/d.txt");
        f.doc.replace(3, 3, "d", TextDoc.Kind.TYPE);
        EditFile.Saving s = f.saving();
        f.doc.replace(4, 4, "e", TextDoc.Kind.TYPE);
        s.run(Stop.NEVER);
        s.done();
        Check.same("abcd", text("/d.txt"));
        Check.that(f.doc.unsaved(), "still unsaved");
        f.doc.undo();
        Check.same("abcd", f.doc.text().toString());
        Check.same(false, f.doc.unsaved());
        f.doc.redo();
        f.close(true);
        Draft.settle();
        List<EditFile.Left> left = left();
        Check.same(1, left.size());
        EditFile g = EditFile.restore(source, left.get(0), Stop.NEVER);
        Check.same("abcde", g.doc.text().toString());
        Check.same("abcd", g.doc.saved().toString());
        g.close(false);
    }

    @Test
    public void changesByOthersAreSeen() throws Exception {
        put("/e.txt", "abc");
        EditFile f = open("/e.txt");
        Check.same(EditFile.Now.SAME, f.now(Stop.NEVER));
        put("/e.txt", "other");
        Check.same(EditFile.Now.CHANGED, f.now(Stop.NEVER));
        source.delete("/e.txt", Stop.NEVER);
        Check.same(EditFile.Now.GONE, f.now(Stop.NEVER));
        f.doc.replace(0, 1, "x", TextDoc.Kind.OTHER);
        save(f);
        Check.same("xbc", text("/e.txt"));
        Check.same(EditFile.Now.SAME, f.now(Stop.NEVER));
        f.close(true);
    }

    @Test
    public void aFailedSaveLosesNothing() throws Exception {
        put("/f.txt", "abc");
        EditFile f = open("/f.txt");
        f.doc.replace(3, 3, "def", TextDoc.Kind.OTHER);
        source.breakAfter = 2;
        EditFile.Saving s = f.saving();
        Check.fails(IOException.class, () -> s.run(Stop.NEVER));
        source.breakAfter = -1;
        Check.same("abc", text("/f.txt"));
        Check.that(f.doc.unsaved(), "unsaved");
        f.doc.setEncoding(Encoding.named("ISO-8859-1", false));
        f.doc.replace(0, 0, "€", TextDoc.Kind.OTHER);
        EditFile.Saving no = f.saving();
        Check.fails(Save.Unknown.class, () -> no.run(Stop.NEVER));
        Check.same("abc", text("/f.txt"));
        f.close(false);
    }

    @Test
    public void saveAsGoesOnWithTheNewFile() throws Exception {
        put("/g.txt", "abc");
        EditFile f = open("/g.txt");
        f.doc.replace(0, 0, "1", TextDoc.Kind.OTHER);
        MemorySource other = new MemorySource("other");
        EditFile.Saving s = f.saving();
        s.run(other, "/new.txt", "new.txt", false, Stop.NEVER);
        s.done();
        Check.same("/new.txt", f.path());
        Check.same("other", f.source().id());
        f.doc.replace(0, 0, "2", TextDoc.Kind.OTHER);
        save(f);
        Check.same("abc", text("/g.txt"));
        Check.same("21abc", new String(other.get("/new.txt"), StandardCharsets.UTF_8));
        f.close(false);
    }

    /** Closes a file with a change while the storage is full. */
    private EditFile.Left closedWithoutRoom(String path) throws IOException {
        keys.full = true;
        put(path, "one\n");
        EditFile f = open(path);
        Check.same(null, f.keeping().get());
        f.doc.replace(4, 4, "An hour of work.\n", TextDoc.Kind.OTHER);
        Check.same(SourceException.Kind.NO_SPACE, SourceException.kind(f.keeping().get()));
        f.close(true);
        List<EditFile.Left> l = left();
        Check.same(1, l.size(), "it is in the list, although it's only in memory");
        Check.same(path, l.get(0).path);
        return l.get(0);
    }

    @Test
    public void whatIsClosedWithAFullStorageComesBack() throws Exception {
        EditFile g = EditFile.restore(source, closedWithoutRoom("/a.txt"), Stop.NEVER);
        Check.same(0, left().size(), "it is open now");
        Check.same("one\nAn hour of work.\n", g.doc.text().toString());
        g.doc.undo();
        Check.same("one\n", g.doc.text().toString());
        g.doc.redo();
        g.doc.replace(0, 0, "Zero\n", TextDoc.Kind.OTHER);
        g.close(true);
        keys.full = false;
        Thread.sleep(Draft.AGAIN_MS + 1000);
        Draft.settle();
        Check.that(!Draft.isOpen(left().get(0).folder), "it is written as soon as there is room");
        EditFile h = EditFile.restore(source, left().get(0), Stop.NEVER);
        Check.same("Zero\none\nAn hour of work.\n", h.doc.text().toString());
        save(h);
        Check.same("Zero\none\nAn hour of work.\n", text("/a.txt"));
        h.close(true);
        Check.same(0, left().size());
    }

    @Test
    public void whatIsClosedWithAFullStorageFollowsItsFile() throws Exception {
        MemorySource other = new MemorySource("other");
        closedWithoutRoom("/a.txt").moved(new Spot(other, "/b/c.txt"));
        Check.same("other:/b/c.txt", left().get(0).source + ":" + left().get(0).path);
        left().get(0).hide();
        Check.that(left().get(0).hidden, "hidden");
        keys.full = false;
        Thread.sleep(Draft.AGAIN_MS + 1000);
        Draft.settle();
        EditFile.Left l = left().get(0);
        Check.that(!Draft.isOpen(l.folder) && l.hidden && l.path.equals("/b/c.txt"), "the same once it is written");
        l.discard();
        Check.same(0, left().size());
    }

    @Test
    public void whatIsClosedWithAFullStorageCanBeDiscarded() throws Exception {
        closedWithoutRoom("/a.txt").discard();
        Check.same(0, left().size());
        keys.full = false;
        Thread.sleep(Draft.AGAIN_MS + 1000);
        Draft.settle();
        Check.same(0, left().size());
        Check.same(0, keys.all.size());
    }

    @Test
    public void noKeyNoLoss() throws Exception {
        put("/h.txt", "abc");
        EditFile f = open("/h.txt");
        f.doc.replace(0, 0, "1", TextDoc.Kind.OTHER);
        f.close(true);
        Draft.settle();
        keys.gone = true;
        Check.same(0, left().size());
        keys.gone = false;
        Check.same(1, left().size());
        keys.listGone = true;
        Check.same(1, left().size());
        keys.listGone = false;
        Check.same(1, left().size());
    }

    /** A file went to the card while its text was unsaved, and then another app writes a version of the same size there. */
    @Test
    public void aNewerVersionOnAnotherStorageIsSeen() throws Exception {
        for (boolean open : new boolean[] {true, false}) {
            MemorySource card = new MemorySource("card");
            put("/a.txt", "price: 10\n");
            card.put("/a.txt", source.get("/a.txt"));
            EditFile f = open("/a.txt");
            f.doc.replace(0, 0, "My ", TextDoc.Kind.OTHER);
            if (open) {
                f.moved(new Spot(card, "/a.txt"));
                Check.same(EditFile.Now.SAME, f.now(Stop.NEVER), "right after it went there");
            } else {
                f.close(true);
                Draft.settle();
                left().get(0).moved(new Spot(card, "/a.txt"));
            }
            card.put("/a.txt", "price: 99\n".getBytes(StandardCharsets.UTF_8));
            if (!open) f = EditFile.restore(card, left().get(0), Stop.NEVER);
            Check.same(EditFile.Now.CHANGED, f.now(Stop.NEVER));
            EditFile.Saving s = f.saving();
            Check.same(false, s.run(Stop.NEVER));
            Check.same("price: 99\n", new String(card.get("/a.txt"), StandardCharsets.UTF_8));
            s.runAnyway(Stop.NEVER);
            s.done();
            Check.same("My price: 10\n", new String(card.get("/a.txt"), StandardCharsets.UTF_8));
            f.close(true);
        }
    }

    @Test
    public void whatSomebodyElseWritesDuringTheSaveStays() throws Exception {
        String theirs = "a newer version from elsewhere\n";
        MemorySource slow = new MemorySource("slow") {
            @Override
            public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
                FileSink s = super.write(path, size, replace, stop);
                put(path, theirs.getBytes(StandardCharsets.UTF_8));
                return s;
            }
        };
        slow.put("/a.txt", "one\n".getBytes(StandardCharsets.UTF_8));
        EditFile f = EditFile.open(slow, "/a.txt", drafts, keys, null, null, null, Stop.NEVER);
        f.doc.replace(4, 4, "two\n", TextDoc.Kind.OTHER);
        Check.same(false, f.saving().run(Stop.NEVER));
        Check.same(theirs, new String(slow.get("/a.txt"), StandardCharsets.UTF_8));
        Check.that(f.doc.unsaved(), "unsaved");
        f.close(false);
    }

    /** As some old programs leave it when they cut a text, and as a keyboard may send it before the other half. */
    @Test
    public void halfAPairOfSurrogatesComesBackToo() throws Exception {
        put("/a.txt", "ab\n");
        EditFile f = open("/a.txt");
        f.doc.replace(1, 1, "\uD83D", TextDoc.Kind.TYPE);
        f.close(true);
        Draft.settle();
        EditFile g = EditFile.restore(source, left().get(0), Stop.NEVER);
        Check.same("a\uD83Db\n", g.doc.text().toString());
        g.doc.replace(2, 2, "\uDE00", TextDoc.Kind.TYPE);
        save(g);
        Check.same("a\uD83D\uDE00b\n", text("/a.txt"));
        g.close(true);
    }

    @Test
    public void whatWasSavedWhileItsDraftBeganIsNoDraft() throws Exception {
        put("/a.txt", "one\n");
        EditFile f = open("/a.txt");
        keys.meanwhile = () -> {
            try {
                save(f);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        f.doc.replace(4, 4, "two\n", TextDoc.Kind.OTHER);
        f.keep();
        keys.meanwhile = null;
        f.keep();
        Check.same("one\ntwo\n", text("/a.txt"));
        Check.same(false, f.doc.unsaved());
        // The app is ended here.
        File copy = new File(root.toFile(), "after");
        copy(drafts, copy);
        Check.same(1, copy.list().length);
        Check.same(0, EditFile.left(copy, keys.copy()).size());
        f.close(true);
    }

    @Test
    public void aLargeFileThatIsStillLoadingIsNotLeftOver() throws Exception {
        put("/large.txt", "0123456789abcde\n".repeat(EditFile.SMALL / 16 + 20_000));
        int[] asked = {0};
        EditFile f = EditFile.open(source, "/large.txt", drafts, keys, null, null, (done, of, first) -> {
            if (asked[0]++ == 0) Check.same(0, left().size());
        }, Stop.NEVER);
        Check.that(asked[0] > 0, "asked while it was loading");
        f.doc.replace(0, 0, "x", TextDoc.Kind.OTHER);
        f.keep();
        Check.same(null, f.problem());
        Check.same(0, left().size());
        f.close(true);
        Draft.settle();
        EditFile g = EditFile.restore(source, left().get(0), Stop.NEVER);
        Check.same('x', g.doc.text().charAt(0));
        g.close(false);
    }

    @Test
    public void aRenamedFileIsSavedUnderItsNewName() throws Exception {
        put("/old.txt", "abc");
        EditFile f = open("/old.txt"), untouched = open("/old.txt");
        f.doc.replace(0, 0, "1", TextDoc.Kind.OTHER);
        source.move("/old.txt", "/new.txt", Stop.NEVER);
        f.moved(new Spot(source, "/new.txt"));
        untouched.moved(new Spot(source, "/new.txt"));
        Check.same("/new.txt", f.path());
        Check.same("new.txt", f.name());
        Check.same(EditFile.Now.SAME, f.now(Stop.NEVER));
        f.doc.replace(0, 0, "2", TextDoc.Kind.OTHER);
        save(f);
        Check.same("21abc", text("/new.txt"));
        Check.that(source.get("/old.txt") == null, "the old name doesn't come back");
        f.doc.replace(0, 0, "3", TextDoc.Kind.OTHER);
        f.close(true);
        untouched.doc.replace(0, 0, "4", TextDoc.Kind.OTHER);
        untouched.close(true);
        Draft.settle();
        List<EditFile.Left> left = left();
        Check.same(2, left.size());
        for (EditFile.Left l : left) Check.same("/new.txt", l.path);
    }

    @Test
    public void unsavedTextThatWaitsFollowsItsFile() throws Exception {
        put("/old.txt", "start");
        EditFile f = open("/old.txt");
        for (int i = 0; i < 5; i++) {
            f.doc.replace(f.doc.text().length(), f.doc.text().length(), " " + i, TextDoc.Kind.OTHER);
            f.keep();
        }
        f.close(true);
        Draft.settle();
        // The last change wasn't written to its end when the device went off.
        File log = new File(drafts.listFiles()[0], "log");
        byte[] b = Files.readAllBytes(log.toPath());
        Files.write(log.toPath(), Arrays.copyOf(b, b.length - 3));
        log.setLastModified(1_600_000_000_000L);

        MemorySource vault = new MemorySource("vault") {
            @Override
            public Set<Can> can() {
                return EnumSet.of(Can.WRITE, Can.PRIVATE);
            }
        };
        EditFile.Left l = left().get(0);
        Check.same(false, l.hidden);
        l.moved(new Spot(source, "/new.txt"));
        l = left().get(0);
        Check.same("test /new.txt new.txt false 1600000000000", l.source + " " + l.path + " " + l.name + " " + l.hidden + " " + l.changed);
        l.moved(new Spot(vault, "/Deep/inside.txt"));
        l = left().get(0);
        Check.same("vault /Deep/inside.txt inside.txt true", l.source + " " + l.path + " " + l.name + " " + l.hidden);

        vault.put("/Deep/inside.txt", "start".getBytes(StandardCharsets.UTF_8));
        EditFile g = EditFile.restore(vault, l, Stop.NEVER);
        Check.same("start 0 1 2 3", g.doc.text().toString());
        Check.same(EditFile.Now.SAME, g.now(Stop.NEVER));
        g.doc.undo();
        g.doc.replace(0, 0, "go on ", TextDoc.Kind.OTHER);
        save(g);
        Check.same("go on start 0 1 2", new String(vault.get("/Deep/inside.txt"), StandardCharsets.UTF_8));
        g.close(true);
        Draft.settle();
        Check.same(0, left().size());
    }

    @Test
    public void unsavedTextOfAFileThatWentIntoAVaultIsHiddenAtOnce() throws Exception {
        put("/plan.txt", "start");
        EditFile f = open("/plan.txt");
        f.doc.replace(5, 5, " now", TextDoc.Kind.OTHER);
        f.close(true);
        Draft.settle();
        FileItem was = source.stat("/plan.txt", Stop.NEVER);
        Check.that(left().get(0).isOf(was), "the file itself");
        left().get(0).hide();
        EditFile.Left l = left().get(0);
        Check.same("test /plan.txt plan.txt true", l.source + " " + l.path + " " + l.name + " " + l.hidden);

        long t = was.modified;
        Check.that(l.isOf(FileItem.file("/In/plan.txt", 5, t / 2000 * 2000)), "found again where times are less exact");
        Check.that(!l.isOf(FileItem.file("/In/plan.txt", 5, t + 60_000)), "changed later");
        Check.that(!l.isOf(FileItem.file("/In/plan.txt", 6, t)), "another size");
        Check.that(!l.isOf(FileItem.file("/In/plan.txt", 5, -1)), "no time to compare");
        Check.that(!l.isOf(FileItem.file("/In/other.txt", 5, t)), "another name");

        MemorySource vault = new MemorySource("vault");
        vault.put("/In/plan.txt", "start".getBytes(StandardCharsets.UTF_8));
        l.moved(new Spot(vault, "/In/plan.txt"));
        Check.same("start now", EditFile.restore(vault, left().get(0), Stop.NEVER).doc.text().toString());
    }

    @Test
    public void whatIsOpenIsNobodyElses() throws Exception {
        put("/k.txt", "abc");
        EditFile f = open("/k.txt");
        f.doc.replace(0, 0, "1", TextDoc.Kind.OTHER);
        f.close(true);
        Draft.settle();
        EditFile.Left l = left().get(0);
        EditFile g = EditFile.restore(source, l, Stop.NEVER);
        Check.same(0, left().size());
        Check.fails(IOException.class, () -> l.moved(new Spot(source, "/other.txt")));
        Check.fails(IOException.class, () -> EditFile.restore(source, l, Stop.NEVER));
        l.discard();
        g.doc.replace(0, 0, "2", TextDoc.Kind.OTHER);
        g.close(true);
        Draft.settle();
        Check.same("21abc", EditFile.restore(source, left().get(0), Stop.NEVER).doc.text().toString());
    }

    /** Otherwise an old text would show in place of the one that is in the file now. */
    @Test
    public void whatWasUndoneAgainIsNoDraft() throws Exception {
        put("/a.txt", "small");
        EditFile f = open("/a.txt");
        f.doc.replace(0, 5, "little", TextDoc.Kind.OTHER);
        f.doc.undo();
        f.keep();
        // The app is ended here. Nobody closes anything.
        File copy = new File(root.toFile(), "after");
        copy(drafts, copy);
        for (EditFile.Left l : EditFile.left(copy, keys.copy())) Check.same(null, EditFile.restore(source, l, Stop.NEVER));
        Draft.settle();
        String[] rest = copy.list();
        Check.that(rest == null || rest.length == 0, "nothing stays behind");
        f.close(false);
    }

    @Test
    public void nothingReadableIsInADraft() throws Exception {
        put("/secret-name.txt", "a secret diary entry".repeat(50));
        EditFile f = open("/secret-name.txt");
        f.doc.replace(0, 0, "another secret", TextDoc.Kind.OTHER);
        f.keep();
        for (File d : drafts.listFiles()) {
            for (File x : d.listFiles()) {
                String s = new String(Files.readAllBytes(x.toPath()), StandardCharsets.ISO_8859_1);
                Check.that(!s.contains("secret") && !x.getPath().contains("secret"), x + " is encrypted");
            }
        }
        f.close(false);
    }

    @Test
    public void binaryAndTooLargeFilesAreRefused() throws Exception {
        source.put("/i.bin", new byte[]{0, 1, 2, 3, 0, 0, 0, 9});
        Check.fails(EditFile.NotText.class, () -> open("/i.bin"));
        source.put("/j.bin", new byte[EditFile.SMALL + 5]);
        Check.fails(EditFile.NotText.class, () -> open("/j.bin"));
        Draft.settle();
        Check.same(0, drafts.list() == null ? 0 : drafts.list().length);
    }

    @Test
    public void sealedCopy() throws Exception {
        Path p = root.resolve("sealed");
        SecretKey key = new SecretKeySpec(new byte[32], "AES");
        byte[] data = new byte[5 * Sealed.BLOCK + 777];
        Random r = new Random(9);
        r.nextBytes(data);
        Sealed s = Sealed.create(p.toFile(), key);
        for (int at = 0; at < data.length; ) {
            int n = Math.min(data.length - at, 1 + r.nextInt(100_000));
            s.add(data, at, n);
            at += n;
            byte[] back = new byte[Math.min(at, 90_000)];
            s.read(at - back.length, back, 0, back.length);
            Check.that(Arrays.equals(back, Arrays.copyOfRange(data, at - back.length, at)), "readable while it is written");
        }
        s.finish();
        s.close();
        s = Sealed.open(p.toFile(), key, data.length);
        for (int i = 0; i < 200; i++) {
            int from = r.nextInt(data.length), n = r.nextInt(Math.min(200_000, data.length - from));
            byte[] back = new byte[n];
            s.read(from, back, 0, n);
            Check.that(Arrays.equals(back, Arrays.copyOfRange(data, from, from + n)), "the same");
        }
        s.close();
        try (SeekableByteChannel c = Files.newByteChannel(p, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            c.position(70_000);
            c.write(ByteBuffer.wrap(new byte[]{1, 2, 3, 4}));
        }
        Sealed bad = Sealed.open(p.toFile(), key, data.length);
        Check.fails(IOException.class, () -> bad.read(70_000, new byte[10], 0, 10));
        bad.close();
        Check.fails(IOException.class, () -> Sealed.open(p.toFile(), key, data.length - 1));
    }
}
