package dev.thorfiles.app;

import dev.thorfiles.ui.Icon;

/** A page in the settings. */
public interface SettingsPage {
    /** Stays the same for ever, such as "vault". */
    String id();

    String name();

    /** What is on it, in a few words. */
    String note();

    Icon icon();

    /** Adds its lines. Runs again when the page is opened again or the colors change. */
    void build(Form f);
}
