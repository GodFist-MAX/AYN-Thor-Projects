package dev.crossbeat.core;

import android.app.DownloadManager;
import android.content.Context;
import android.content.res.Resources;
import android.database.Cursor;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.MlKit;
import com.google.mlkit.common.MlKitException;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Google's ML Kit. From the moment it starts, it reports to Google how it's used. So it starts as late as possible:
 * with the first language that is downloaded, deleted, or translated. {@link #size} and {@link #downloads} do without.
 */
final class GoogleEngine implements Engine {
    private static final long LONGEST_S = 60;
    /** For the whole app: ML Kit can be started only once. */
    private static boolean started;

    private final Context context;
    private final ExecutorService threads = Executors.newCachedThreadPool(work -> {
        Thread t = new Thread(work, "translate");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private Map<String, Long> sizes;

    GoogleEngine(Context context) {
        this.context = context;
    }

    private static synchronized void start(Context context) {
        if (!started) MlKit.initialize(context);
        started = true;
    }

    private RemoteModelManager models() {
        start(context);
        return RemoteModelManager.getInstance();
    }

    private static TranslateRemoteModel model(String language) {
        return new TranslateRemoteModel.Builder(language).build();
    }

    /** What ML Kit calls a model. Each one translates to English and back, and Hebrew has its old code there. */
    private static String pair(String language) {
        String code = language.equals("he") ? "iw" : language;
        return code.compareTo("en") < 0 ? code + "_en" : "en_" + code;
    }

    @Override
    public synchronized long size(String language) {
        if (sizes == null) {
            sizes = new HashMap<>();
            Resources resources = context.getResources();
            // ML Kit's own list. An app without generated constants finds it by its name.
            int id = resources.getIdentifier("translate_models_metadata", "raw", context.getPackageName());
            try (InputStream in = resources.openRawResource(id)) {
                JSONObject list = Json.parse(new String(Disk.read(in, 1 << 20), StandardCharsets.UTF_8));
                JSONObject pairs = list == null ? null : list.optJSONObject("PKG_HIGH");
                for (Language l : Languages.all()) {
                    JSONObject model = pairs == null ? null : pairs.optJSONObject(pair(l.code));
                    if (model != null) sizes.put(l.code, Json.number(model, "DL_SZ", 0, Long.MAX_VALUE, 0));
                }
            } catch (IOException | Resources.NotFoundException e) {
                // Without its resources ML Kit doesn't work either, and says so when it's used.
            }
        }
        return sizes.getOrDefault(language, 0L);
    }

    @Override
    public void download(String language, Consumer<MusicException> done) {
        boolean again = cancelled.remove(language);
        // The download, and next to it what comes out of it.
        long needed = 3 * size(language);
        if (context.getNoBackupFilesDir().getUsableSpace() < needed) {
            done.accept(new MusicException(MusicException.STORAGE, "There isn't enough free space. This needs " + needed / 1_000_000 + " MB while it's downloading."));
            return;
        }
        load(language, again, done);
    }

    /** @param again after a cancellation, when ML Kit may still wait for the download that Android no longer has */
    private void load(String language, boolean again, Consumer<MusicException> done) {
        models().download(model(language), new DownloadConditions.Builder().build()).addOnCompleteListener(threads, task -> {
            if (task.isSuccessful()) done.accept(null);
            else if (again) load(language, false, done);
            else done.accept(problem(task.getException(), "The language couldn't be downloaded. Try again."));
        });
    }

    /** ML Kit can't stop a download. It's one of Android's, and Android can, once ML Kit has asked for it. */
    @Override
    public void cancel(String language) {
        cancelled.add(language);
        threads.execute(() -> {
            try {
                for (int i = 0; i < 40 && cancelled.contains(language) && !remove(language); i++) Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private boolean remove(String language) {
        DownloadManager manager = context.getSystemService(DownloadManager.class);
        boolean[] removed = {false};
        each((name, cursor) -> {
            if (name.equals(language)) removed[0] |= manager.remove(cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))) > 0;
        });
        return removed[0];
    }

    private interface Download {
        void at(String language, Cursor cursor);
    }

    /** Goes through the app's downloads that are languages. */
    private void each(Download action) {
        Map<String, String> languages = new HashMap<>();
        for (Language l : Languages.all()) languages.put(pair(l.code) + ".zip", l.code);
        DownloadManager manager = context.getSystemService(DownloadManager.class);
        try (Cursor c = manager.query(new DownloadManager.Query())) {
            while (c != null && c.moveToNext()) {
                String uri = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI));
                String language = uri == null ? null : languages.get(uri.substring(uri.lastIndexOf('/') + 1));
                if (language != null) action.at(language, c);
            }
        }
    }

    @Override
    public Map<String, Progress> downloads() {
        Map<String, Progress> out = new HashMap<>();
        each((language, c) -> {
            int status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            out.put(language, new Progress(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)), status == DownloadManager.STATUS_PAUSED));
        });
        return out;
    }

    @Override
    public void delete(String language) throws MusicException {
        await(models().deleteDownloadedModel(model(language)), "The language couldn't be deleted. Try again.");
        try {
            // ML Kit leaves about 12 MB of each one behind.
            Disk.delete(new File(context.getNoBackupFilesDir(), "com.google.mlkit.translate.models/" + pair(language)));
        } catch (IOException e) {
            // The language is gone all the same.
        }
    }

    @Override
    public Set<String> downloaded() throws MusicException {
        Set<String> out = new HashSet<>();
        for (TranslateRemoteModel m : await(models().getDownloadedModels(TranslateRemoteModel.class), "The languages couldn't be read. Try again.")) {
            out.add(m.getLanguage());
        }
        return out;
    }

    @Override
    public Session open(String from, String to) {
        start(context);
        Translator translator = Translation.getClient(new TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build());
        return new Session() {
            @Override
            public String translate(String line) throws MusicException {
                return await(translator.translate(line), "The lyrics couldn't be translated. Try again, or delete the language and download it anew.");
            }

            @Override
            public void close() {
                translator.close();
            }
        };
    }

    private static <T> T await(Task<T> task, String failed) throws MusicException {
        try {
            return Tasks.await(task, LONGEST_S, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusicException(MusicException.CANCELLED, "The translation was stopped.", e);
        } catch (TimeoutException e) {
            throw new MusicException(MusicException.TIMEOUT, "The translation took too long. Try again.", e);
        } catch (ExecutionException e) {
            throw problem(e.getCause(), failed);
        }
    }

    private static MusicException problem(Throwable e, String failed) {
        int code = e instanceof MlKitException ? ((MlKitException) e).getErrorCode() : MlKitException.UNKNOWN;
        switch (code) {
            case MlKitException.NOT_ENOUGH_SPACE:
                return new MusicException(MusicException.STORAGE, "There isn't enough free space for the language.", e);
            case MlKitException.NETWORK_ISSUE:
            case MlKitException.UNAVAILABLE:
                return new MusicException(MusicException.OFFLINE, "Google's server can't be reached. Check the internet connection and try again.", e);
            default:
                return new MusicException(MusicException.BAD_RESPONSE, failed, e);
        }
    }
}
