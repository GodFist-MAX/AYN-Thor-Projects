package dev.thorfiles.view;

import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.List;

/** Finds what shows a file. */
public final class Viewers {
    private Viewers() {
    }

    static Viewer open(Viewer.Host host, Spot spot, List<Spot> beside, String saved) {
        FileKind kind = FileKind.of(spot.name());
        List<Spot> same = new ArrayList<>();
        for (Spot s : beside) if (FileKind.of(s.name()) == kind) same.add(s);
        int at = same.indexOf(spot);
        switch (kind) {
            case VIDEO:
                return new FilmViewer(host, host.top(), same, at);
            case AUDIO:
                return new MusicViewer(host, host.top(), same, at);
            default:
                return null;
        }
    }
}
