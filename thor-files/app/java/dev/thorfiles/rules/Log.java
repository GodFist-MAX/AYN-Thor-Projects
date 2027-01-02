package dev.thorfiles.rules;

import dev.thorfiles.fs.NewFile;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * What the rules have done. Each run has a file that says what is about to happen before it happens, and then what came of
 * it. So a run can also be taken back if the app ended in the middle of it. A short list of all runs is kept beside them.
 */
final class Log {
    private static final int MOST = 200;
    /** Each line ends with it. One without it was cut off when the app ended. */
    private static final String WHOLE = ".";
    private final File folder, list;
    /** The newest first. */
    private List<Run> runs;

    Log(File folder) {
        this.folder = folder;
        list = new File(folder, "runs.txt");
    }

    private File file(String id) {
        return new File(folder, id + ".txt");
    }

    /** All runs that did something, the newest first, without their entries. */
    synchronized List<Run> runs() throws IOException {
        if (runs == null) load();
        return new ArrayList<>(runs);
    }

    private void load() throws IOException {
        List<Run> found = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        if (list.exists()) {
            for (String line : Files.readAllLines(list.toPath(), StandardCharsets.UTF_8)) {
                Run r = Run.read(Fields.read(line));
                if (r == null || !file(r.id).exists()) continue;
                found.add(r);
                ids.add(r.id);
            }
        }
        File[] files = folder.listFiles();
        for (File f : files == null ? new File[0] : files) {
            if (NewFile.isRest(f)) f.delete();
            String id = f.getName().replaceFirst("\\.txt$", "");
            if (!id.matches("[0-9]+") || ids.contains(id)) continue;
            // The app ended while this one ran.
            Run r = parse(f);
            if (r == null || r.entries.isEmpty()) {
                f.delete();
                continue;
            }
            r.entries = null;
            r.end = f.lastModified();
            r.why = "The app ended before it was through.";
            found.add(r);
        }
        found.sort((a, b) -> Long.compare(b.start, a.start));
        runs = found;
        if (found.size() > ids.size()) store();
    }

