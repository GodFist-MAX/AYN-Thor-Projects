package dev.thorfiles.app;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Press;

import java.util.Collections;
import java.util.List;

/**
 * Something that covers the panes: a viewer, a tool, the settings. {@link Deck#open} shows it, above whatever was there
 * before. What it knows lives in its fields. Its views come and go with {@link #attach} and {@link #detach}, because the
 * displays, the colors and the text size can change at any time.
 */
public abstract class Screen {
    Show.Entry entry;

    /**
     * Builds the views, with a new {@link dev.thorfiles.ui.Kit}, and puts them into the containers. Bottom is null if
     * there is only one display for it, and then top is that one, whichever it is. Comes again after each {@link #detach}.
     */
    protected abstract void attach(ViewGroup top, ViewGroup bottom);

    /** The views go away. The core empties the containers itself. */
    protected void detach() {
    }

    /** Whether it uses both displays. Otherwise it lies on the one in use, and the other one stays as it is. */
    protected boolean both() {
        return true;
    }

    /** Its name, for the list of open screens and for people who have the screen read to them. */
    protected abstract String title();

    // The controller. All of it comes here first, from both displays, and then goes to what has the focus.

    /** A key of the controller or a keyboard as Android sent it. Almost every screen can do with {@link #press}. */
    protected boolean key(KeyEvent e) {
        return false;
    }

    protected boolean motion(MotionEvent e) {
        return false;
    }

    /** True if the press is used up. Leave A and the directions to the views, unless it has a reason not to. */
    protected boolean press(Press p) {
        return false;
    }

    /** Whether this button comes again and again while it is held, see {@link Press#again}. The directions always do. */
    protected boolean repeats(Press.Key k) {
        return false;
    }

    /** The right stick, in pixels. True if the screen scrolled something itself. Without that, what has the focus scrolls. */
    protected boolean stick(float dx, float dy) {
        return false;
    }

    /**
     * B, or Android's back. True closes the screen. To ask first, for example about a text that isn't saved, return false
     * and call {@link #close} after the answer.
     */
    protected boolean back() {
        return true;
    }

    /** What its buttons do, the most important first, without A. With second: while L2 is held. See {@link Hints#of}. */
    protected List<Hints.Hint> hints(boolean second) {
        return Collections.emptyList();
    }

    /** A container for the line with these hints, if the screen has a better place for it than the lower edge. */
    protected ViewGroup hintsPlace() {
        return null;
    }

    /**
     * What has the focus at first in the first or the second container. Null for the first list there, or else the first
     * thing that can be pressed.
     */
    protected View first(boolean second) {
        return null;
    }

    /** The focus is on another view or another row of a list, or on the other display. Comes often, so be quick. */
    protected void focusMoved() {
    }

    // Its life.

    /** The file that it shows now, or null. Decides what its menu is about, and that it closes when that is locked. */
    protected Spot spot() {
        return null;
    }

    /** Whether what it shows is to stay out of screenshots and of the list of recent apps. */
    protected boolean isPrivate() {
        Spot s = spot();
        return s != null && s.isPrivate();
    }

    /**
     * What it needs to come back after Android has ended the app, as one short text. Null if it shouldn't come back. Only
     * asked of screens that an {@link Opener} or a {@link Tool} made. Nothing from a private source is kept.
     */
    protected String save() {
        return null;
    }

    /** Another screen lies over all of it, or not any more. Something that plays may want to stop. */
    protected void covered(boolean now) {
    }

    /**
     * Which of its two containers can be seen from now on. The others lie under a screen that uses only one display. Without
     * a second container, it is false for that.
     */
    protected void seen(boolean first, boolean second) {
    }

    /** It is gone for good, and its views are too. Stop what still runs, and keep nothing from a source that was locked. */
    protected void closed() {
    }

    // For the screen itself.

    public final void close() {
        Show.close(this);
    }

    public final boolean isOpen() {
        return entry != null;
    }

    /** Whether no other screen lies above this one. */
    protected final boolean isFront() {
        return entry != null && Show.isFront(entry);
    }

    /** Builds the views again. */
    protected final void again() {
        if (entry != null) entry.again();
    }

    /** The first container over the whole display, without Android's bars and the line with the buttons. */
    protected final void fullScreen(boolean on) {
        if (entry != null) entry.full(on);
    }

    /** The displays stay on while this screen can be seen. */
    protected final void keepOn(boolean on) {
        if (entry != null) entry.keepOn(on);
    }

    /** Call this when {@link #hints}, {@link #spot} or {@link #isPrivate} has another answer than before. */
    protected final void changed() {
        if (entry != null) Show.refresh();
    }
}
