# Music core

The shared music logic of [CrossBeat](../crossbeat) and [Crosswave](../crosswave-launcher): tracks and the play queue, the TikTok import, the radio, YouTube, lyrics, and the client for optional music extensions. It has no screens, services, or activities; those belong to each app.

It's plain Java for Android 13 (API 33) in the package `dev.crossbeat.core`, without any library except for [translated lyrics](translate/README.md). Nothing here is prebuilt: each app compiles these sources together with its own.

| Classes | What they do |
|---|---|
| `Track`, `Playlist`, `Page` | A song or video from any source, a playlist, and one page of either, as Java and as the JSON that extensions use |
| `PlayQueue` | What plays now and next: shuffle, repeat, up next, and saving it for later |
| `TikTokImport`, `TikTokLink`, `TikTokStore`, `TikTokItem` | Reads TikTok's "Download your data" file (JSON or ZIP) and shared links, and keeps the liked and favorite videos and favorite sounds with the songs you give them |
| `Classifier`, `Category` | Tells songs, dancing, and AI dancing apart by a video's caption and hashtags |
| `Radio`, `Song`, `PlayHistory` | Makes a queue from the liked songs: more of what you liked often or lately and of dancing, without repeats |
| `YouTube`, `YouTubeVideo`, `GoogleAccount`, `TokenSource` | The YouTube Data API with your own key and account: playlists, liked videos, and a search for official videos |
| `YouTubePlayer` | YouTube's own embedded player in a WebView |
| `LyricsFinder`, `SongLyrics`, `LyricsLine`, `LyricsMatch` | [Finds a song's lyrics](#lyrics), tells which line is sung now, and keeps what you correct |
| `LyricsTranslator`, `Language`, `LanguageModel`, `LineExtra` | [Translates lyrics and writes them in Latin letters](translate/README.md), line by line and on the device |
| `Extensions`, `Extension`, `Identification`, `Lyrics` | Finds, pairs, and asks [music extensions](EXTENSIONS.md) |
| `MusicException` | Everything that can go wrong, with a code for the app and a sentence to show |

The comment on each class says how to use it.

## Use it in an app's build.sh

The app folders are also built on their own, outside the repository. So `build.sh` looks for the core in `$MUSIC_CORE`, then next to the app's folder, then in `~/music-core` and `~/Documents/music-core`. After `cd "$(dirname "$0")"`, add:

```bash
# The shared music core: $MUSIC_CORE, next to this folder (links resolved), or in ~ or ~/Documents.
music_core() {
  local d
  for d in "${MUSIC_CORE:-}" "$(pwd -P)/../music-core" "$HOME/music-core" "$HOME/Documents/music-core"; do
    if [ -n "$d" ] && [ -d "$d/src/dev/crossbeat/core" ]; then (cd "$d" && pwd -P); return; fi
  done
  echo "music-core wasn't found. Put it next to this folder, or set MUSIC_CORE to where it is." >&2
  return 1
}
CORE="$(music_core)"
```

Then give its sources to javac with the app's own. The quotes keep a path with spaces in one piece:

```bash
find "$CORE/src" app/java "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
```

A missing core stops the build with that message.

Translated and romanized lyrics need a few libraries, and are in a folder of their own: [`translate`](translate/README.md). An app that doesn't show them leaves it out.

## What each app takes care of

- **Manifest:** the core needs `android.permission.INTERNET`, and this to see extensions:

```xml
<queries>
    <intent><action android:name="dev.crossbeat.action.MUSIC_PROVIDER" /></intent>
</queries>
```

- **One of each:** make one `TikTokStore`, `PlayHistory`, `GoogleAccount`, `YouTube`, `Extensions`, `LyricsFinder`, and `LyricsTranslator` for the whole app. What throws `MusicException` reads files or waits for others, so it stays off the main thread.
- **Import and share:** `TikTokImport.read` takes the stream of the document the user picked, and `TikTokStore.addShared` the text and subject from Android's share menu.
- **Radio:** `Radio.queue` gives songs on the device as local tracks. The others are YouTube tracks without a video. Look each one up with `YouTube.findTrack` when its turn comes and not all at once, because there are 100 searches a day. Without a setup, `YouTube.musicUrl` still opens the song in YouTube Music.
- **YouTube's data:** Google allows keeping it for 30 days. The search cache and a restored `PlayQueue` see to that. Anything else that's saved should be the song and not the video that was found for it.
- **YouTube's player** plays only while it's visible, with nothing over it, and one at a time. When its WebView dies it takes the app's other WebViews with it, so each of those needs an `onRenderProcessGone` that returns true.
- **Lyrics:** call `LyricsFinder.kept` when a song starts and `find` when its lyrics are on screen, and interrupt `find` when the song changes. With `android.permission.READ_MEDIA_AUDIO`, the core can read a song's tags and the `.lrc` file next to it. The settings need the switch for `setOnline`.
- **YouTube's settings** show `YouTube.status()` with the package name and SHA-1, and link to `YouTube.TERMS_URL`, `PRIVACY_URL`, and `PERMISSIONS_URL`, which Google's terms ask for.

## Set up YouTube

This is optional. Without it, everything but YouTube's search, playlists, and liked videos works, and songs still open in YouTube Music.

The apps use Google's official YouTube Data API with a key and a sign-in of your own, from a free Google Cloud project. Set up each app on its own: Google wants one project for each app, and each app has its own package name and signing key.

1. **See what to register.** The app's YouTube settings show its package name and the SHA-1 of its signing key. On the computer that built the app, this command shows the SHA-1 too. It's for Crosswave, in its folder; for CrossBeat, write `crossbeat` in all three places:

```bash
keytool -list -v -keystore keys/crosswave.jks -alias crosswave -storepass:file keys/crosswave.pass | grep SHA1
```

2. **Make a project with an OAuth client.** Sign in to Google Cloud with the account whose playlists you want to see, and open the [setup for personal use](https://console.cloud.google.com/auth/overview/personal). It's made for apps that only you use: Google doesn't have to review them, and the sign-in doesn't end after a week. Create a new project, choose Android as the application type, and enter the package name and the SHA-1. (An ordinary project works too, with External as its audience and yourself as a test user. Google then wants you to sign in again every seven days.)
3. **Turn on the API.** Open the [YouTube Data API v3](https://console.cloud.google.com/apis/library/youtube.googleapis.com) in that project and enable it.
4. **Make an API key.** On the [Credentials page](https://console.cloud.google.com/apis/credentials), choose Create credentials › API key. Restrict it to the YouTube Data API v3, and to Android apps with the same package name and SHA-1, so that a lost key is of little use to anyone else.
5. **Enter them in the app.** Type the key in, or fill in a copy of [`youtube-config.example.json`](youtube-config.example.json), pick it in the app, and delete it afterwards. Git ignores the copy when it's called `youtube-config.json`. The client ID is only there for your own notes: Google recognizes the app by its package name and SHA-1. Search works now.
6. **Sign in** for your playlists and liked videos. Choose the account from step 2; Google refuses any other. The app may only read your YouTube account, never change it.

A new client or key can take from a few minutes to a few hours to work. An app that's signed with another key, for example after a build on another computer, needs a new OAuth client with that key's SHA-1. Google deletes an OAuth client that isn't used for six months.

## Lyrics

What you picked by hand for a song always wins. Without that, the first of these with synced lyrics does, and plain lyrics show only when none has synced ones:

1. An `.lrc` file next to the song, with the same name: `Song.lrc` for `Song.mp3`.
2. The tags in the song's own file: MP3, AAC, WAV, AIFF, FLAC, Ogg Vorbis, Opus, and M4A.
3. [LRCLIB](https://lrclib.net), a free database that its users fill. It needs no key or account.
4. The paired extensions that have lyrics.

LRCLIB's lyrics count only when title and artist fit, and synced ones only when the length is the same within 2.5 seconds, because another recording has its lines at other times. When the wrong lyrics show up anyway, search for others and pick them, say that the song has none, or move the lines by up to 10 minutes. All of that is kept for each song, works offline, and can be undone.

LRCLIB's rules are kept: the app says who it is, sends one request at a time, waits when it's told to, and asks nothing about a song that's skipped in the first three seconds. Synced lyrics are kept for 60 days, plain ones for 7, and "none" for 3.

**LRCLIB has no license for commercial use.** Its documentation names no license at all, and the lyrics belong to their authors and publishers. An app that's sold or has ads needs another source, or permission from them.

## Limits

- **TikTok:** the apps never ask TikTok for anything. An export has a date and a link for each video and nothing about the song, caption, or hashtags, so its videos have no song and no category until you, shared text, or an extension gives them one.
- **Short links:** `vm.tiktok.com`, `vt.tiktok.com`, and `tiktok.com/t/…` links have no video ID in them. Each is kept under its own code, so the same video can be there twice: from its short link, and from an export or its full link.
- **YouTube search:** Google allows 100 searches a day for each project. Results are cached for 30 days, or 3 when nothing was found, and the settings show how many searches are left. Everything else shares another 10,000 requests a day.
- **YouTube playback:** only in YouTube's own visible player, or in the YouTube and YouTube Music apps. It never plays in the background or behind a game. Some videos only play on YouTube itself.
- **Lyrics:** a video that's longer or shorter than the song, for example because of an intro, gets plain lyrics. You can pick synced ones by hand and move them. Android doesn't let the apps read a `.txt` file next to a song, only `.lrc`.

## Privacy

- An export is read as a stream. Only liked videos, favorite videos, and favorite sounds are kept, in the app's private storage. Messages, comments, login history, and everything else in it are skipped and never stored.
- The API key, the client ID, and the account's name are encrypted with a key from the Android Keystore, in a folder that backups leave out. Google's sign-in tokens stay with Android. None of this gets into logs or error messages.
- The key only goes to `youtube.googleapis.com`, and a search goes there without your account. Signing out withdraws the app's access at Google, and removing the setup deletes the key and every cached result.
- LRCLIB learns the title, artist, and length of a song that has no synced lyrics on the device, once you open its lyrics. For a file without tags, title and artist come from its name. It also learns what you type into the search for lyrics, and sees the app's name and version and, as every server does, your internet address. One switch in the app turns all of this off. It's on at first.
- Google ML Kit translates the lyrics on the device, and they never leave it. Nothing goes to Google until you download a language. From then on, Google's library reports how it's used: an ID for this installation, the app with its version and signature, the device's maker and model, the Android version and build, the country, language and time zone, the type of network and any mobile operator, the languages you download, and for each line when it was translated, the two languages, the number of characters, how long it took, and any errors. The lyrics aren't part of it.
- An app tells an extension nothing before you've paired the two, and then only what it asks about: the link of a video, or a track. [The contract](EXTENSIONS.md) has the details.

## Tests

`./test.sh` compiles the core and its tests and runs them on a plain JVM. It needs a JDK 17 or newer, in `JAVA_HOME_17` (default CrossBar's in `~/xmb-launcher/tools/jdk/Contents/Home`), `JAVA_HOME`, or the `PATH`. With `android.jar` in `ANDROID_JAR` and the build-tools in `BUILD_TOOLS`, or where the apps' build scripts look for them, it also compiles the core for Android itself. The first run downloads the [libraries for translated lyrics](translate/README.md#libraries-and-their-licenses).

- `test/fixtures` has made-up TikTok exports in three layouts. The tests build ZIPs, broken files, and very large ones from scratch.
- `test/fakes` stands in for Android's classes, with a pretend device where apps are installed, signed, and removed.
- All lyrics in the tests are made up, and a pretend LRCLIB and a pretend translator answer. No test uses the network. ML Kit itself needs a device.
- `test/sample` is the example extension from [EXTENSIONS.md](EXTENSIONS.md). The tests pair the client with it, and check that the page shows the same code.
