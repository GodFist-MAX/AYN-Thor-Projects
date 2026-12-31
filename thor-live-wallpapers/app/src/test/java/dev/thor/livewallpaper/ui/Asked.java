package dev.thor.livewallpaper.ui;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Library;

import java.util.ArrayList;
import java.util.List;

/** Writes down what the deck asks the activity to do. */
class Asked implements Deck.Host {
    final List<String> log = new ArrayList<>();

    /** Everything asked since the last call. */
    List<String> take() {
        List<String> out = List.copyOf(log);
        log.clear();
        return out;
    }

    @Override
    public void changed() {
    }

    @Override
    public void say(String text, Deck.Tone tone) {
        log.add(tone + ": " + text);
    }

    @Override
    public void put(Target target, Library.Item item) {
        log.add("put " + item.id + " on " + target);
    }

    @Override
    public void clear(Target target) {
        log.add("clear " + target);
    }

    @Override
    public void delete(Library.Item item) {
        log.add("delete " + item.id);
    }

    @Override
    public void setScale(Fit.Scale scale) {
        log.add("scale " + scale);
    }

    @Override
    public void setLkdFps(int fps) {
        log.add("lkd " + fps);
    }

    @Override
    public void setOtherFps(int fps) {
        log.add("other " + fps);
    }

    @Override
    public void openFile() {
        log.add("file");
    }

    @Override
    public void openPictures() {
        log.add("pictures");
    }

    @Override
    public void openLink() {
        log.add("link");
    }

    @Override
    public void closeLink() {
        log.add("close link");
    }

    @Override
    public void openWallpaperSetting() {
        log.add("wallpaper setting");
    }

    @Override
    public void leave() {
        log.add("leave");
    }
}
