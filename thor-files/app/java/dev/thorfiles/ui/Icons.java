package dev.thorfiles.ui;

import dev.thorfiles.fs.Kind;

/** The app's signs. Anything that isn't here can be added in the same way: one path of lines, one of filled parts. */
public final class Icons {
    private static final String PAGE = "M6.5 3H14l5 5v11a2 2 0 0 1-2 2H6.5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z M14 3v5h5 ";

    private Icons() {
    }

    /** The sign for files of this kind. {@link Look#kind} has the color. */
    public static Icon of(Kind k) {
        switch (k) {
            case FOLDER: return FOLDER;
            case IMAGE: return IMAGE;
            case VIDEO: return VIDEO;
            case AUDIO: return AUDIO;
            case TEXT: return TEXT;
            case CODE: return CODE;
            case PDF: return PDF;
            case DOCUMENT: return TEXT;
            case SHEET: return SHEET;
            case SLIDES: return SLIDES;
            case BOOK: return BOOK;
            case ARCHIVE: return ARCHIVE;
            case APP: return APP;
            case GAME: return GAME;
            case DISC: return DISC;
            case FONT: return FONT;
            case DATABASE: return DATABASE;
            default: return FILE;
        }
    }

    // Folders and files.
    public static final Icon FOLDER = new Icon("", "M4.5 4.5h5L12 7h7.5A2.5 2.5 0 0 1 22 9.5v8A2.5 2.5 0 0 1 19.5 20h-15A2.5 2.5 0 0 1 2 17.5V7A2.5 2.5 0 0 1 4.5 4.5z");
    public static final Icon FOLDER_LINES = new Icon("M4.5 5h4.8l2.5 2.5h7.7A1.7 1.7 0 0 1 21.2 9.2v8.6a1.7 1.7 0 0 1-1.7 1.7h-15A1.7 1.7 0 0 1 2.8 17.8V6.7A1.7 1.7 0 0 1 4.5 5z");
    public static final Icon FILE = new Icon(PAGE);
    public static final Icon IMAGE = new Icon("M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z M3.5 17l4.8-5 3.7 4 3-3 5.5 5",
            "M15.5 7.2a1.6 1.6 0 1 0 .01 0z");
    public static final Icon VIDEO = new Icon("M4.5 5h15a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-15a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M10 8.6v6.8l5.6-3.4z");
    public static final Icon AUDIO = new Icon("M9 17.5V6.2L19 4v11.5 M9 9.8L19 7.6 M6.5 15a2.5 2.5 0 1 0 .01 0z M16.5 13a2.5 2.5 0 1 0 .01 0z");
    public static final Icon TEXT = new Icon(PAGE + "M8 12h7.5 M8 15h7.5 M8 18h4.5");
    public static final Icon CODE = new Icon("M8 7.5L3.5 12 8 16.5 M16 7.5l4.5 4.5-4.5 4.5 M13.8 5l-3.6 14");
    public static final Icon PDF = new Icon(PAGE + "M8 18v-5.5h2a1.7 1.7 0 0 1 0 3.4H8 M14.5 18v-5.5h2.3 M14.5 15.3h1.8");
    public static final Icon SHEET = new Icon("M5 4h14a1.5 1.5 0 0 1 1.5 1.5v13A1.5 1.5 0 0 1 19 20H5a1.5 1.5 0 0 1-1.5-1.5v-13A1.5 1.5 0 0 1 5 4z M3.5 9h17 M3.5 14.5h17 M9.5 9v11");
    public static final Icon SLIDES = new Icon("M3 4.5h18 M4.5 4.5V14a1.5 1.5 0 0 0 1.5 1.5h12a1.5 1.5 0 0 0 1.5-1.5V4.5 M12 15.5v2 M8 20.5l4-3 4 3 M8.5 12V9.5 M12 12V8 M15.5 12v-1.5");
    public static final Icon BOOK = new Icon("M12 6.2C10 4.8 7.5 4.2 3.5 4.2v14c4 0 6.500.6 8.5 2 2-1.4 4.5-2 8.5-2v-14c-4 0-6.500.6-8.5 2z M12 6.2v14");
    public static final Icon ARCHIVE = new Icon("M4.5 9v9.5A1.5 1.5 0 0 0 6 20h12a1.5 1.5 0 0 0 1.5-1.5V9 M4 4h16a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M9.5 13h5");
    public static final Icon APP = new Icon("M5 11.5a7 7 0 0 1 14 0z M5 14h14v4.5A1.5 1.5 0 0 1 17.5 20h-11A1.5 1.5 0 0 1 5 18.5z M7.8 5.6L6.5 3.5 M16.2 5.6l1.3-2.1",
            "M9.2 7.9a1 1 0 1 0 .01 0z M14.8 7.9a1 1 0 1 0 .01 0z");
    public static final Icon GAME = new Icon("M7.5 6.5h9A5.5 5.5 0 0 1 22 12v1.5a3.8 3.8 0 0 1-6.8 2.3l-.5-.6a1.5 1.5 0 0 0-1.2-.6h-3a1.5 1.5 0 0 0-1.200.6l-.5.6A3.8 3.8 0 0 1 2 13.5V12a5.5 5.5 0 0 1 5.5-5.5z M7.5 9v4 M5.5 11h4",
            "M15 11.2a1.1 1.1 0 1 0 .01 0z M17.7 8.9a1.1 1.1 0 1 0 .01 0z");
    public static final Icon DISC = new Icon("M12 3a9 9 0 1 0 .01 0z M12 9.5a2.5 2.5 0 1 0 .01 0z M6.2 12A5.8 5.8 0 0 1 12 6.2");
    public static final Icon FONT = new Icon("M4.5 19L10.8 5h2.4L19.5 19 M7 14h10");
    public static final Icon DATABASE = new Icon("M12 3.5c4.4 0 7.5 1.2 7.5 2.8S16.4 9 12 9 4.5 7.9 4.5 6.3 7.6 3.5 12 3.5z M4.5 6.3v11.5c0 1.6 3.1 2.7 7.5 2.7s7.5-1.1 7.5-2.7V6.3 M4.5 12c0 1.6 3.1 2.7 7.5 2.7s7.5-1.1 7.5-2.7");
    public static final Icon UNKNOWN = new Icon(PAGE + "M9.3 13.2a2.3 2.3 0 1 1 3.5 2c-.7.4-1.100.8-1.1 1.5", "M11.7 18.2a.9.9 0 1 0 .01 0z");
    public static final Icon LINK = new Icon("M10 13.5a4 4 0 0 0 5.800.3l3-3A4 4 0 0 0 13.1 5.1L11.8 6.4 M14 10.5a4 4 0 0 0-5.8-.3l-3 3a4 4 0 0 0 5.7 5.7l1.3-1.3");

