package dev.thorfiles.cloud;

import java.util.ArrayList;
import java.util.List;

/** One thing that the user does once on a service's own pages to get what the app signs in with. */
final class Step {
    /** Stands for the fingerprint of the key that this app is signed with. */
    static final String FINGERPRINT = "fingerprint";

    enum Is {
        /** A page to open. The value is its address. */
        PAGE,
        /** Something to put in there, exactly like this. */
        COPY,
        /** Something to tick there. */
        TICK
    }

    static final class Part {
        final Is is;
        /** What the service's page calls it. */
        final String label;
        final String value;

        Part(Is is, String label, String value) {
            this.is = is;
            this.label = label;
            this.value = value;
        }
    }

    final String text;
    final List<Part> parts = new ArrayList<>();

    Step(String text) {
        this.text = text;
    }

    Step page(String label, String address) {
        parts.add(new Part(Is.PAGE, label, address));
        return this;
    }

    Step copy(String label, String value) {
        parts.add(new Part(Is.COPY, label, value));
        return this;
    }

    Step tick(String label, String value) {
        parts.add(new Part(Is.TICK, label, value));
        return this;
    }
}
