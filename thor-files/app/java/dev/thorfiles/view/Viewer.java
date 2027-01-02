package dev.thorfiles.view;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;

import dev.thorfiles.fs.Spot;

import java.util.List;

/** An open file on the screens: what is read or watched on the top one, its controls and lists on the bottom one. Belongs to the main thread. */
abstract class Viewer {
    /** What the screens around a viewer do for it. */
    interface Host {
        Activity top();

        /** Null without a second screen. */
        Activity bottom();

        void close();

        /** Shows another file in its place. */
        void open(Spot spot, List<Spot> beside);
    }

    /** Puts itself into these two. Without a bottom one, both share the top one. It comes again when that changes. */
    abstract void show(ViewGroup top, ViewGroup bottom);

    boolean key(KeyEvent e) {
        return false;
    }

    boolean motion(MotionEvent e) {
        return false;
    }

    /** Whether it used the key to go back for itself. */
    boolean back() {
        return false;
    }

    /** Another app is in front now. */
    void pause() {
    }

    /** What it needs to come back as it is after Android ended the app. */
    String save() {
        return null;
    }

    abstract void close();
}