    // Places.
    public static final Icon STORAGE = new Icon("M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z M3 13.5h18", "M17 15.7a1.1 1.1 0 1 0 .01 0z M13.5 15.7a1.1 1.1 0 1 0 .01 0z");
    public static final Icon CARD = new Icon("M7.5 3H14l5 5v11a2 2 0 0 1-2 2H7.5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z M9 6.5v3 M12 6.5v3 M15 8.5v1");
    public static final Icon EJECT = new Icon("M6 14.5l6-7.5 6 7.5z M6 18.5h12");
    public static final Icon USB = new Icon("M12 20.5V5 M12 17l-5-2.8v-2.9 M12 14l5-2.8V9 M12 19.2a1.6 1.6 0 1 0 .01 0", "M12 2.5L9.3 6.8h5.4z M5.4 8.3h3.2v3.2H5.4z M17 6a1.7 1.7 0 1 0 .01 0z");
    public static final Icon HOME = new Icon("M3.5 11.5L12 4l8.5 7.5 M5.5 9.8V19a1 1 0 0 0 1 1h11a1 1 0 0 0 1-1V9.8 M9.8 20v-5.5h4.4V20");
    public static final Icon SERVER = new Icon("M5 4h14a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 19 11H5a1.5 1.5 0 0 1-1.5-1.5v-4A1.5 1.5 0 0 1 5 4z M5 13h14a1.5 1.5 0 0 1 1.5 1.5v4A1.5 1.5 0 0 1 19 20H5a1.5 1.5 0 0 1-1.5-1.5v-4A1.5 1.5 0 0 1 5 13z M12.5 7.5h4.5 M12.5 16.5h4.5",
            "M7.2 6.4a1.1 1.1 0 1 0 .01 0z M7.2 15.4a1.1 1.1 0 1 0 .01 0z");
    public static final Icon CLOUD = new Icon("M7 18.5a4.5 4.5 0 0 1-.6-8.96A6 6 0 0 1 18 9.4a4.6 4.6 0 0 1-.7 9.1z");
    public static final Icon WIFI = new Icon("M2.8 9.5a13.5 13.5 0 0 1 18.4 0 M5.8 12.9a9 9 0 0 1 12.4 0 M8.8 16.2a4.7 4.7 0 0 1 6.4 0", "M12 18a1.3 1.3 0 1 0 .01 0z");
    public static final Icon DOWNLOADS = new Icon("M12 3.5v11 M7.5 10.5L12 15l4.5-4.5 M4 16.5v2A1.5 1.5 0 0 0 5.5 20h13a1.5 1.5 0 0 0 1.5-1.5v-2");
    public static final Icon UPLOAD = new Icon("M12 15V4 M7.5 8.5L12 4l4.5 4.5 M4 16.5v2A1.5 1.5 0 0 0 5.5 20h13a1.5 1.5 0 0 0 1.5-1.5v-2");
    public static final Icon CAMERA = new Icon("M5 7h2.8l1.7-2.5h5L16.2 7H19a2 2 0 0 1 2 2v8.5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z M12 9.5a3.6 3.6 0 1 0 .01 0z");
    public static final Icon TRASH = new Icon("M4 6.5h16 M9 6.5v-2a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2 M6 6.5l.9 12.6a1.5 1.5 0 0 0 1.5 1.4h7.2a1.5 1.5 0 0 0 1.5-1.4L18 6.5 M10 10.5v6 M14 10.5v6");
    public static final Icon STAR = new Icon("M12 3.5l2.6 5.4 5.900.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z");
    public static final Icon STAR_ON = new Icon("M12 3.5l2.6 5.4 5.900.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z", "M12 3.5l2.6 5.4 5.900.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z");
    public static final Icon CLOCK = new Icon("M12 3.5a8.5 8.5 0 1 0 .01 0z M12 7.5V12l3.2 2");
    public static final Icon SAFE = new Icon("M5 3.5h14a1.5 1.5 0 0 1 1.5 1.5v12.5A1.5 1.5 0 0 1 19 19H5a1.5 1.5 0 0 1-1.5-1.5V5A1.5 1.5 0 0 1 5 3.5z M6.5 19v1.5 M17.5 19v1.5 M12 7.7a3.5 3.5 0 1 0 .01 0z M12 7.7v-1.4 M12 14.7v1.5 M15.5 11.2h1.5 M7 11.2h1.5");
    public static final Icon PLUG = new Icon("M9 3.5v5 M15 3.5v5 M6.5 8.5h11V12a5.5 5.5 0 0 1-11 0z M12 17.5v3");
    public static final Icon ROOT = new Icon("M9.5 4l-2 16 M16.5 4l-2 16 M4.5 9h16 M3.5 15h16");
    public static final Icon DECK = new Icon("M6 3h12a1.5 1.5 0 0 1 1.5 1.5v5A1.5 1.5 0 0 1 18 11H6a1.5 1.5 0 0 1-1.5-1.5v-5A1.5 1.5 0 0 1 6 3z M7.5 13h9a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 6 19.5v-5A1.5 1.5 0 0 1 7.5 13z");
    public static final Icon DECK_TOP = new Icon("M7.5 13h9a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 6 19.5v-5A1.5 1.5 0 0 1 7.5 13z", "M6 2.1h12a2.4 2.4 0 0 1 2.4 2.4v5A2.4 2.4 0 0 1 18 11.9H6a2.4 2.4 0 0 1-2.4-2.4v-5A2.4 2.4 0 0 1 6 2.1z");
    public static final Icon DECK_BOTTOM = new Icon("M6 3h12a1.5 1.5 0 0 1 1.5 1.5v5A1.5 1.5 0 0 1 18 11H6a1.5 1.5 0 0 1-1.5-1.5v-5A1.5 1.5 0 0 1 6 3z", "M7.5 12.1h9a2.4 2.4 0 0 1 2.4 2.4v5a2.4 2.4 0 0 1-2.4 2.4h-9a2.4 2.4 0 0 1-2.4-2.4v-5a2.4 2.4 0 0 1 2.4-2.4z");
    public static final Icon PANE_LEFT = new Icon("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M5 4.1h7.9v15.8H5A2.9 2.9 0 0 1 2.1 17V7A2.9 2.9 0 0 1 5 4.1z");
    public static final Icon PANE_RIGHT = new Icon("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M11.1 4.1H19A2.9 2.9 0 0 1 21.9 7v10a2.9 2.9 0 0 1-2.9 2.9h-7.9z");
    public static final Icon DECK_ONE = new Icon("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z M12 5v14");

