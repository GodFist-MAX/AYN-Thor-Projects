# Music extensions: contract version 1

A music extension is an ordinary Android app that gives [CrossBeat](../crossbeat) and [Crosswave](../crosswave-launcher) more to play: playlists, liked tracks, the song in a video, related tracks, or lyrics. Extensions are optional. Both apps work fully without one, know no particular one, and only ask those that the user has paired.

This page is all you need to build one. The apps' side of it is [`Extensions.java`](src/dev/crossbeat/core/Extensions.java).

## How it works

1. The extension declares a service and a content provider in its manifest. That's how an app finds it.
2. In the app, the user picks the extension and approves it. The app remembers the extension's package name and signing certificate.
3. In the extension, the user approves the app. The extension remembers the app's package name and signing certificate.
4. The app calls the extension's provider and gets JSON back.

Either side can end this at any time.

## The manifest

```xml
<application android:label="My extension">
    <service android:name=".MarkerService" android:exported="true">
        <intent-filter>
            <action android:name="dev.crossbeat.action.MUSIC_PROVIDER" />
        </intent-filter>
        <meta-data
            android:name="dev.crossbeat.MUSIC_PROVIDER_AUTHORITY"
            android:value="com.example.extension.music" />
    </service>

    <provider
        android:name=".SampleProvider"
        android:authorities="com.example.extension.music"
        android:exported="true" />

    <!-- The screen where the user approves apps -->
    <activity android:name=".MainActivity" android:exported="true">
        <intent-filter>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.LAUNCHER" />
        </intent-filter>
    </activity>
</application>
```

- The service only marks the app as an extension. Nobody starts or binds it.
- The authority has at most 200 letters, digits, dots, hyphens, and underscores. Its provider belongs to the same app as the service.
- Service and provider are exported and ask for no permission. The apps are signed with different keys, so a permission for one signature would shut them out. The provider checks each caller instead.
- The user sees the extension under its app label, with its package name and certificate.

## Calls