    private void store() throws IOException {
        while (runs.size() > MOST) file(runs.remove(runs.size() - 1).id).delete();
        StringBuilder b = new StringBuilder();
        for (Run r : runs) b.append(r.write()).append('\n');
        NewFile.write(list, b.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** A run with its entries, or null if it isn't there any more. */
    Run read(String id) throws IOException {
        Run known = null;
        for (Run r : runs()) if (r.id.equals(id)) known = r;
        Run r = known == null || !file(id).exists() ? null : parse(file(id));
        if (r == null) return null;
        r.end = known.end;
        r.why = known.why;
        return r;
    }

    private static String line(Object... fields) {
        return Fields.write(fields) + "\t" + WHOLE + "\n";
    }

    private static Run parse(File f) throws IOException {
        Run r = null;
        try (BufferedReader in = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            for (String line; (line = in.readLine()) != null; ) {
                List<String> p = Fields.read(line);
                if (p.size() < 2 || !p.remove(p.size() - 1).equals(WHOLE)) continue;
                String what = p.remove(0);
                if (r == null) {
                    r = what.equals("run") && !p.isEmpty() ? Run.read(Fields.read(p.get(0))) : null;
                    if (r == null) return null;
                    r.entries = new ArrayList<>();
                } else if (what.equals("go") && p.size() >= 4) {
                    Run.Entry e = new Run.Entry(p.get(0), p.get(1), Fields.number(p.get(2), -1), Fields.number(p.get(3), -1));
                    e.instead = Fields.at(p, 4);
                    e.n = r.entries.size();
                    r.entries.add(e);
                } else if (what.equals("made") && p.size() == 1) {
                    r.made.add(p.get(0));
                } else if (p.size() >= 4) {
                    Run.Entry.State state = Fields.one(Run.Entry.State.class, what, null);
                    int n = (int) Fields.number(p.get(0), -1);
                    if (state == null || n < 0 || n >= r.entries.size()) continue;
                    Run.Entry e = r.entries.get(n);
                    e.state = state;
                    e.why = p.get(1);
                    e.to = p.get(2);
                    e.modified = Fields.number(p.get(3), e.modified);
                    e.instead = Fields.at(p, 4);
                    e.trashed = Fields.at(p, 5);
                }
            }
        }
        if (r != null) r.count();
        return r;
    }

    private static String planned(Run.Entry e) {
        return line("go", e.from, e.to, e.size, e.time, e.instead);
    }

    private static String told(Run.Entry e) {
        return line(e.state, e.n, e.why, e.to, e.modified, e.instead, e.trashed);
    }

    /** Writes down one run while it goes on, or what comes of it later. */
    static final class Writer implements Closeable {
        final Run run;
        private final FileOutputStream out;

        private Writer(Run run, File file) throws IOException {
            this.run = run;
            out = new FileOutputStream(file, true);
        }

        /** These are about to go, and need these folders. Returns when that is on the storage. */
        void plan(List<Run.Entry> all, List<String> folders) throws IOException {
            StringBuilder b = new StringBuilder();
            for (String f : folders) b.append(line("made", f));
            run.made.addAll(folders);
            for (Run.Entry e : all) {
                e.n = run.entries.size();
                run.entries.add(e);
                b.append(planned(e));
            }
            write(b.toString());
        }

        /** What came of them. */
        void tell(List<Run.Entry> all) throws IOException {
            StringBuilder b = new StringBuilder();
            for (Run.Entry e : all) b.append(told(e));
            write(b.toString());
        }

        private void write(String text) throws IOException {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    synchronized Writer start(Rule rule, boolean byHand, long now) throws IOException {
        runs();
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("The app's own folder can't be written.");
        while (file("" + now).exists()) now++;
        Run r = new Run("" + now, rule.id, Words.name(rule), rule.act, now, byHand);
        r.entries = new ArrayList<>();
        Writer w = new Writer(r, file(r.id));
        w.write(line("run", r.write()));
        return w;
    }

    /** For what comes of a run later. It is one from {@link #read}. */
    Writer more(Run run) throws IOException {
        Writer w = new Writer(run, file(run.id));
        // The last line may be one that was cut off.
        w.write("\n");
        return w;
    }

    /** Puts a run into the list when it has ended, or its new numbers later. If nothing went, it can also be left out. */
    synchronized void store(Run r, boolean always) throws IOException {
        r.count();
        List<Run> all = runs();
        boolean known = all.removeIf(o -> o.id.equals(r.id));
        if (!always && r.nothing()) {
            file(r.id).delete();
            if (!known) return;
            runs = all;
            store();
            return;
        }
        int at = 0;
        while (at < all.size() && all.get(at).start > r.start) at++;
        all.add(at, Run.read(Fields.read(r.write())));
        runs = all;
        store();
    }

    synchronized void clear() throws IOException {
        for (Run r : runs()) file(r.id).delete();
        runs = new ArrayList<>();
        store();
    }

    /** A file or folder went to a private place, so nothing says any more that it was ever here. */
    synchronized void forget(String spot) throws IOException {
        for (Run brief : runs()) {
            Run r = read(brief.id);
            if (r == null || !(r.entries.removeIf(e -> Saved.isIn(spot, e.from) || Saved.isIn(spot, e.to) || Saved.isIn(spot, e.instead)) | r.made.removeIf(m -> Saved.isIn(spot, m)))) continue;
            if (r.entries.isEmpty()) {
                runs.removeIf(o -> o.id.equals(r.id));
                store();
                file(r.id).delete();
                continue;
            }
            StringBuilder b = new StringBuilder(line("run", r.write()));
            for (String m : r.made) b.append(line("made", m));
            int n = 0;
            for (Run.Entry e : r.entries) {
                e.n = n++;
                b.append(planned(e));
            }
            for (Run.Entry e : r.entries) b.append(told(e));
            NewFile.write(file(r.id), b.toString().getBytes(StandardCharsets.UTF_8));
            store(r, true);
        }
    }
}
