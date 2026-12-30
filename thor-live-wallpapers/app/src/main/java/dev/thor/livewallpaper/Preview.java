package dev.thor.livewallpaper;

import android.view.SurfaceHolder;
import android.view.SurfaceView;

import dev.thor.lkd.Fit;
import dev.thor.lkd.FrameSource;
import dev.thor.livewallpaper.ui.Deck;

/** Plays full-size wallpapers in a view, with the same {@link Playback} the wallpaper engine uses. */
final class Preview implements SurfaceHolder.Callback {
    private final Playback playback = new Playback();
    private String playing = "";
    private Fit.Crop crop = Fit.Crop.FIT;

    Preview(SurfaceView view) {
        view.getHolder().addCallback(this);
    }

    /** Starts a picture unless it is already playing. An empty show is black. */
    void show(Deck.Show show, int fps) {
        Library.Item item = show.item();
        String next = item == null ? "black" : item.id + ' ' + fps;
        boolean same = next.equals(playing);
        if (same && show.crop() == crop) return;
        playing = next;
        crop = show.crop();
        if (item == null) {
            playback.clear();
            return;
        }
        if (same) playback.place(crop);
        // The halves of a span start together, or they would not match.
        if (!same || crop != Fit.Crop.FIT) playback.play(item, crop, fps);
    }

    void show(FrameSource source, int fps) {
        if (playing.equals("frames")) return;
        playing = "frames";
        playback.play(source, fps);
    }

    void resume() {
        playback.resume();
    }

    void pause() {
        playback.pause();
    }

    void release() {
        playback.release();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        // surfaceChanged always follows and has the size
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        playback.attach(holder.getSurface(), width, height);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        playback.detach();
    }
}
