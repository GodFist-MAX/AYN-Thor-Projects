package dev.thorfiles.edit;

/** Gives the lines of a text as they stand on the display. */
interface LineBoxes {
    /** More rows than any display has. */
    int MANY = 1000;

    LineBox box(int line);
}
