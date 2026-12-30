package com.example.extension;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;

/** Answers the apps that the user approved in this extension, and nobody else. */
public class SampleProvider extends ContentProvider {
    private static final String[] SONGS = {"First Light", "Second Wind", "Third Rail", "Fourth Wall", "Fifth Season"};
    private static final int PAGE = 2;

    private Approvals approvals;

    @Override
    public boolean onCreate() {
        approvals = new Approvals(getContext());
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        // Android makes sure that the calling app has this name. Only this thread knows it.
        String caller = getCallingPackage();
        if (method.equals("requestPairing")) return reply(put(new JSONObject(), "status", approvals.request(caller) ? "approved" : "pending"));
        if (!approvals.allows(caller)) return reply(error("not_paired", "Open this extension and approve the app there."));
        try {
            String json = extras == null ? null : extras.getString("json");
            JSONObject answer = answer(method, new JSONObject(json == null ? "{}" : json));
            return reply(answer == null ? error("unsupported", "This extension doesn't offer that.") : answer);
        } catch (JSONException | NumberFormatException e) {
            return reply(error("invalid_request", "The request isn't what the contract says."));
        }
    }

    /** What this extension does. Null for a method that it doesn't offer. */
    protected JSONObject answer(String method, JSONObject request) throws JSONException {
        switch (method) {
            case "info":
                return new JSONObject().put("v", 1).put("name", "Sample").put("capabilities", new JSONArray().put("library").put("playlist"));
            case "library":
                if (request.getString("section").equals("playlists"))
                    return new JSONObject().put("playlists", new JSONArray().put(new JSONObject().put("id", "mix").put("title", "My mix").put("trackCount", SONGS.length)));
                return new JSONObject().put("tracks", new JSONArray());
            case "playlist":
                if (!request.getString("id").equals("mix")) return error("not_found", "This playlist is gone.");
                return tracks(request.isNull("pageToken") ? 0 : Integer.parseInt(request.getString("pageToken")));
            default:
                return null;
        }
    }

    /** One page of tracks. The page token is the position where the next page starts. */
    private static JSONObject tracks(int from) throws JSONException {
        JSONArray tracks = new JSONArray();
        int to = Math.min(from + PAGE, SONGS.length);
        for (int i = from; i < to; i++) {
            tracks.put(new JSONObject().put("id", "song-" + i).put("title", SONGS[i]).put("artist", "The Samples").put("album", "")
                    .put("durationMs", 180_000).put("source", "local").put("uri", "content://com.example.extension.music/songs/" + i));
        }
        return new JSONObject().put("tracks", tracks).put("nextPageToken", to < SONGS.length ? String.valueOf(to) : JSONObject.NULL);
    }

    protected static JSONObject error(String code, String message) {
        return put(new JSONObject(), "error", put(put(new JSONObject(), "code", code), "message", message));
    }

    private static JSONObject put(JSONObject o, String key, Object value) {
        try {
            return o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static Bundle reply(JSONObject o) {
        Bundle b = new Bundle();
        b.putString("json", o.toString());
        return b;
    }

    /** For the content addresses above. Any app can ask for a file, so this checks its caller as well. */
    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!approvals.allows(getCallingPackage())) throw new SecurityException("This app isn't approved.");
        try {
            // Only a number gets through, so no address leads out of the folder.
            File song = new File(getContext().getFilesDir(), "songs/" + Integer.parseInt(uri.getLastPathSegment()) + ".mp3");
            return ParcelFileDescriptor.open(song, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (NumberFormatException e) {
            throw new FileNotFoundException();
        }
    }

    // The contract doesn't use the rest.

    @Override
    public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String where, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String where, String[] args) {
        return 0;
    }
}
