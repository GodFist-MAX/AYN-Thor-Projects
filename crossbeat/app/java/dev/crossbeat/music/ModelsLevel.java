package dev.crossbeat.music;

import android.view.View;
import android.widget.FrameLayout;

import dev.crossbeat.core.LanguageModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The languages that the translation has on this device, and those it can download. */
final class ModelsLevel extends Level implements Grid.Source, Songbook.Listener {
    private final Songbook book = app.songbook;
    private final Grid grid;
    private final FrameLayout body = new FrameLayout(getContext());
    private Blank blank;
    /** What is here comes first. The order stays while the page is open, so no row runs away from the highlight. */
    private final List<String> order = new ArrayList<>();

    ModelsLevel(Tab tab) {
        super(tab, "Languages on this device", "A translation needs the song's and yours");
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        body.addView(grid);
        content(body);
        onLyrics();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        book.add(this);
        book.shelf(this, true);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        book.remove(this);
        book.shelf(this, false);
    }

    @Override
    public void onLyrics() {
        List<LanguageModel> all = book.models();
        if (all == null) all = Collections.emptyList();
        int before = order.size();
        for (boolean here : new boolean[]{true, false}) {
            for (LanguageModel m : all) if (here == (m.state != LanguageModel.State.MISSING) && !order.contains(m.code)) order.add(m.code);
        }
        if (order.size() == before) grid.rebind();
        else grid.refresh();
        blank = Blank.swap(body, blank, order.isEmpty() ? new Blank(getContext(), R.drawable.ic_translate, "Looking", null) : null);
        Ui.show(grid, blank == null);
        if (before == 0 && !order.isEmpty()) grid.post(() -> {
            if (tab.top() == this && tab.visible() && !tab.deck.nav().modal()) tab.deck.nav().offer(grid);
        });
    }

    @Override
    Nav.Item first() {
        return grid.isEnabled() ? grid : super.first();
    }

    private LanguageModel model(int position) {
        if (book.models() != null) for (LanguageModel m : book.models()) if (m.code.equals(order.get(position))) return m;
        return null;
    }

    /** What downloads of this size take on the device, where they are unpacked. */
    static String space(long download) {
        return "about " + Texts.size(download * 5 / 4);
    }

    @Override
    public int count() {
        return order.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        LanguageModel m = model(position);
        if (m == null) return r.text("", "", "");
        String problem = m.problem == null ? "" : m.problem.getMessage();
        switch (m.state) {
            case READY:
                r.text(m.name, problem, space(m.sizeBytes)).tag(R.drawable.ic_check, "On this device");
                break;
            case DOWNLOADING:
                // The only problem of a download that still runs is that it has no connection.
                r.text(m.name, m.problem == null && m.doneBytes > 0 ? Math.round(m.doneBytes / 1e6) + " of " + Texts.size(m.sizeBytes) : "", Texts.size(m.sizeBytes))
                        .tag(R.drawable.ic_import, m.problem == null ? "Downloading" : "Waits for a connection");
                break;
            default:
                r.text(m.name, m.problem != null ? problem : "Not on this device", Texts.size(m.sizeBytes)).tag(m.problem != null ? R.drawable.ic_warning : 0, null);
        }
        r.use(() -> click(position));
        return r;
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        LanguageModel m = model(position);
        if (m == null) return;
        // A row has only room for the first words of it.
        String problem = m.problem == null ? "" : m.problem.getMessage() + "\n\n";
        switch (m.state) {
            case READY:
                new Sheet(tab.deck, "Delete " + m.name + "?", "Lyrics in " + m.name + " and translations into it need another download then.")
                        .question("Keep it", "Delete", () -> book.delete(m)).open();
                break;
            case DOWNLOADING:
                new Sheet(tab.deck, "Stop downloading " + m.name + "?", problem.trim()).question("Go on", "Stop", () -> book.cancel(m)).open();
                break;
            default:
                new Sheet(tab.deck, "Download " + m.name + "?", problem + LyricsPane.cost(m.sizeBytes)).question("Not now", "Download", () -> book.download(m)).open();
        }
    }
}
