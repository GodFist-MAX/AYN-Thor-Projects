package dev.thorfiles.app;

import android.util.Log;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** What the parts have added to the app. Filled once when the process starts, and only read after that. */
public final class Registry {
    /** In the order in which their things show. One that isn't in the build is left out. */
    private static final String[] PARTS = {"ops.OpsPart", "scan.ScanPart", "archive.ArchivePart", "apk.ApkPart", "view.ViewPart",
            "edit.EditPart", "vault.VaultPart", "elevated.ElevatedPart", "net.NetPart", "share.SharePart", "cloud.CloudPart", "rules.RulesPart",
            "gallery.GalleryPart"};
    private static final Registry IT = new Registry();

    final List<Action> actions = new ArrayList<>();
    final List<PlaceGroup> places = new ArrayList<>();
    final List<Opener> openers = new ArrayList<>();
    final List<FolderFile> folderFiles = new ArrayList<>();
    final List<ThumbMaker> thumbs = new ArrayList<>();
    final List<Tool> tools = new ArrayList<>();
    final List<SettingsPage> settings = new ArrayList<>();
    final List<Life> lives = new ArrayList<>();
    private final Map<String, Solver> solvers = new HashMap<>();
    private final Map<String, Dress> dresses = new HashMap<>();
    private final List<Helper> helpers = new ArrayList<>();
    Gate gate;
    private Remover remover;
    private Jobs jobs = new ShownJobs(new NoJobs());
    private Sizes sizes = new NoSizes();
    /** How to take back what the part that registers now has added so far. */
    private final List<Runnable> undo = new ArrayList<>();

    private Registry() {
    }

    public static Registry get() {
        return IT;
    }

    static void load() {
        for (String name : PARTS) IT.load(name);
    }

    /** One part that can't start must not take the others with it, and nothing stays of it that would fail later. */
    private void load(String name) {
        undo.clear();
        try {
            ((Part) Class.forName("dev.thorfiles." + name).getDeclaredConstructor().newInstance()).register(this);
        } catch (ClassNotFoundException e) {
            // This build doesn't have it.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.e("FileDeck", name + " can't start", e);
            for (int i = undo.size() - 1; i >= 0; i--) undo.get(i).run();
        }
    }

    private <T> void add(List<T> to, T what) {
        to.add(what);
        undo.add(() -> to.remove(what));
    }

    private <T> void put(Map<String, T> to, String key, T what) {
        T old = to.put(key, what);
        undo.add(() -> to.put(key, old));
    }

    // Adding. Only from Part.register.

    public void action(Action a) {
        add(actions, a);
    }

    public void places(PlaceGroup g) {
        add(places, g);
    }

    /** The same as {@link Sources#maker}. */
    public void sources(String prefix, Sources.Maker m) {
        Sources.Maker old = Sources.maker(prefix, m);
        undo.add(() -> Sources.maker(prefix, old));
    }

    public void opener(Opener o) {
        add(openers, o);
    }

    public void folderFile(FolderFile f) {
        add(folderFiles, f);
    }

    public void thumbs(ThumbMaker t) {
        add(thumbs, t);
    }

    public void tool(Tool t) {
        add(tools, t);
    }

    public void settings(SettingsPage p) {
        add(settings, p);
    }

    /** For the sources whose ids start with this prefix. */
    public void solver(String prefix, Solver s) {
        put(solvers, prefix, s);
    }

    public void dress(String prefix, Dress d) {
        put(dresses, prefix, d);
    }

    public void life(Life l) {
        add(lives, l);
    }

    public void gate(Gate g) {
        Gate old = gate;
        gate = g;
        undo.add(() -> gate = old);
    }

    /** The first one that answers counts. */
    public void helper(Helper h) {
        add(helpers, h);
    }

    public void remover(Remover r) {
        Remover old = remover;
        remover = r;
        undo.add(() -> remover = old);
    }

    public void jobs(Jobs j) {
        Jobs old = jobs;
        jobs = new ShownJobs(j);
        undo.add(() -> jobs = old);
    }

    public void sizes(Sizes s) {
        Sizes old = sizes;
        sizes = s;
        undo.add(() -> sizes = old);
    }

    // Using.

    public Jobs jobs() {
        return jobs;
    }

    public Sizes sizes() {
        return sizes;
    }

    /** Null if there is none. Then the normal {@link FileSource#delete} has to do. */
    public Remover remover() {
        return remover;
    }

    public List<Helper> helpers() {
        return helpers;
    }

    /** A source that can read this real path although Android keeps it closed for apps, or null. */
    public FileSource forPath(String realPath) {
        for (Helper h : helpers) {
            FileSource s = h.forPath(realPath);
            if (s != null) return s;
        }
        return null;
    }

    public List<Action> actions() {
        return new ArrayList<>(actions);
    }

    public List<PlaceGroup> places() {
        return new ArrayList<>(places);
    }

    public List<Tool> tools() {
        return new ArrayList<>(tools);
    }

    public Dress dress(FileSource source) {
        return dresses.get(Sources.prefix(source.id()));
    }

    /** Who can make a small picture of this file, or null. */
    public ThumbMaker thumbMaker(FileItem item) {
        for (ThumbMaker t : thumbs) {
            if (t.fits(item)) return t;
        }
        return null;
    }

    /** Who shows the inside of this file or folder, or null. */
    public FolderFile folderFile(FileSource source, FileItem item) {
        for (FolderFile f : folderFiles) {
            if (f.fits(source, item)) return f;
        }
        return null;
    }

    Solver solver(String source) {
        return solvers.get(Sources.prefix(source));
    }

    /** Stands in until the file operations are there. */
    private static final class NoJobs implements Jobs {
        private static void no() {
            Say.it("This build can't change files.");
        }

        @Override
        public void copy(FileSource from, List<String> paths, FileSource to, String folder) {
            no();
        }

        @Override
        public void move(FileSource from, List<String> paths, FileSource to, String folder) {
            no();
        }

        @Override
        public void trash(FileSource from, List<String> paths) {
            no();
        }

        @Override
        public void rename(FileSource source, String path) {
            no();
        }

        @Override
        public List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) {
            List<Done> all = new ArrayList<>();
            for (Step s : steps) all.add(new Done(s, null, "This build can't change files."));
            return all;
        }

        /** Runs it all the same, with a sign, so that parts can try their work. */
        @Override
        public void start(String title, Job job) {
            Sign sign = new Sign(null, null).text(title);
            sign.onStop(Work.run(stop -> {
                long[] total = {-1, -1};
                sign.show();
                try {
                    job.run(new Progress() {
                        @Override
                        public void total(long bytes, long files) {
                            total[0] = bytes;
                            total[1] = files;
                        }

                        @Override
                        public void done(long bytes, long files) {
                            if (total[0] > 0 && bytes >= 0) sign.part(bytes / (double) total[0]);
                            else if (total[1] > 0) sign.part(files / (double) total[1]);
                        }

                        @Override
                        public void now(String what) {
                            sign.text(title + ": " + what);
                        }
                    }, stop);
                } finally {
                    sign.hide();
                }
                return null;
            }, x -> Say.it(title + ": done"), Say::failed)::stop);
        }

        @Override
        public void restore(String trashed, Stop stop) throws IOException {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "This build can't bring anything back from the trash.");
        }

        @Override
        public void tidy(Stop stop) {
        }
    }

    private static final class NoSizes implements Sizes {
        @Override
        public Closeable show(FileSource source, String folder, Consumer<Collection<String>> changed) {
            return () -> { };
        }

        @Override
        public Size get(FileSource source, String folder) {
            return null;
        }
    }
}
