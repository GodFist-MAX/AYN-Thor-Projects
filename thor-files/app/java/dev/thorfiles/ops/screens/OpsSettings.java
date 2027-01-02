package dev.thorfiles.ops.screens;

import android.Manifest;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

/** The page with everything about copying and deleting. */
final class OpsSettings implements SettingsPage {
    @Override
    public String id() {
        return "ops";
    }

    @Override
    public String name() {
        return "Copying and deleting";
    }

    @Override
    public String note() {
        return "Checks, the trash and notifications";
    }

    @Override
    public Icon icon() {
        return Icons.COPY;
    }

    @Override
    public void build(Form f) {
        f.head("Copying and moving");
        f.toggle(Hub.prefs(), Hub.CHECK, true, "Compare before the original goes", "When files move to another card or server, each copy is read again and compared. Only then is the original deleted.",
                on -> Hub.settings(Hub.ops()));
        f.slide(Hub.prefs(), Hub.AT_ONCE, 1, 1, 4, 1, "Tasks at the same time", n -> n == 1 ? "One after the other" : String.valueOf(n), () -> Hub.settings(Hub.ops()));
        f.link(Icons.CLOCK, "Tasks", "What runs, what came of it, and the way back", () -> Tasks.open(null));
        f.head("Deleting");
        f.toggle(Hub.prefs(), Hub.ASK, false, "Ask before something goes into the trash", "Undo brings it back in any case.");
        f.choice(Hub.prefs(), Hub.DAYS, "0", "The trash keeps files", "On this device and its cards. FileDeck counts the days itself, with the time from the network. Without it, everything stays", Hub::expire,
                "0", "Until you empty it", "7", "For a week", "30", "For 30 days", "90", "For 90 days");
        f.link(Icons.TRASH, "Open the trash", "Bring files back, or delete them for good", () -> Deck.openTool(Bin.ID));
        f.head("Notifications");
        if (Notes.allowed()) f.text("While a task runs, a notification shows how far it is, with buttons to pause and to stop it.");
        else f.link(Icons.INFO, "Show tasks in the notifications", "How far they are, with buttons to pause and to stop them, also outside the app",
                () -> Deck.permission(Manifest.permission.POST_NOTIFICATIONS, ok -> f.again()));
    }
}
