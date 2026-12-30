package dev.crossbeat.music;

import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.RemoteException;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.Made;
import dev.crossbeat.core.Track;

import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The files of an extension that a test installs, and which of them were asked for. */
final class SampleFiles extends ContentResolver {
    interface Answer {
        AssetFileDescriptor open(Uri u) throws RemoteException, FileNotFoundException;
    }

    static final String AUTHORITY = "com.example.extension.music", SONG = "content://" + AUTHORITY + "/songs/1";
    static final Track TRACK = new Track("1", "Paper Boats", "The Samples", "", 180_000, null, null, Track.LOCAL, SONG, null);

    final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    volatile Answer answer = u -> new AssetFileDescriptor(u.toString());

    static List<Extension> extension(Extension.State state) {
        return Collections.singletonList(Made.extension(state == Extension.State.MISSING ? null : AUTHORITY, state));
    }

    @Override
    public ContentProviderClient acquireUnstableContentProviderClient(String authority) {
        if (!AUTHORITY.equals(authority)) return null;
        return new ContentProviderClient() {
            @Override
            public AssetFileDescriptor openAssetFile(Uri u, String mode) throws RemoteException, FileNotFoundException {
                eq("r", mode);
                asked.add(u.toString());
                return answer.open(u);
            }
        };
    }

    @Override
    public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        return null;
    }

    private static void eq(String want, String got) {
        if (!want.equals(got)) throw new AssertionError("wanted " + want + ", got " + got);
    }
}
