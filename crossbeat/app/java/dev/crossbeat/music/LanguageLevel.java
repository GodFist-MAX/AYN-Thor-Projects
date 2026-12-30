package dev.crossbeat.music;

import android.view.View;

import dev.crossbeat.core.Language;
import dev.crossbeat.core.LanguageModel;

import java.util.List;

/** Picks the language that lyrics are translated into. */
final class LanguageLevel extends Level implements Grid.Source, Songbook.Listener {
    private final Songbook book = app.songbook;
    private final List<Language> all = book.languages();
    private final Grid grid;

    LanguageLevel(Tab tab) {
        super(tab, "Translate to", "For all lyrics");
        grid = new Grid(getContext(), 1, Songs.HEIGHT, 0, this);
        content(grid);
        for (int i = 0; i < all.size(); i++) if (all.get(i).code.equals(book.target())) grid.place(i);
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
        grid.rebind();
    }

    @Override
    public int count() {
        return all.size();
    }

    @Override
    public View cell(View old, int position) {
        Row r = old instanceof Row ? (Row) old : new Row(getContext(), Songs.HEIGHT);
        Language l = all.get(position);
        boolean chosen = l.code.equals(book.target());
        LanguageModel m = null;
        if (book.models() != null) for (LanguageModel x : book.models()) if (x.code.equals(l.code)) m = x;
        // English comes with the app, so it isn't among the downloads.
        String where = book.models() == null ? "" : m == null || m.state == LanguageModel.State.READY ? "On this device" : "Needs a download of " + Texts.size(m.sizeBytes);
        r.text(l.name, where, "").tag(chosen ? R.drawable.ic_check : 0, chosen ? "Chosen" : null);
        r.use(() -> click(position));
        return r;
    }

    @Override
    public void light(View cell, boolean on) {
        ((Row) cell).lit(on);
    }

    @Override
    public void click(int position) {
        book.target(all.get(position).code);
        tab.back();
    }
}
