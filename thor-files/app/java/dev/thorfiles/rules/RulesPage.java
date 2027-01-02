package dev.thorfiles.rules;

import android.content.Intent;
import android.os.PowerManager;
import android.provider.Settings;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

/** The settings for all rules together. */
final class RulesPage implements SettingsPage {
    @Override
    public String id() {
        return "rules";
    }

    @Override
    public String name() {
        return "Rules";
    }

    @Override
    public String note() {
        return "Whether they run automatically, and their log";
    }

    @Override
    public Icon icon() {
        return Icons.RULES;
    }

    @Override
    public void build(Form f) {
        f.toggle(Rules.PREFS, Rules.RUN, true, "Run rules automatically", "One switch for all of them. You can always run a rule yourself.", on -> Timer.plan());
        f.toggle(Rules.PREFS, Rules.TELL, true, "Say what they did", "A short message when a rule has run, or when you come back to the app");
        f.link(Icons.RULES, "All rules", "Make new ones, and see what each of them did", () -> Deck.openTool(RulesPart.TOOL));
        f.link(Icons.TRASH, "Clear the log", "After that, nothing of it can be taken back", RulesPage::clear);
        f.head("On time");
        f.text("Android decides on the exact minute, to save battery. While the device sleeps, a rule can come some hours late, and rules in the background get up to 10 minutes each. "
                + "What is left after that goes on a little later.");
        f.link(Icons.BATTERY, "Battery limits", RulesPage::limits, () -> Deck.start(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), (code, data) -> f.update()));
    }

    private static String limits() {
        boolean free = Deck.context().getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(Deck.context().getPackageName());
        return free ? "Android doesn't limit this app." : "Android limits this app. Without that, rules are more punctual.";
    }

    static void clear() {
        new Ask("Clear the log?").icon(Icons.TRASH).text("The files stay where they are, but the rules can't take anything back any more.").danger("Clear it", () -> Work.run(stop -> {
            Rules.STORE.log.clear();
            Rules.STORE.changed();
            return null;
        }, x -> Say.it("The log is empty."), Say::failed)).cancel("Keep it").show();
    }
}
