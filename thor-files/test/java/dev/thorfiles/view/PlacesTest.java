package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.EmptySource;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class PlacesTest {
    /** A source of which only the name and the abilities count. */
    private static FileSource named(String id, Can... can) {
        return new EmptySource(id, null) {
            @Override
            public Set<Can> can() {
                return new HashSet<>(Arrays.asList(can));
            }
        };
    }

    private static Spot inArchive(Spot file, String path) {
        return new Spot(new EmptySource("archive:" + file.save(), file), path);
    }

    private static String written(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static Places.Place at(long at) {
        return new Places.Place(at, 100, 1, null);
    }

    @Test
    public void comesBackAfterARestart() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        Spot film = new Spot(named("a"), "/Films/My film.mkv");
        Check.that(p.get(film, 5) == null, "nothing yet");
        Map<String, String> with = new HashMap<>();
        with.put("subtitles", "en.srt");
        p.put(film, 5, new Places.Place(1234, 9999, 77, with));
        p.write();
        p = new Places(f);
        Places.Place got = p.get(film, 5);
        Check.same("1234 9999 77 {subtitles=en.srt}", got.at + " " + got.of + " " + got.time + " " + got.with);
        Check.that(p.get(film, 6) == null, "another size is another film");
        Check.that(p.get(new Spot(named("b"), film.path), 5) == null, "another source is another film");
        p.put(film, 5, null);
        p.write();
        Check.that(new Places(f).get(film, 5) == null, "forgotten");
    }

    @Test
    public void oldOnesGo() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        FileSource s = named("a");
        for (int i = 0; i < 1100; i++) {
            p.put(new Spot(s, "/" + i), 1, at(i));
            p.put(new Spot(s, "/0"), 1, at(i));
        }
        p.write();
        p = new Places(f);
        Check.same(1099L, p.get(new Spot(s, "/0"), 1).at);
        Check.same(1099L, p.get(new Spot(s, "/1099"), 1).at);
        Check.that(p.get(new Spot(s, "/5"), 1) == null, "the oldest is gone");
    }

    @Test
    public void aFolderThatWentAwayIsForgotten() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        FileSource s = named("a");
        Spot film = new Spot(s, "/Films/Sea/a.mkv"), other = new Spot(s, "/Films/Seaside.mkv"), elsewhere = new Spot(named("b"), film.path);
        for (Spot i : new Spot[] {film, other, elsewhere}) p.put(i, 5, at(50));
        p.forget("a", "/Films/Sea");
        Check.that(p.get(film, 5) == null && p.get(other, 5) != null && p.get(elsewhere, 5) != null, "only what was in the folder");
        p.write();
        p = new Places(f);
        p.forget("a", other.path);
        Check.that(p.get(other, 5) == null && p.get(elsewhere, 5) != null, "only the file");
        p.forget("b", "/");
        Check.that(p.get(elsewhere, 5) == null, "the whole source");
    }

    @Test
    public void privateSourcesLeaveNothingBehind() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        Spot film = new Spot(named("vault", Can.PRIVATE), "/a.mkv");
        p.put(film, 5, at(50));
        p.write();
        Check.same(50L, p.get(film, 5).at);
        Check.that(new Places(f).get(film, 5) == null, "only as long as the app runs");
        p.locked("other");
        Check.same(50L, p.get(film, 5).at);
        p.locked("vault");
        p.put(film, 5, at(60));
        Check.that(p.get(film, 5) == null, "gone with the lock, also what comes too late");
        p.put(film, 5, at(70));
        Check.same(70L, p.get(film, 5).at);
    }

    @Test
    public void anArchiveInAPrivatePlaceIsPrivateToo() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        Spot film = inArchive(new Spot(named("vault", Can.PRIVATE), "/b.zip"), "/b.mkv");
        p.put(film, 5, at(50));
        p.write();
        Check.same(50L, p.get(film, 5).at);
        Check.that(!f.exists() || !written(f).contains("b.mkv"), "nothing is written");
        p.locked("vault");
        p.put(film, 5, at(60));
        Check.that(p.get(film, 5) == null, "gone with the lock around it");
    }

    @Test
    public void aPlaceGoesWithItsFile() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        FileSource a = named("a"), b = named("b");
        Spot film = new Spot(a, "/Films/Sea/a.mkv"), book = new Spot(a, "/old.epub"), other = new Spot(a, "/old.epub.txt");
        Spot inZip = inArchive(new Spot(a, "/Films/More.zip"), "/c.mkv");
        for (Spot s : new Spot[] {film, book, other, inZip}) p.put(s, 5, at(50));
        p.moved("a", "/old.epub", "a", "/new.epub", false);
        p.moved("a", "/Films", "b", "/Cinema", false);
        p.write();
        p = new Places(f);
        for (Spot s : new Spot[] {film, book, inZip}) Check.that(p.get(s, 5) == null, s + " isn't there any more");
        for (Spot s : new Spot[] {new Spot(b, "/Cinema/Sea/a.mkv"), new Spot(a, "/new.epub"), other, inArchive(new Spot(b, "/Cinema/More.zip"), "/c.mkv")})
            Check.that(p.get(s, 5) != null && p.get(s, 5).at == 50, s + " has the place");
        p.forget("b", "/Cinema/More.zip");
        Check.that(p.get(inArchive(new Spot(b, "/Cinema/More.zip"), "/c.mkv"), 5) == null, "gone with its archive");
    }

    @Test
    public void whatWentToAPrivatePlaceIsWrittenDownNoMore() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        FileSource a = named("a"), vault = named("vault", Can.PRIVATE);
        p.put(new Spot(a, "/Films/a.mkv"), 5, at(50));
        p.write();
        Check.that(written(f).contains("a.mkv"), "its name is in the file");
        p.moved("a", "/Films", "vault", "/Hidden", true);
        p.write();
        Spot film = new Spot(vault, "/Hidden/a.mkv");
        Check.same(50L, p.get(film, 5).at);
        Check.that(!written(f).contains("a.mkv"), "neither its old nor its new name is");
        p.moved("vault", "/Hidden", "a", "/Back", false);
        p.write();
        Check.same(50L, new Places(f).get(new Spot(a, "/Back/a.mkv"), 5).at);
        p.moved("a", "/Back", "vault", "/Hidden", true);
        p.locked("vault");
        Check.that(p.get(film, 5) == null, "gone with the lock");
    }

    @Test
    public void damagedFilesAreNoProblem() throws IOException {
        File f = new File(Check.folder(), "places");
        Places p = new Places(f);
        Spot film = new Spot(named("a"), "/a");
        p.put(film, 5, at(50));
        p.write();
        byte[] b = Files.readAllBytes(f.toPath());
        for (int n = 0; n < b.length; n++) {
            Files.write(f.toPath(), Arrays.copyOf(b, n));
            p = new Places(f);
            p.put(film, 5, at(60));
            p.write();
            Check.same(60L, new Places(f).get(film, 5).at);
        }
    }

    @Test
    public void whereFilmsGoOn() {
        long hour = 3_600_000;
        Check.that(Places.goesOn(hour, false) && Places.goesOn(hour, true), "an hour");
        Check.that(!Places.goesOn(60_000, false) && !Places.goesOn(4 * 60_000, true), "a clip, a song");
        Check.that(Places.film(5_000, hour, null, 1) == null, "just started");
        Check.that(Places.film(hour - 30_000, hour, null, 1) == null, "the names at the end");
        Places.Place p = Places.film(hour / 2, hour, null, 1);
        Check.same(hour / 2 - 3000, Places.start(p, hour));
        Check.same(0L, Places.start(p, hour / 4));
        Check.same(0L, Places.start(null, hour));
    }
}