    // What one does with files.
    public static final Icon COPY = new Icon("M10 8h8.5A1.5 1.5 0 0 1 20 9.5v10a1.5 1.5 0 0 1-1.5 1.5H10a1.5 1.5 0 0 1-1.5-1.5v-10A1.5 1.5 0 0 1 10 8z M5.5 16A1.5 1.5 0 0 1 4 14.5v-10A1.5 1.5 0 0 1 5.5 3H14a1.5 1.5 0 0 1 1.5 1.5V5");
    public static final Icon MOVE = new Icon("M13.5 3H6.5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2v-3 M10 11.5h11 M17.5 8l3.5 3.5-3.5 3.5");
    public static final Icon COPY_UP = new Icon("M5 4h14 M12 20.5V8.5 M7.5 13L12 8.5l4.5 4.5");
    public static final Icon COPY_DOWN = new Icon("M5 20h14 M12 3.5v12 M7.5 11L12 15.5 16.5 11");
    public static final Icon COPY_RIGHT = new Icon("M20 5v14 M3.5 12h12 M11 7.5l4.5 4.5-4.5 4.5");
    public static final Icon COPY_LEFT = new Icon("M4 5v14 M20.5 12h-12 M13 7.5L8.5 12l4.5 4.5");
    public static final Icon CUT = new Icon("M6.5 14.8a2.7 2.7 0 1 0 .01 0z M17.5 14.8a2.7 2.7 0 1 0 .01 0z M8 15.2L17 3.5 M16 15.2L7 3.5");
    public static final Icon PASTE = new Icon("M8.5 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-1.5 M9.5 3h5a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M9 12h6 M9 16h4");
    public static final Icon EDIT = new Icon("M4.5 19.5l.9-4.2L16.2 4.5a1.8 1.8 0 0 1 2.6 0l.7.7a1.8 1.8 0 0 1 0 2.6L8.7 18.6z M14.2 6.5l3.3 3.3");
    public static final Icon RENAME = new Icon("M8 7H5a1.5 1.5 0 0 0-1.5 1.5v7A1.5 1.5 0 0 0 5 17h3 M16 7h3a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 19 17h-3 M12 4v16 M10 3.5c1.2 0 2 .3 2 1 0-.7.8-1 2-1 M10 20.5c1.2 0 2-.3 2-1 0 .7.8 1 2 1");
    public static final Icon NEW_FOLDER = new Icon("M20.8 12V9a1.7 1.7 0 0 0-1.7-1.7h-7.4L9.2 5H4.5A1.7 1.7 0 0 0 2.8 6.7v11a1.7 1.7 0 0 0 1.7 1.7H13 M18.5 15v6 M15.5 18h6");
    public static final Icon NEW_FILE = new Icon("M19 11.5V8l-5-5H6.5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h5 M14 3v5h5 M18 15v6 M15 18h6");
    public static final Icon SHARE = new Icon("M17.5 3.5a2.5 2.5 0 1 0 .01 0z M17.5 15.5a2.5 2.5 0 1 0 .01 0z M6 9.5a2.5 2.5 0 1 0 .01 0z M8.2 10.8l7.1-3.6 M8.2 13.2l7.1 3.6");
    public static final Icon INFO = new Icon("M12 3.5a8.5 8.5 0 1 0 .01 0z M12 11v5.5", "M12 6.7a1.1 1.1 0 1 0 .01 0z");
    public static final Icon OPEN_WITH = new Icon("M10 5H6a2 2 0 0 0-2 2v11a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2v-4 M13.5 4H20v6.5 M20 4l-9 9");
    public static final Icon UNPACK = new Icon("M4.5 11v7.5A1.5 1.5 0 0 0 6 20h12a1.5 1.5 0 0 0 1.5-1.5V11 M12 15V4 M8 7.5L12 3.5l4 4");
    public static final Icon PACK = new Icon("M4.5 11v7.5A1.5 1.5 0 0 0 6 20h12a1.5 1.5 0 0 0 1.5-1.5V11 M12 3.5V15 M8 11.5l4 4 4-4");
    public static final Icon COMPARE = new Icon("M10 4H5.5A1.5 1.5 0 0 0 4 5.5v13A1.5 1.5 0 0 0 5.5 20H10 M14 4h4.5A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5H14 M12 2.5v19 M7 9h2 M7 13h2 M15 9h2 M15 13h2");
    public static final Icon SYNC = new Icon("M4.5 10.5A7.8 7.8 0 0 1 18.6 8 M19.5 13.5A7.8 7.8 0 0 1 5.4 16 M19 3.8V8.3h-4.5 M5 20.2v-4.5h4.5");
    public static final Icon PRINT = new Icon("M7 8.5V3.5h10v5 M7 17H5a1.5 1.5 0 0 1-1.5-1.5v-5.5A1.5 1.5 0 0 1 5 8.5h14a1.5 1.5 0 0 1 1.5 1.5v5.5A1.5 1.5 0 0 1 19 17h-2 M7 13.5h10v7H7z");

