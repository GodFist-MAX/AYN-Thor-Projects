package dev.crossbeat.music;

import android.animation.ValueAnimator;

import java.util.ArrayList;
import java.util.List;

/** The tone both screens draw with. It moves to a new artwork's colors in one short fade. */
final class Look {
    interface Listener {
        void onTone();
    }

    Tone tone = Tone.BRAND;
    private Tone target = Tone.BRAND;
    private ValueAnimator fade;
    private final List<Listener> listeners = new ArrayList<>();

    void add(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void remove(Listener l) {
        listeners.remove(l);
    }

    void show(Tone next) {
        if (next == target) return;
        target = next;
        if (fade != null) fade.cancel();
        Tone from = tone;
        fade = ValueAnimator.ofFloat(0, 1);
        fade.setDuration(420);
        fade.addUpdateListener(a -> set(Tone.between(from, next, (float) a.getAnimatedValue())));
        fade.start();
    }

    private void set(Tone t) {
        tone = t;
        for (Listener l : new ArrayList<>(listeners)) l.onTone();
    }
}
