package dev.thorfiles.view;

import java.util.ArrayList;
import java.util.List;

/** All sheets of a file. */
public final class Sheets {
    public final List<Sheet> all = new ArrayList<>();
    /** What is in the file and can't be shown, each as one short sentence. */
    public final List<String> missing = new ArrayList<>();

    void miss(String what) {
        if (!missing.contains(what)) missing.add(what);
    }

    void hides() {
        miss("Rows, columns and sheets that the file hides aren't shown.");
    }
}