    // Lists.
    public static final Icon SEARCH = new Icon("M10.5 4a6.5 6.5 0 1 0 .01 0z M15.3 15.3L20.5 20.5");
    public static final Icon SORT = new Icon("M7 4.5v15 M3.5 16L7 19.5l3.5-3.5 M13 6h7.5 M13 11h5.5 M13 16h3.5");
    public static final Icon FILTER = new Icon("M3.5 5h17l-6.7 8v5.5l-3.6 2V13z");
    public static final Icon LIST = new Icon("M8.5 6h12 M8.5 12h12 M8.5 18h12", "M4.5 4.8a1.2 1.2 0 1 0 .01 0z M4.5 10.8a1.2 1.2 0 1 0 .01 0z M4.5 16.8a1.2 1.2 0 1 0 .01 0z");
    public static final Icon GRID = new Icon("M5 4h4.5a1 1 0 0 1 1 1v4.5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M14.5 4H19a1 1 0 0 1 1 1v4.5a1 1 0 0 1-1 1h-4.5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M5 13.5h4.5a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-4.5a1 1 0 0 1 1-1z M14.5 13.5H19a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1h-4.5a1 1 0 0 1-1-1v-4.5a1 1 0 0 1 1-1z");
    public static final Icon TREE = new Icon("M4.5 3.5V17a1.5 1.5 0 0 0 1.5 1.5h5 M4.5 9.5H11 M13 7.5h6.5v4H13z M13 16.5h6.5v4H13z");
    public static final Icon CHECK = new Icon("M4.5 12.5l5 5 10-11");
    public static final Icon CHECK_ALL = new Icon("M2.5 13l4.3 4.3L15 8 M11.5 16.5l.9.9L21.5 7");
    public static final Icon CLOSE = new Icon("M6 6l12 12 M18 6L6 18");
    public static final Icon PLUS = new Icon("M12 4.5v15 M4.5 12h15");
    public static final Icon MINUS = new Icon("M4.5 12h15");
    public static final Icon MORE = new Icon("", "M12 3.9a1.7 1.7 0 1 0 .01 0z M12 10.3a1.7 1.7 0 1 0 .01 0z M12 16.7a1.7 1.7 0 1 0 .01 0z");
    public static final Icon MENU = new Icon("M4 6.5h16 M4 12h16 M4 17.5h16");
    public static final Icon EYE = new Icon("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z M12 9a3 3 0 1 0 .01 0z");
    public static final Icon EYE_OFF = new Icon("M9.7 5.8A9.3 9.3 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-2.7 3.4 M6.2 7.3A16 16 0 0 0 2.5 12S6 18.5 12 18.5a9.3 9.3 0 0 0 4.8-1.3 M4 3.5l16.5 17");

