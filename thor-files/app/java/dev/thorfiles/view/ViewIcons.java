package dev.thorfiles.view;

import dev.thorfiles.ui.Icon;

/** Icons that only the viewers need. */
public final class ViewIcons {
    private static final String TEN = " M8.4 10.5l1.5-1.1v5.3 M13.9 9.4a1.5 1.5 0 0 1 1.5 1.5v2.3a1.5 1.5 0 0 1-3 0v-2.3a1.5 1.5 0 0 1 1.5-1.5z";

    public static final Icon BACK_10 = new Icon("M4.5 12a7.5 7.5 0 1 0 2.3-5.4L4.5 9 M4.5 4v5h5" + TEN);
    public static final Icon FORWARD_10 = new Icon("M19.5 12a7.5 7.5 0 1 1-2.3-5.4L19.5 9 M19.5 4v5h-5" + TEN);
    public static final Icon ZOOM_IN = new Icon("M10.5 4a6.5 6.5 0 1 0 .01 0z M15.3 15.3l5.2 5.2 M10.5 7.7v5.6 M7.7 10.5h5.6");
    public static final Icon ZOOM_OUT = new Icon("M10.5 4a6.5 6.5 0 1 0 .01 0z M15.3 15.3l5.2 5.2 M7.7 10.5h5.6");
    public static final Icon ORIGINAL = new Icon("M4.800 8.300L7.800 6.500V17.500 M16.200 8.300L19.200 6.500V17.500", "M13 9a1.3 1.3 0 1 0 .01 0z M13 13.300a1.3 1.3 0 1 0 .01 0z");
    public static final Icon SPEED = new Icon("M5.2 18.5a9 9 0 1 1 13.6 0 M12 13.5l3.8-4.7", "M12 12a1.6 1.6 0 1 0 .01 0z");
    public static final Icon LETTERS = new Icon("M2.8 18.5L7.6 6l4.8 12.5 M4.5 14.3h6.2 M14 18.5l3.3-8.5 3.3 8.5 M15.2 15.7h4.3");
    public static final Icon FILL = new Icon("M4.5 5.5h15a1.5 1.5 0 0 1 1.5 1.5v10a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17V7a1.5 1.5 0 0 1 1.5-1.5z M7 12h10 M9.2 9.6L6.8 12l2.4 2.4 M14.8 9.6l2.4 2.4-2.4 2.4");
    public static final Icon WRAP = new Icon("M4 6h16 M4 12h13a3 3 0 0 1 0 6h-4 M15.3 15.5L12.8 18l2.5 2.5 M4 18h4.5");
    public static final Icon HEX = new Icon("M9.5 4L7.3 20 M16.7 4l-2.2 16 M4.5 9h16 M3.5 15h16");
    public static final Icon PAGES = new Icon("M6 3.5h12A1.5 1.5 0 0 1 19.5 5v5.5h-15V5A1.5 1.5 0 0 1 6 3.5z M4.5 20.5v-5.5h15v5.5");
    public static final Icon CHAPTERS = new Icon("M4 5.5h16 M8 10h12 M8 14.5h12 M4 19h16");
    public static final Icon PAPER = new Icon("M6.5 3.5h11A1.5 1.5 0 0 1 19 5v14a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 19V5a1.5 1.5 0 0 1 1.5-1.5z M8.5 8h7 M8.5 12h7 M8.5 16h4");
    public static final Icon JUMP = new Icon("M4 6.5h9 M4 12h6 M4 17.5h9 M14 12h6.5 M17.5 9l3 3-3 3");
    public static final Icon ENTER = new Icon("M19.5 6v5a3 3 0 0 1-3 3H5 M9 9.5L4.5 14 9 18.5");
    public static final Icon DELETE_BACK = new Icon("M9 5.5h10A1.5 1.5 0 0 1 20.5 7v10a1.5 1.5 0 0 1-1.5 1.5H9L3 12z M11.5 9.3l5.4 5.4 M16.9 9.3l-5.4 5.4");
    public static final Icon SHIFT = new Icon("M12 4L4 12.500h4.300V19h7.400v-6.500H20z");
    public static final Icon SELECT = new Icon("M4 7V5a1 1 0 0 1 1-1h2 M17 4h2a1 1 0 0 1 1 1v2 M20 17v2a1 1 0 0 1-1 1h-2 M7 20H5a1 1 0 0 1-1-1v-2 M8 9h8 M8 12h8 M8 15h5");
    public static final Icon SAVE = new Icon("M5.500 4H16l4 4v10.500a1.500 1.500 0 0 1-1.500 1.500h-13A1.500 1.500 0 0 1 4 18.500v-13A1.500 1.500 0 0 1 5.500 4z M8 4v4.500h6.500V4 M7.500 20v-6h9v6");
    public static final Icon TAB_KEY = new Icon("M4 12h12 M12 7.5l4.5 4.5-4.5 4.5 M20 6v12");

    private ViewIcons() {
    }
}
