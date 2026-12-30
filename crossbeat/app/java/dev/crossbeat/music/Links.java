package dev.crossbeat.music;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.Display;

import dev.crossbeat.core.Track;
import dev.crossbeat.core.YouTube;

/** Opens songs and pages in other apps. */
final class Links {
    private Links() {}

    /**
     * Plays a song in YouTube Music or YouTube: the app when it's installed, else the browser. It opens on the
     * main display, so the deck stays in view on the other one.
     */
    static void open(Activity from, Track t, boolean music) {
        if (from == null || t == null) return;
        App.get.playback.pause();
        String address = music ? YouTube.musicUrl(t) : YouTube.watchUrl(t);
        Intent i = view(address).setPackage(music ? YouTube.YOUTUBE_MUSIC_APP : YouTube.YOUTUBE_APP);
        try {
            from.startActivity(i, Screens.on(Display.DEFAULT_DISPLAY));
        } catch (ActivityNotFoundException e) {
            open(from, address);
        }
    }

    static void open(Activity from, String address) {
        if (from == null) return;
        try {
            from.startActivity(view(address), Screens.on(Display.DEFAULT_DISPLAY));
        } catch (ActivityNotFoundException e) {
            App.get.notice("No app on this device opens web pages");
        }
    }

    private static Intent view(String address) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Android's page for this app, for a permission it no longer asks about. */
    static void appSettings(Activity from) {
        if (from != null) from.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", from.getPackageName(), null)));
    }
}
