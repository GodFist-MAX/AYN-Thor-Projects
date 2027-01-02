package dev.thorfiles.rules;

import android.util.Log;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Tool;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Rules that sort, copy and move files by type, size, name and age, at their time or when the user runs them. */
public final class RulesPart implements Part {
    static final String TOOL = "rules";

    @Override
    public void register(Registry r) {
        r.tool(new Tool(TOOL, "Rules", "Sort, move and copy files automatically", Icons.RULES, state -> new RulesScreen()));
        r.action(Action.onFolder("rules.folder", "Rules for this folder", Icons.RULES).brief("Rules").group(Action.Group.MORE)
                .when(p -> !p.can(Can.PRIVATE) && p.can(Can.WRITE) && p.source.inside() == null).run(RulesPart::folder));
        r.settings(new RulesPage());
        r.life(new Life() {
            @Override
            public void front() {
                Timer.plan();
                // Not in the first moment, when the eye is still looking for the files.
                Work.later(1200, () -> {
                    if (Deck.shows()) Rules.tell();
                });
            }
        });
        Events.listen(new Events.Listener() {
            @Override
            public void forget(String source, String path) {
                Work.run(() -> {
                    try {
                        Rules.RUNNER.forget(source, path);
                    } catch (IOException e) {
                        Log.e("FileDeck", "The rules can't forget a file", e);
                    }
                });
            }
        });
        Rules.STORE.watch(Timer::plan);
        Timer.plan();
    }

    /** The rules that work with the folder of a pane, and a new one for it. */
    private static void folder(Pick p) {
        String here = p.spot().save();
        Work.run(stop -> {
            List<Rule> all = new ArrayList<>();
            for (Rule r : Rules.STORE.rules()) if (r.from.equals(here) || r.target().equals(here)) all.add(r);
            return all;
        }, all -> {
            Menu m = new Menu(Words.folder(here)).note("Rules for this folder").icon(Icons.RULES, 0);
            m.add(Icons.PLUS, "New rule for this folder", () -> Deck.open(new RuleScreen(Rules.fresh(here), false, false)));
            if (!all.isEmpty()) m.head("Rules that are there");
            for (Rule r : all) m.add(Rules.icon(r.act), Words.name(r), () -> Deck.open(new RuleScreen(r, true, false)));
            m.line().add(Icons.RULES, "All rules", () -> Deck.openTool(TOOL)).show();
        }, Say::failed);
    }
}
