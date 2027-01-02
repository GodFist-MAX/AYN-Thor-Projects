package dev.thorfiles.share;

import java.io.IOException;

/** Gives the files that belong to the web page, such as "page.css". */
public interface Assets {
    byte[] read(String name) throws IOException;
}
