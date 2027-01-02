package dev.thorfiles.gallery;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.view.View;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lets a script open folders, to take pictures and to try things:
 * {@code adb shell am broadcast -a dev.thorfiles.GO --es a /Pictures --es b /Download}. With {@code --es at coast.jpg}
 * the focus goes to this file, and with {@code --es tab /Music} the folder opens in a new tab of the pane in use. {@code --es settings look} opens a page of the settings,
 * {@code --es screens one} or {@code both} chooses the displays, {@code --es say Undone} is a message, and
 * {@code --es choose folder} or {@code file} asks for a place. {@code --es tool ops.trash} opens a tool,
 * {@code --es open /Tries/film.mp4} a file, and {@code --es act ops.rename} does something with what is marked in the
 * pane in use, or else with the row that has the focus. Each time it answers with what is in use: the pane and
 * what is marked there, the display, and what has the focus. With {@code --ez item true} it says which row that is and
 * where its middle is on the display.
 */
final class Remote extends BroadcastReceiver {
    static void start(Context c) {
        c.registerReceiver(new Remote(), new IntentFilter("dev.thorfiles.GO"));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String at = i.getStringExtra("at");
        go(i.getStringExtra("a"), at, Deck.first(), false);
        go(i.getStringExtra("b"), at, Deck.second(), false);
        go(i.getStringExtra("tab"), null, Deck.front(), true);
        String page = i.getStringExtra("settings"), screens = i.getStringExtra("screens"), words = i.getStringExtra("say");
        if (page != null) Deck.settings(page);
        if (screens != null) Deck.screens(screens.equals("both"));
        if (words != null) Say.it(words, "Redo", () -> Say.it("Redone"));
        String what = i.getStringExtra("choose");
        if (what != null && what.equals("file")) Deck.saveAs("Save as", Deck.front().spot(), "new.txt", s -> Say.it(s.toString()));
        else if (what != null) Deck.chooseFolder("Copy to", null, s -> Say.it(s.toString()));
        String tool = i.getStringExtra("tool"), act = i.getStringExtra("act"), file = i.getStringExtra("open");
        if (tool != null) Deck.openTool(tool);
        if (act != null) act(act, Deck.front());
        if (file != null) spot(file, Deck::openFile);
        if (isOrderedBroadcast()) setResultData(i.hasExtra("item") ? item() : state());
    }

    /** The row with the focus in the pane in use, and its folder. */
    private static String item() {
        Pane p = Deck.front();
        return (p.spot() == null ? "places" : p.spot().path + ": " + (p.current() == null ? "nothing" : p.current().name)) + middle(Stages.front());
    }

    private static String middle(Stage s) {
        View f = s == null ? null : s.focus();
        if (f == null) return "";
        Rect r = new Rect();
        if (!(f instanceof PadView) || !((PadView) f).ring(r)) r.set(0, 0, f.getWidth(), f.getHeight());
        int[] at = new int[2];
        f.getLocationOnScreen(at);
        return " @" + (at[0] + r.centerX()) + "," + (at[1] + r.centerY());
    }

    private static String state() {
        Pane p = Deck.front();
        Stage s = Stages.front();
        View f = s == null ? null : s.focus();
        return (p == Deck.first() ? "first" : "second") + " pane, " + p.marked().size() + " marked, "
                + (s == null ? "no display" : (s.top ? "top" : "bottom") + (Deck.onBoth() ? "" : " alone") + (s.ringShows() ? ", ring" : ", focus") + " on " + name(f) + (s.front() == null ? "" : ", with an overlay"));
    }

    private static String name(View v) {
        if (v == null) return "nothing";
        CharSequence d = v.getContentDescription();
        return d == null ? v.getClass().getSimpleName() : d.toString();
    }

    private static void go(String folder, String item, Pane p, boolean tab) {
        if (folder == null) return;
        spot(folder, s -> {
            if (tab) p.newTab(s);
            else p.go(s, item == null ? null : s.child(item).path);
        });
    }

    private static void spot(String path, Consumer<Spot> then) {
        Work.run(stop -> Spot.parse(path.startsWith("/") ? Spot.save(Volumes.INTERNAL, path) : path), then::accept, Say::failed);
    }

    private static void act(String id, Pane p) {
        List<FileItem> items = !p.marked().isEmpty() ? p.marked() : p.current() == null ? new ArrayList<>() : List.of(p.current());
        Spot at = p.spot(), other = (p == Deck.first() ? Deck.second() : Deck.first()).spot();
        for (Action a : Registry.get().actions()) {
            if (a.id.equals(id)) a.start(new Pick(p, at.source, at.path, items, other));
        }
    }
}
