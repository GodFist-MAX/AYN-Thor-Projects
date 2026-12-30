package dev.crossbeat.music;

import android.view.View;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.Extensions;
import dev.crossbeat.core.Playlist;

import java.util.ArrayList;
import java.util.List;

/** What the paired extensions add to the library: playlists, and liked, saved, and uploaded songs of each. */
final class ExtensionList implements Grid.Source {
    private static final Extensions.Section[] SECTIONS = Extensions.Section.values();
    private static final String[] NAMES = {"Playlists", "Liked songs", "Saved songs", "Uploads"};
    private static final int[] ICONS = {R.drawable.ic_queue, R.drawable.ic_heart, R.drawable.ic_check, R.drawable.ic_import};

    private final Tab tab;
    final Grid grid;
    private List<Extension> paired = new ArrayList<>();

    ExtensionList(Tab tab) {
        this.tab = tab;
        grid = new Grid(tab.getContext(), 1, Songs.HEIGHT, 0, this);
    }

    void refresh() {
        paired = tab.app.paired();
        grid.refresh();
    }

    @Override
    public int count() {
        return paired.size() * SECTIONS.length;
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(tab.getContext(), Songs.HEIGHT);
        int s = position % SECTIONS.length;
        return r.text(NAMES[s], paired.get(position / SECTIONS.length).label, "").art(null, ICONS[s]).use(() -> click(position));
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        Extension e = paired.get(position / SECTIONS.length);
        int s = position % SECTIONS.length;
        Extensions all = tab.app.extensions;
        tab.open(Remote.level(tab, NAMES[s], e.label, new Remote(tab.deck, e.label, e.label + " has nothing in this list.",
                token -> all.library(e.packageName, SECTIONS[s], token), p -> playlist(e, p)), SECTIONS[s] != Extensions.Section.PLAYLISTS));
    }

    private void playlist(Extension e, Playlist p) {
        tab.open(Remote.level(tab, p.title, e.label, new Remote(tab.deck, p.title, "This playlist is empty.",
                token -> tab.app.extensions.playlist(e.packageName, p.id, token), x -> {}), true));
    }
}
