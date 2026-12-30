package dev.crossbeat.music;

import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.DeadObjectException;

import dev.crossbeat.core.Extension;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** An extension that isn't paired, was replaced, hangs, or crashes. */
final class ExtensionFilesTest extends Test {
    private static final Uri SONG = Uri.parse(SampleFiles.SONG);

    private final App app = new App();
    private final SampleFiles sample = new SampleFiles();
    /** What is installed at this moment. */
    private volatile List<Extension> now = SampleFiles.extension(Extension.State.PAIRED);
    private final ExtensionFiles files = new ExtensionFiles(app) {
        @Override
        List<Extension> now() {
            return now;
        }
    };

    private void fails(Uri u, int seconds) {
        app.resolver = sample;
        try {
            files.open(u, seconds, file -> true);
        } catch (IOException e) {
            return;
        }
        throw new AssertionError("it opened");
    }

    void opensAFileAndClosesIt() throws IOException {
        app.resolver = sample;
        AssetFileDescriptor used = files.open(SONG, 10, file -> {
            no(file.closed);
            return file;
        });
        eq(SampleFiles.SONG, used.name);
        yes(used.closed);
    }

    void onlyAPairedOneIsAsked() {
        for (Extension.State s : Extension.State.values()) {
            now = app.extensionList = SampleFiles.extension(s);
            eq(s == Extension.State.PAIRED, files.offers(SONG));
            if (s != Extension.State.PAIRED) fails(SONG, 10);
        }
        now = app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        Uri other = Uri.parse("content://com.example.other/songs/1");
        no(files.offers(other));
        fails(other, 10);
        yes(sample.asked.isEmpty());
        // The device's own songs and the web have nothing to do with it.
        yes(files.offers(Uri.parse("content://media/external/audio/media/7")));
        yes(files.offers(Uri.parse("https://example.com/7.mp3")));
    }

    void aReplacedOneIsNotAsked() {
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        now = SampleFiles.extension(Extension.State.CHANGED);
        fails(SONG, 10);
        yes(sample.asked.isEmpty());
    }

    void aCrashOrAMissingFileOnlyFailsTheFile() throws IOException {
        sample.answer = u -> {
            throw new DeadObjectException();
        };
        fails(SONG, 10);
        sample.answer = u -> {
            throw new FileNotFoundException();
        };
        fails(SONG, 10);
        sample.answer = u -> null;
        fails(SONG, 10);
        sample.answer = u -> new AssetFileDescriptor("fine");
        eq("fine", files.open(SONG, 10, file -> file.name));
    }

    void givesUpAfterAWhile() {
        CountDownLatch stuck = new CountDownLatch(1);
        sample.answer = u -> hang(stuck);
        fails(SONG, 0);
        stuck.countDown();
    }

    void withAllOfThemStuckTheNextFailsAtOnce() throws Exception {
        CountDownLatch stuck = new CountDownLatch(1), arrived = new CountDownLatch(ExtensionFiles.THREADS);
        sample.answer = u -> {
            arrived.countDown();
            return hang(stuck);
        };
        for (int i = 0; i < ExtensionFiles.THREADS; i++) new Thread(() -> fails(SONG, 60)).start();
        arrived.await();
        fails(SONG, 60);
        eq(ExtensionFiles.THREADS, sample.asked.size());
        stuck.countDown();
    }

    /** Nothing can interrupt a call to another app. */
    private static AssetFileDescriptor hang(CountDownLatch stuck) {
        while (true) {
            try {
                stuck.await();
                return null;
            } catch (InterruptedException e) {
                // Goes on waiting.
            }
        }
    }
}
