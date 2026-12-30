package dev.crossbeat.music;

import android.view.ViewGroup;

/** Where sheets open: the deck, or the card that adds a shared video. */
interface Host {
    /** Covers the whole host. Sheets go in here. */
    ViewGroup layer();

    Nav nav();

    Screen screen();
}