    // Ways.
    public static final Icon UP = new Icon("M12 20V5 M5.5 11L12 4.5l6.5 6.5");
    public static final Icon DOWN = new Icon("M12 4v15 M5.5 13l6.5 6.5 6.5-6.5");
    public static final Icon BACK = new Icon("M20 12H5 M11 5.5L4.5 12l6.5 6.5");
    public static final Icon FORWARD = new Icon("M4 12h15 M13 5.5l6.5 6.5-6.5 6.5");
    public static final Icon CHEVRON_RIGHT = new Icon("M9 5l7 7-7 7");
    public static final Icon CHEVRON_LEFT = new Icon("M15 5l-7 7 7 7");
    public static final Icon CHEVRON_DOWN = new Icon("M5 9l7 7 7-7");
    public static final Icon CHEVRON_UP = new Icon("M5 15l7-7 7 7");
    public static final Icon SWAP = new Icon("M7.5 20V5 M3.5 9l4-4 4 4 M16.5 4v15 M12.5 15l4 4 4-4");
    public static final Icon UNDO = new Icon("M8.5 4.5L4 9l4.5 4.5 M4.5 9H14a5.5 5.5 0 0 1 0 11H8");
    public static final Icon REDO = new Icon("M15.5 4.5L20 9l-4.5 4.5 M19.5 9H10a5.5 5.5 0 0 0 0 11h6");
    public static final Icon REFRESH = new Icon("M19.5 12a7.5 7.5 0 1 1-2.3-5.4L19.5 9 M19.5 4v5h-5");
    public static final Icon FULL_SCREEN = new Icon("M4 9V5a1 1 0 0 1 1-1h4 M15 4h4a1 1 0 0 1 1 1v4 M20 15v4a1 1 0 0 1-1 1h-4 M9 20H5a1 1 0 0 1-1-1v-4");
    public static final Icon ROTATE = new Icon("M19.5 12a7.5 7.5 0 1 1-2.3-5.4L19.5 9 M19.5 4v5h-5 M9.5 9.5h5v5h-5z");

