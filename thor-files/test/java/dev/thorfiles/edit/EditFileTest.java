package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.io.IOException;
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
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

public final class EditFileTest {
    /** Stands in for the app's store of secrets. */
    static final class TestKeys implements Draft.Keys {
        final Map<String, byte[]> all = new ConcurrentHashMap<>();
        boolean gone;

        TestKeys copy() {
            TestKeys k = new TestKeys();
            k.all.putAll(all);
            return k;
        }

        @Override
        public void put(String draft, byte[] key) {
            all.put(draft, key.clone());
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
            return new ArrayList<>(all.keySet());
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
