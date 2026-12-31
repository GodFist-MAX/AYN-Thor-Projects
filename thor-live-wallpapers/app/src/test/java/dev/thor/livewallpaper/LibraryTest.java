package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;

public class LibraryTest {
    @Test
    public void theNameIsTheFileNameWithoutItsExtension() {
        assertEquals("Night Drive", named("Night_Drive.lkd"));
        assertEquals("Wave 2.0", named("Wave 2.0.MP4"));
        assertEquals("notes.txt", named("notes.txt"));
        assertEquals("a file that is only an extension keeps it", ".gif", named(".gif"));
    }

    private static String named(String title) {
        return new Library.Item("id", Library.Kind.LKD, title, new File("nowhere"), 128, 32, 24, 0).name;
    }
}
