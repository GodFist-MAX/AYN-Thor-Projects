package dev.thorfiles.archive;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Lets the user choose the encoding of an archive's names by what they look like in each one. */
final class NameChoice {
    private static final class Look {
        final Encodings.Choice choice;
        final String names;

        Look(Encodings.Choice choice, String names) {
            this.choice = choice;
            this.names = names;
        }
    }

    private NameChoice() {
    }

    static String label(String charset) {
        for (Encodings.Choice c : Encodings.choices()) if (c.charset.equals(charset)) return c.label;
        return charset;
    }

    static void ask(ArchiveSource a) {
        Work.run(stop -> looks(a, stop), looks -> show(a, looks), Say::failed);
    }

    private static List<Look> looks(ArchiveSource a, Stop stop) throws IOException {
        List<Look> all = new ArrayList<>();
        for (Encodings.Choice c : Encodings.choices()) {
            if (!Charset.isSupported(c.charset)) continue;
            String names = String.join("   ", few(a.samples(c.charset, stop)));
            // Signs that this encoding doesn't have at all rule it out.
            if (names.indexOf('\uFFFD') < 0 || c.charset.equals(a.charset())) all.add(new Look(c, names));
        }
        return all;
    }

    /** A few names are enough to choose by, without the folders before them. */
    private static List<String> few(List<String> names) {
        List<String> few = new ArrayList<>();
        for (String n : names) {
            String s = n.replaceFirst("/$", "");
            s = s.substring(s.lastIndexOf('/') + 1);
            if (!few.contains(s)) few.add(s);
            if (few.size() == 3) break;
        }
        return few;
    }

    private static void show(ArchiveSource a, List<Look> looks) {
        Ask[] q = {null};
        q[0] = new Ask("Which one can you read?").icon(Icons.FONT)
                .text("This archive doesn't say how its names are written. Choose the line that looks right.")
                .view(k -> list(k, a, looks, q)).cancel("Cancel");
        q[0].show();
    }

    private static View list(Kit k, ArchiveSource a, List<Look> looks, Ask[] q) {
        LinearLayout l = k.column();
        for (Look look : looks) {
            boolean now = look.choice.charset.equals(a.charset());
            Row r = k.row(null, look.names, look.choice.label + (now ? ", used now" : ""));
            l.addView(r.marked(now).run(() -> {
                q[0].close();
                Work.run(() -> a.useCharset(look.choice.charset));
            }));
        }
        return l;
    }
}
