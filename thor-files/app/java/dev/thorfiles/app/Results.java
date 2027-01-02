package dev.thorfiles.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.SparseArray;

import dev.thorfiles.ui.Say;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Starts other activities on the display in use, and hands their answers to whoever wanted them. */
final class Results {
    private static final SparseArray<BiConsumer<Integer, Intent>> WAITING = new SparseArray<>();
    private static final SparseArray<Consumer<Boolean>> ASKED = new SparseArray<>();
    private static int next = 100;

    private Results() {
    }

    static void start(DeckActivity on, Intent i, BiConsumer<Integer, Intent> done) {
        int code = next++;
        if (done != null) WAITING.put(code, done);
        try {
            if (done == null) on.startActivity(i);
            else on.startActivityForResult(i, code);
        } catch (ActivityNotFoundException | SecurityException e) {
            WAITING.remove(code);
            Say.it("No app on this device can do that.");
        }
    }

    static void permission(DeckActivity on, String name, Consumer<Boolean> done) {
        if (on.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) {
            done.accept(true);
            return;
        }
        int code = next++;
        ASKED.put(code, done);
        on.requestPermissions(new String[] {name}, code);
    }

    static void result(int code, int result, Intent data) {
        BiConsumer<Integer, Intent> done = WAITING.get(code);
        WAITING.remove(code);
        if (done != null) done.accept(result, data);
    }

    static void permission(int code, int[] grants) {
        Consumer<Boolean> done = ASKED.get(code);
        ASKED.remove(code);
        if (done != null) done.accept(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
    }
}
