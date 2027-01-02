package dev.thorfiles.ui;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.Locale;

public class TextsTest {
    @Test
    public void sizes() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            Check.same("", Texts.size(-1));
            Check.same("0 B", Texts.size(0));
            Check.same("999 B", Texts.size(999));
            Check.same("1 kB", Texts.size(1000));
            Check.same("1.4 MB", Texts.size(1_400_123));
            Check.same("23.5 MB", Texts.size(23_456_789));
            Check.same("235 MB", Texts.size(234_567_890));
            Check.same("1 MB", Texts.size(999_600));
            Check.same("4.29 GB", Texts.size(0xFFFFFFFFL));
            Check.same("1.4 MB (1,400,123 bytes)", Texts.exactSize(1_400_123));
            Check.same("1 byte", Texts.exactSize(1));
            Locale.setDefault(Locale.GERMANY);
            Check.same("1,4 MB", Texts.size(1_400_123));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    public void times() {
        Check.same("0:00", Texts.length(-5));
        Check.same("4:07", Texts.length(247_900));
        Check.same("1:02:33", Texts.length(3_753_000));
        Check.same("1 second", Texts.about(200));
        Check.same("3 minutes", Texts.about(170_000));
        Check.same("2 hours", Texts.about(7_000_000));
    }
}