Every method is one [`ContentProvider.call(method, arg, extras)`](https://developer.android.com/reference/android/content/ContentProvider#call(java.lang.String,%20java.lang.String,%20android.os.Bundle)):

- `method` is one of the names below, and `arg` is null.
- `extras` holds the request, a JSON object as a string under the key `json`.
- The answer is a `Bundle` with a JSON object as a string under the key `json`.
- When something goes wrong, that object is `{"error":{"code":"…","message":"…"}}`.

A field marked optional may be missing or null. Ignore fields you don't know, and answer a method you don't know or don't offer with the error `unsupported`.

Android calls the provider on background threads, more than one at a time. An app waits 20 seconds for an answer.

## Pairing

### In the app

The app shows the extension's name, package name, and certificate, and asks the user. After that it only talks to this package with this certificate. It checks the certificate before and after every call, so an update signed with the same key changes nothing. With any other certificate, also after a key rotation, the app asks nothing more until the user has removed the extension and paired it again.

### In the extension

`requestPairing` is the only method an app may call before the user has approved it. Its request is `{}`, and the answer is one of these:

```json
{"status":"pending"}
```

```json
{"status":"approved"}
```

- Answer right away, and don't wait for the user. The app asks again when the user comes back to it.
- Remember who asked, and let the user decide on a screen of the extension. An app in the background [can't open one by itself](https://developer.android.com/guide/components/activities/background-starts), so show a notification, or wait: the app offers a button that opens the extension's launcher activity.
- Show the app's name, its package name, and the SHA-256 of its certificate, because any app can use any name. Say so when the user had approved the same package with another certificate.
- Any app can ask, and as often as it likes. Notify the user once for each app at most.
- Never approve an app without the user. Give the approve button `android:filterTouchesWhenObscured="true"`, so that no other app can draw something over it to get a tap.
- Save the certificate that was on the screen. The app may have been replaced while the user was reading.
- List the approved apps, and let the user take back each approval. The next call then gets the error `not_paired`.

### Checking the caller

Do this for every call except `requestPairing`, and for every file that you open:

1. Ask `getCallingPackage()` in the provider, on the thread that Android called. Android makes sure that the caller has this name. Refuse when it's null.
2. Read the certificate that this package has now: `getPackageInfo` with `GET_SIGNING_CERTIFICATES`, `getApkContentsSigners()`, and the SHA-256 of each.
3. Refuse unless the user approved this package with this certificate. Answer `not_paired`, and look at the request only after that.

The package name alone isn't enough: once an app is uninstalled, anyone can offer another one under its name. Its label, `arg`, and the request prove nothing at all.

An app that calls your provider is [visible to yours](https://developer.android.com/training/package-visibility/automatic) without a `<queries>` element. Android forgets that when the device restarts, so save the app's label with its approval to still show it in your list.

## Methods

| Method | What the app gets |
|---|---|
| [`info`](#info) | What the extension is and offers |
| [`requestPairing`](#in-the-extension) | Whether the user has approved the app |
| [`library`](#library) | The user's playlists, liked or saved tracks, or uploads |
| [`playlist`](#playlist) | A playlist's tracks |
| [`identify`](#identify) | The song in a video, and what the video says about itself |
| [`related`](#related) | Tracks that go well with one |
| [`lyrics`](#lyrics) | A track's lyrics |

### info

Request: `{}`. Answer:

```json
{"v":1,"name":"My extension","capabilities":["library","playlist"]}
```

`v` is the version of this contract. `capabilities` names the methods you offer out of `library`, `playlist`, `identify`, `related`, and `lyrics`. An app doesn't offer the others to the user. When it's empty, the app tries them all.

### library

```json
{"section":"liked","pageToken":"…"}
```

`section` is `playlists`, `liked`, `saved`, or `uploads`. `pageToken` is optional and comes from the page before. The answer has `playlists` for the first section and `tracks` for the others:

```json
{"playlists":[],"tracks":[],"nextPageToken":null}
```

A section that you don't have is an empty list. While there is more, `nextPageToken` is any text that lets you find the next page. The app returns it unchanged, and stops at null or at a token it has had before.

### playlist

```json
{"id":"mix","pageToken":"…"}
```

`id` comes from one of your playlists. The answer has `tracks` and `nextPageToken`, as above.

### identify

```json
{"videoUrl":"https://www.tiktok.com/@someone/video/7300000000000000001"}
```

`videoUrl` is the https address of a video that the user imported or shared. It can be a short link such as `https://vm.tiktok.com/…`. In the answer, everything is optional:

```json
{"title":"First Light","artist":"The Samples","caption":"new steps","hashtags":["dance"],"isAi":false}
```

`hashtags` come without the #. `isAi` says whether the video was made with AI. Leave out what you don't know instead of guessing: the app shows title and artist as the video's song. What the user typed in wins over your answer.

### related

```json
{"track":{"id":"…","title":"First Light","artist":"The Samples","source":"youtube"}}
```

The answer has `tracks`, the best ones first.

The track can come from anywhere: the device, YouTube, this extension, or only a title and artist that the user typed in. Use its title, artist, ISRC, and YouTube video ID, and its `id` only when it's one of yours. It never has an address in another app or in the device's storage, because you couldn't open that.

### lyrics

The request is the same as for `related`. The answer has one of these, both, or neither:

```json
{"syncedLyrics":"[00:12.00]First line\n[00:15.30]Second line","plainLyrics":"First line\nSecond line"}
```

`syncedLyrics` is in the LRC format. The app asks you when it finds no synced lyrics in the song's own file or at [LRCLIB](https://lrclib.net). For a video called "The Samples - First Light (Official Video)", `title` is then First Light, and `artist` The Samples. The app keeps synced lyrics for 60 days and plain ones for 7. After `not_found` or an empty answer, it asks again when 3 days have passed.

## Track and Playlist

| Track | Type | |
|---|---|---|
| `id` | string | Needed. Yours to choose, and unique among your tracks |
| `title` | string | Needed |
| `source` | string | Needed: `local`, `youtube`, or `soundcloud` |
| `artist`, `album` | string | Optional |
| `durationMs` | number | Optional, in milliseconds |
| `isrc` | string | Optional, 12 characters without hyphens |
| `artworkUrl` | string | Optional [address](#addresses) of a picture |
| `uri` | string | Optional [address](#addresses) of the audio |
| `youtubeVideoId` | string | Optional, the 11 characters |

The apps play a `youtube` track by its `youtubeVideoId`, in YouTube's own visible player or in the YouTube app, and never by `uri`. Other tracks play in the app's media player and need a `uri` for that. A `local` track without one is left out.

| Playlist | Type | |
|---|---|---|
| `id` | string | Needed |
| `title` | string | Needed |
| `trackCount` | number | Optional |
| `artworkUrl` | string | Optional [address](#addresses) of a picture |

## Addresses

`uri` and `artworkUrl` take two kinds of address:

- `https://…`
- `content://<your authority>/…`, with exactly the authority from your manifest

The app drops every other address: another app's or Android's own content, such as `content://media/…`, and `http:`, `file:`, `data:`, and all the rest. It opens addresses with its own rights, and otherwise an extension could make it read its private files or the user's.

For a content address, the app opens a file from your provider. [Check the caller](#checking-the-caller) in `openFile` as well, and don't let the path lead out of the folder you mean. Give a real file and not a pipe, so that the player can jump in it.

## Errors

| Code | When |
|---|---|
| `not_paired` | The user hasn't approved this app, or its certificate has changed |
| `unsupported` | You don't offer this method |
| `invalid_request` | The request isn't what this page says |
| `not_found` | There's no such playlist or track |
| `rate_limited` | A service you use has had enough requests for now |
| `internal` | Anything else |

`message` is one short sentence for the user, without account data, keys, or addresses. The app treats every other code as `internal`.

## Limits

The app checks everything it gets. Stay well below these limits:

| | At most | Better |
|---|---|---|
| Answer | 500,000 characters | under 100,000 |
| Playlists or tracks in an answer | 500 of each | about 100 |
| Time for an answer | 20 seconds | under 5 |
| Calls that an app has waiting for you | 8 | |
| JSON inside JSON | 64 levels | |
| `pageToken` | 2,048 characters | |
| `id` | 512 characters | |
| `uri`, `artworkUrl` | 2,048 characters | |
| `title`, `artist`, `album` | 500 characters | |
| `caption` | 4,000 characters | |
| `hashtags` | 60 of 100 characters | |
| `syncedLyrics`, `plainLyrics` | 100,000 characters each | |
| An error's `message` | 300 characters | |

An answer that is too long, too deep, or not valid JSON is refused as a whole. Longer texts and lists are cut. An item with a longer `id` is left out, and so is a longer address or page token.

Android moves answers through [a buffer of 1 MB](https://developer.android.com/reference/android/os/TransactionTooLargeException) that all of an app's calls share, and a character takes two bytes there. So send long lists in pages.

## A complete example

This extension has one playlist with five songs. The core's tests run exactly this code against the apps' side, together with an app that isn't paired, one with a changed certificate, and one whose approval was taken back.

`MarkerService.java`:

```java
package com.example.extension;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Marks this app as an extension. Nobody starts or binds it. */
public class MarkerService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
```

`SampleProvider.java`:

```java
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
```

`Approvals.java`:

```java
package com.example.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeSet;

/** The apps that may use this extension, each with the certificate that the user saw when approving it. */
public final class Approvals {
    private final Context context;
    /** Package names, each with the SHA-256 of its signing certificate. */
    private final SharedPreferences approved, waiting;

    public Approvals(Context context) {
        this.context = context;
        approved = context.getSharedPreferences("approved", Context.MODE_PRIVATE);
        waiting = context.getSharedPreferences("waiting", Context.MODE_PRIVATE);
    }

    /** Whether the user approved this app, and it's still signed with the same certificate. */
    public boolean allows(String packageName) {
        String now = certificate(packageName);
        return now != null && now.equals(approved.getString(packageName, null));
    }

    /** Remembers that this app asks, and returns whether it's approved already. */
    public boolean request(String packageName) {
        if (allows(packageName)) return true;
        String now = certificate(packageName);
        if (now != null) waiting.edit().putString(packageName, now).apply();
        return false;
    }

    /** For this extension's own screen: the apps that wait for the user, each with its certificate. */
    public Map<String, ?> waiting() {
        return waiting.getAll();
    }

    /** For the same screen: the apps that were approved. */
    public Map<String, ?> approved() {
        return approved.getAll();
    }

    /** @param certificate the one that the screen showed, not the one that the app has by now */
    public void approve(String packageName, String certificate) {
        waiting.edit().remove(packageName).apply();
        approved.edit().putString(packageName, certificate).apply();
    }

    /** The user said no, or takes the approval back. */
    public void remove(String packageName) {
        waiting.edit().remove(packageName).apply();
        approved.edit().remove(packageName).apply();
    }

    /** The SHA-256 of the app's signing certificate as it is now, or null when there is no such app. */
    private String certificate(String packageName) {
        if (packageName == null) return null;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            // Nearly every app has one. When there are several, they count together.
            TreeSet<String> all = new TreeSet<>();
            for (Signature s : info.signingInfo.getApkContentsSigners()) {
                StringBuilder hex = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) hex.append(String.format("%02X", b));
                all.add(hex.toString());
            }
            return all.isEmpty() ? null : String.join(",", all);
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) {
            return null;
        }
    }
}
```

What's left for you is the screen: it lists `waiting()` and `approved()`, and calls `approve` and `remove`.

## Try it

`adb` can call a provider like any other app. The user hasn't approved it, so this has to answer `not_paired`:

```bash
adb shell content call --uri content://com.example.extension.music --method info
```