    // Players.
    public static final Icon PLAY = new Icon("", "M7 4.3v15.4a.8.8 0 0 0 1.200.7l12.3-7.7a.8.8 0 0 0 0-1.4L8.2 3.6A.8.8 0 0 0 7 4.3z");
    public static final Icon PAUSE = new Icon("", "M6.5 4h3a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M14.5 4h3a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z");
    public static final Icon STOP = new Icon("", "M6.5 5h11A1.5 1.5 0 0 1 19 6.5v11a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 17.5v-11A1.5 1.5 0 0 1 6.5 5z");
    public static final Icon NEXT = new Icon("M19 5v14", "M5 5.2v13.6a.7.7 0 0 0 1.100.6l9.8-6.8a.7.7 0 0 0 0-1.2L6.1 4.6a.7.7 0 0 0-1.100.6z");
    public static final Icon PREVIOUS = new Icon("M5 5v14", "M19 5.2v13.6a.7.7 0 0 1-1.100.6l-9.8-6.8a.7.7 0 0 1 0-1.2l9.8-6.8a.7.7 0 0 1 1.100.6z");
    public static final Icon REPEAT = new Icon("M17 2.5L20.5 6 17 9.5 M3.5 11V9.5A3.5 3.5 0 0 1 7 6h13 M7 21.5L3.5 18 7 14.5 M20.5 13v1.5A3.5 3.5 0 0 1 17 18H4");
    public static final Icon SHUFFLE = new Icon("M16.5 3.5L20 7l-3.5 3.5 M16.5 13.5L20 17l-3.5 3.5 M3.5 7h3.2a4 4 0 0 1 3.3 1.7l3.8 6.6A4 4 0 0 0 17.1 17H19.5 M3.5 17h3.2A4 4 0 0 0 10 15.3l.5-.8 M13.3 9.7l.6-1A4 4 0 0 1 17.2 7h2.3");
    public static final Icon VOLUME = new Icon("M4 9.5h3.5L12 5.5v13L7.5 14.5H4z M15.5 9a4.2 4.2 0 0 1 0 6 M18 6.5a7.8 7.8 0 0 1 0 11");
    public static final Icon SUBTITLES = new Icon("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z M6.5 12h3 M12 12h5.5 M6.5 15.5H13 M15.5 15.5h2");

