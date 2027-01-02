package dev.thorfiles.nav;

/**
 * Which of the two panes is in use: the one that the tools, the buttons and the menus are for. A touch in a pane decides
 * that, and so does the ring of the controller. What lies around the panes, such as the tool bar, is for the pane that was
 * in use before, also when it is on the display of the other one.
 */
final class InUse {
    private InUse() {
    }

    /**
     * The pane in use after the focus has moved. In: the pane that it is in now, or null if it is around them. Without the
     * ring nobody sees it, so it says nothing: a touch beside the panes brings a display into use, and what had the focus
     * there before is mostly the list of the other pane.
     */
    static <P> P after(P now, P in, boolean ring) {
        return in != null && ring ? in : now;
    }
}
