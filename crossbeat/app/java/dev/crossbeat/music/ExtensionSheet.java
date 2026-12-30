package dev.crossbeat.music;

import android.content.Intent;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.MusicException;

/** Pairs with an extension after the user has seen exactly which app it is, and takes that back. */
final class ExtensionSheet {
    private ExtensionSheet() {}

    static String state(Extension e) {
        switch (e.state) {
            case AVAILABLE: return "Not paired. " + e.packageName;
            case WAITING: return "Waiting for your approval in " + e.label;
            case PAIRED: return "Paired. " + e.packageName;
            case CHANGED: return "Changed since you paired it, so CrossBeat no longer asks it anything";
            case MISSING: return "Not installed any more";
            default: return e.packageName;
        }
    }

    static void open(Deck deck, Extension e) {
        App app = App.get;
        switch (e.state) {
            case AVAILABLE:
                new Sheet(deck, "Pair with " + e.label + "?", "CrossBeat will ask this app for playlists and songs, and send it the links of videos when you want their songs named. "
                        + "When it finds no synced lyrics for the song that plays, it asks this app too. Only pair with an app you trust.\n\nPackage\n" + e.packageName + "\n\nSigned with\n" + e.fingerprint)
                        .question("Not now", "Pair", () -> run(() -> app.extensions.pair(e.packageName, e.fingerprint), deck)).open();
                break;
            case WAITING:
                Sheet s = new Sheet(deck, "Now approve CrossBeat in " + e.label, "The app has to agree as well. Come back here after that.");
                Intent there = app.extensions.openIntent(e.packageName);
                if (there != null) s.choice(R.drawable.ic_open, "Open " + e.label, null, () -> ask(deck, e, there));
                s.choice(R.drawable.ic_refresh, "Check again", null, () -> run(() -> app.extensions.check(e.packageName), deck));
                s.choice(R.drawable.ic_trash, "Forget it", null, () -> forget(e)).open();
                break;
            case PAIRED:
                Sheet p = new Sheet(deck, e.label, "Paired\n" + e.packageName);
                Intent open = app.extensions.openIntent(e.packageName);
                if (open != null) p.choice(R.drawable.ic_open, "Open " + e.label, null, () -> start(deck, open));
                p.choice(R.drawable.ic_trash, "Take back the pairing", "CrossBeat asks it nothing until you pair it again.", () -> forget(e)).open();
                break;
            case CHANGED:
                new Sheet(deck, e.label + " has changed", "It's signed by someone else than when you paired it. That can be a new version from another source, or an app that only pretends to be it.\n\n"
                        + "Forget it, then pair again if you trust it.").question("Leave it off", "Forget it", () -> forget(e)).open();
                break;
            default:
                new Sheet(deck, e.label + " isn't installed", "Forget the pairing, or install the app again to use it.")
                        .question("Keep it", "Forget it", () -> forget(e)).open();
        }
    }

    /** Asks right before the extension opens: it no longer knows of CrossBeat when the user took back an approval there. */
    private static void ask(Deck deck, Extension e, Intent there) {
        App app = App.get;
        app.load(() -> app.extensions.check(e.packageName), (now, error) -> {
            app.extensionsChanged();
            if (now != null && now.state == Extension.State.PAIRED) app.notice("Paired with " + e.label);
            else if (error != null && error.code.equals(MusicException.CHANGED)) app.notice(error.getMessage());
            else if (app.front() != null) start(deck, there);
        });
    }

    private static void start(Deck deck, Intent i) {
        try {
            deck.screen().startActivity(i);
        } catch (RuntimeException x) {
            App.get.notice("It doesn't open");
        }
    }

    private interface Work {
        Extension run() throws MusicException;
    }

    private static void run(Work w, Deck deck) {
        App app = App.get;
        app.load(w::run, (e, error) -> {
            app.extensionsChanged();
            if (error != null) app.notice(error.getMessage());
            else if (e.state == Extension.State.PAIRED) app.notice("Paired with " + e.label);
            else if (deck.isShown()) open(deck, e);
        });
    }

    private static void forget(Extension e) {
        App app = App.get;
        app.load(() -> {
            app.extensions.revoke(e.packageName);
            return true;
        }, (ok, error) -> {
            app.notice(error != null ? error.getMessage() : "Forgot " + e.label);
            app.extensionsChanged();
        });
    }
}
