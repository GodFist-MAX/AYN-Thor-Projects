package dev.thorfiles.elevated;

import dev.thorfiles.app.Life;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The question before something of Android itself is changed. */
final class Permit implements ElevatedSource.Question, Life {
    /** Where the user doesn't want to be asked again for now. */
    private final Set<String> free = ConcurrentHashMap.newKeySet();

    @Override
    public boolean may(String area, String path, Stop stop) throws IOException {
        if (free.contains(area)) return true;
        boolean[] keep = {false};
        Ask ask = new Ask("Change Android itself?").icon(Icons.WARNING)
                .text("“" + FilePath.name(path) + "” lies in " + area + ". That part belongs to Android and not to you or an app."
                        + " A wrong change there can keep the device or its apps from starting.")
                .mono(path)
                .toggle("Don't ask again about " + area + " until I leave the app", false, b -> keep[0] = b)
                .danger("Change it", null)
                .cancel("Leave it as it is");
        if (ask.answer(stop) != ask.indexOf("Change it")) return false;
        if (keep[0]) free.add(area);
        return true;
    }

    @Override
    public void back() {
        free.clear();
    }

    @Override
    public void dark() {
        free.clear();
    }
}
