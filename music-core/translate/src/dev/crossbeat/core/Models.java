package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which languages are on the device, and which are on their way. It keeps its own record, because asking the engine
 * would start it. A download that was running when the app was closed goes on with the first question here.
 */
final class Models {
    /** Every other language is translated by way of this one, and it's always there. */
    static final String PIVOT = "en";
    private static final int MAX_BYTES = 10_000, MAX_CODE = 20;

    private static final class Entry {
        LanguageModel.State state = LanguageModel.State.MISSING;
        MusicException problem;
        /** Counts downloads and cancellations: the answer to an earlier one no longer matters. */
        int turn;
    }

    private final Engine engine;
    private final File file;
    private Map<String, Entry> entries;

    Models(Engine engine, File file) {
        this.engine = engine;
        this.file = file;
    }

    private Map<String, Entry> entries() {
        if (entries != null) return entries;
        entries = new HashMap<>();
        for (Language l : Languages.all()) if (!l.code.equals(PIVOT)) entries.put(l.code, new Entry());
        JSONObject saved = null;
        try {
            byte[] data = Disk.read(file, MAX_BYTES);
            if (data != null) saved = Json.parse(new String(data, StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Then everything counts as missing, and a download finds what is there at once.
        }
        if (saved == null) return entries;
        restore(saved, "ready", LanguageModel.State.READY);
        for (String code : restore(saved, "loading", LanguageModel.State.DOWNLOADING)) start(code);
        return entries;
    }

    private List<String> restore(JSONObject saved, String name, LanguageModel.State state) {
        List<String> codes = Json.texts(saved.optJSONArray(name), entries.size(), MAX_CODE);
        codes.retainAll(entries.keySet());
        for (String code : codes) entries.get(code).state = state;
        return codes;
    }

    private void save() {
        JSONArray ready = new JSONArray(), loading = new JSONArray();
        entries.forEach((code, e) -> {
            if (e.state == LanguageModel.State.READY) ready.put(code);
            if (e.state == LanguageModel.State.DOWNLOADING) loading.put(code);
        });
        try {
            Disk.write(file, Json.put(Json.put(new JSONObject(), "ready", ready), "loading", loading).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // As above.
        }
    }

    synchronized boolean ready(Collection<String> codes) {
        for (String code : codes) if (!code.equals(PIVOT) && entries().get(code).state != LanguageModel.State.READY) return false;
        return true;
    }

    /** All of them by name, or those of these languages that aren't there. */
    synchronized List<LanguageModel> list(Collection<String> missingOf) {
        Map<String, Entry> entries = entries();
        boolean loading = false;
        for (Entry e : entries.values()) loading |= e.state == LanguageModel.State.DOWNLOADING;
        Map<String, Engine.Progress> downloads = loading ? engine.downloads() : Collections.emptyMap();
        List<LanguageModel> out = new ArrayList<>();
        for (Language l : Languages.all()) {
            Entry e = entries.get(l.code);
            if (e == null || missingOf != null && (e.state == LanguageModel.State.READY || !missingOf.contains(l.code))) continue;
            Engine.Progress p = e.state == LanguageModel.State.DOWNLOADING ? downloads.get(l.code) : null;
            MusicException problem = p == null || !p.waits ? e.problem
                    : new MusicException(MusicException.OFFLINE, "The download waits for an internet connection.");
            out.add(new LanguageModel(l.code, l.name, engine.size(l.code), e.state, p == null ? -1 : p.done, problem));
        }
        return out;
    }

    synchronized void download(String code) {
        Entry e = entries().get(code);
        if (e == null || e.state != LanguageModel.State.MISSING) return;
        start(code);
        save();
    }

    private void start(String code) {
        Entry e = entries.get(code);
        e.state = LanguageModel.State.DOWNLOADING;
        e.problem = null;
        int turn = ++e.turn;
        engine.download(code, problem -> finished(code, turn, problem));
    }

    private synchronized void finished(String code, int turn, MusicException problem) {
        Entry e = entries.get(code);
        if (turn == e.turn) {
            e.state = problem == null ? LanguageModel.State.READY : LanguageModel.State.MISSING;
            e.problem = problem;
        } else if (problem == null && e.state == LanguageModel.State.MISSING) {
            // It was cancelled, and came all the same.
            remove(code, e);
        }
        save();
    }

    synchronized void cancel(String code) {
        Entry e = entries().get(code);
        if (e == null || e.state != LanguageModel.State.DOWNLOADING) return;
        e.turn++;
        e.state = LanguageModel.State.MISSING;
        save();
        engine.cancel(code);
    }

    synchronized void delete(String code) {
        Entry e = entries().get(code);
        if (e == null || e.state != LanguageModel.State.READY) return;
        remove(code, e);
        save();
    }

    private void remove(String code, Entry e) {
        try {
            engine.delete(code);
            e.state = LanguageModel.State.MISSING;
            e.problem = null;
        } catch (MusicException x) {
            e.state = LanguageModel.State.READY;
            e.problem = x;
        }
    }

    /** Both have to be {@link #ready}. */
    Engine.Session open(String from, String to) {
        return engine.open(from, to);
    }

    /** Whether one of these is gone although it was there. Then it counts as missing from now on. */
    synchronized boolean lost(String... codes) {
        boolean lost = false;
        try {
            Collection<String> there = engine.downloaded();
            for (String code : codes) {
                if (code.equals(PIVOT) || there.contains(code)) continue;
                entries().get(code).state = LanguageModel.State.MISSING;
                lost = true;
            }
        } catch (MusicException e) {
            return false;
        }
        if (lost) save();
        return lost;
    }
}
