package dev.crossbeat.core;

import android.app.DownloadManager;
import android.content.Context;
import android.content.res.Resources;
import android.database.Cursor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Map;

/** Only what works without ML Kit. The rest needs a device. */
public final class GoogleEngineTest extends Test {
    private final Object[][] downloads = {
            {1L, "https://example.com/models/en_fr.zip", (long) DownloadManager.STATUS_RUNNING, 1000L},
            {2L, "https://example.com/models/en_iw.zip", (long) DownloadManager.STATUS_PAUSED, 0L},
            {3L, "https://example.com/songs/en_xx.zip", (long) DownloadManager.STATUS_RUNNING, 5L}};

    private Context context() {
        Device.App app = new Device(dir).install("com.example.music", "Music", "made-up");
        app.downloads = new DownloadManager() {
            @Override
            public Cursor query(Query query) {
                return new Rows();
            }
        };
        app.resources = new Resources() {
            @Override
            public int getIdentifier(String name, String type, String packageName) {
                return (packageName + ":" + type + "/" + name).equals("com.example.music:raw/translate_models_metadata") ? 7 : 0;
            }

            @Override
            public InputStream openRawResource(int id) {
                if (id != 7) throw new NotFoundException();
                try {
                    return new FileInputStream(new File(core, "translate/libs/res/raw/translate_models_metadata.json"));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        return app;
    }

    private final class Rows implements Cursor {
        private int row = -1;

        @Override
        public boolean moveToFirst() {
            row = 0;
            return true;
        }

        @Override
        public boolean moveToNext() {
            return ++row < downloads.length;
        }

        @Override
        public int getColumnIndexOrThrow(String name) {
            return Arrays.asList("_id", "uri", "status", "bytes_so_far").indexOf(name);
        }

        @Override
        public String getString(int column) {
            return (String) downloads[row][column];
        }

        @Override
        public long getLong(int column) {
            return (Long) downloads[row][column];
        }

        @Override
        public void close() {
        }
    }

    public void everyLanguageHasASize() {
        Engine engine = new GoogleEngine(context());
        for (Language l : Languages.all()) {
            if (!l.code.equals("en")) between(30e6, 50e6, engine.size(l.code));
        }
        eq(0L, engine.size("en"));
    }

    public void findsItsDownloads() {
        Map<String, Engine.Progress> found = new GoogleEngine(context()).downloads();
        eq(2, found.size());
        eq(1000L, found.get("fr").done);
        no(found.get("fr").waits);
        yes(found.get("he").waits);
    }
}