    // The app.
    public static final Icon SETTINGS = new Icon("M4 7h8 M17 7h3 M4 17h3 M12 17h8 M14.5 4.5a2.5 2.5 0 1 0 .01 0z M9.5 14.5a2.5 2.5 0 1 0 .01 0z");
    public static final Icon TOOLS = new Icon("M14.8 6.2a4.3 4.3 0 0 1 5.3-1.4l-2.7 2.700.5 2 2 .5 2.7-2.7a4.3 4.3 0 0 1-5.8 4.9L8.3 20.7a2 2 0 0 1-2.9 0l-.6-.6a2 2 0 0 1 0-2.9l8.5-8.5a4.3 4.3 0 0 1 1.5-2.5z");
    public static final Icon CHART = new Icon("M12 3.5v8.5h8.5A8.5 8.5 0 1 1 12 3.5z M15.5 3.5a8.5 8.5 0 0 1 5 5h-5z");
    public static final Icon LOCK = new Icon("M6.5 10.5h11A1.5 1.5 0 0 1 19 12v7a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 19v-7a1.5 1.5 0 0 1 1.5-1.5z M8 10.5V7.5a4 4 0 0 1 8 0v3 M12 14.5v2");
    public static final Icon UNLOCK = new Icon("M6.5 10.5h11A1.5 1.5 0 0 1 19 12v7a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 19v-7a1.5 1.5 0 0 1 1.5-1.5z M8 10.5V7.5a4 4 0 0 1 7.8-1.3 M12 14.5v2");
    public static final Icon KEY = new Icon("M8 9.5a4.5 4.5 0 1 0 .01 0z M11.2 10.8L19.5 2.5 M16 6l3 3 M13.5 8.5l2 2");
    public static final Icon FINGERPRINT = new Icon("M5 8.5A8.5 8.5 0 0 1 19 8.4 M4 14v-1.5a8 8 0 0 1 16 0v2 M7.5 18.5a10 10 0 0 0 .5-3.5v-2.5a4 4 0 0 1 8 0V14a14 14 0 0 1-1 5.5 M12 12.5v2a14 14 0 0 1-1.2 6");
    public static final Icon SHIELD = new Icon("M12 3l7.5 2.8v5.7c0 4.7-3.1 7.9-7.5 9.5-4.4-1.6-7.5-4.8-7.5-9.5V5.8z M8.5 12l2.5 2.5 4.5-5");
    public static final Icon WARNING = new Icon("M12 4L2.8 19.5h18.4z M12 10v4.5", "M12 16a1.05 1.05 0 1 0 .01 0z");
    public static final Icon HELP = new Icon("M12 3.5a8.5 8.5 0 1 0 .01 0z M9.5 9.6a2.5 2.5 0 1 1 3.9 2.1c-.8.5-1.4 1-1.4 1.9", "M12 15.5a1.1 1.1 0 1 0 .01 0z");
    public static final Icon PALETTE = new Icon("M12 3.5a8.5 8.5 0 0 0 0 17c1.3 0 1.9-.8 1.9-1.7 0-1.4-1.1-1.6-1.1-2.7 0-.8.7-1.4 1.6-1.4h2.1a4 4 0 0 0 4-4c0-4-3.8-7.2-8.5-7.2z",
            "M7.5 10.4a1.2 1.2 0 1 0 .01 0z M10.5 6.6a1.2 1.2 0 1 0 .01 0z M15 6.9a1.2 1.2 0 1 0 .01 0z");
    public static final Icon MOON = new Icon("M19.8 14.3A8 8 0 0 1 9.7 4.2a8.2 8.2 0 1 0 10.1 10.1z");
    public static final Icon SUN = new Icon("M12 7.8a4.2 4.2 0 1 0 .01 0z M12 2.8v1.7 M12 19.5v1.7 M2.8 12h1.7 M19.5 12h1.7 M5.5 5.5l1.2 1.2 M17.3 17.3l1.2 1.2 M5.5 18.5l1.2-1.2 M17.3 6.7l1.2-1.2");
    public static final Icon KEYBOARD = new Icon("M4 6h16a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 20 18H4a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 4 6z M8.5 14.7h7", "M6.5 9a1 1 0 1 0 .01 0z M10.2 9a1 1 0 1 0 .01 0z M13.8 9a1 1 0 1 0 .01 0z M17.5 9a1 1 0 1 0 .01 0z");
    public static final Icon TERMINAL = new Icon("M5 4.5h14a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2z M7 9l3 3-3 3 M12.5 15.5H17");
    public static final Icon RULES = new Icon("M4 6h4.5 M4 12h4.5 M4 18h4.5 M12 6h8 M12 12h8 M12 18h8 M10.2 4v16");
    public static final Icon BATTERY = new Icon("M4.5 7h12A1.5 1.5 0 0 1 18 8.5v7a1.5 1.5 0 0 1-1.5 1.5h-12A1.5 1.5 0 0 1 3 15.5v-7A1.5 1.5 0 0 1 4.5 7z M21 10.5v3");
}
