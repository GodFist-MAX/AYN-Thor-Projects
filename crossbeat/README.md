# CrossBeat

CrossBeat is a music app for both of the Thor's screens. The top screen shows what's playing, with its artwork and its lyrics. The bottom screen has your library, the queue, and the controls. It plays the music on the device, turns the TikTok videos you liked into a radio, and can add your YouTube playlists. With one screen, everything fits on that one.

Package: `dev.crossbeat.music`. TikTok import, the radio, YouTube, lyrics, and extensions come from the [music core](../music-core/), which it shares with [Crosswave](../crosswave-launcher/).

## Features

- **Two screens:** Now Playing on top, in the colors of the artwork, with what's next and the time. Below it are the library, the radio, TikTok, YouTube, search, the settings, the queue, and the controls. Another app can take the top screen while the controls stay on the bottom one.
- **One screen:** the same pages, with Now Playing a tap or Start away. Settings › Screens › Use both screens turns the second one off.
- **Your music:** songs, albums, and artists from the device's media library, with their covers. Short clips and the sounds of games are left out, and a setting brings them back.
- **Playback:** goes on in the background, with a notification and the media buttons of headsets. It pauses for other apps' music and when headphones come out, and carries on after a call or an alarm. The queue is there again after a restart, also when its files were moved in the meantime.
- **Queue:** shuffle, repeat all or one, play next, reorder, and remove.
- **Lyrics:** the current line stands out and stays in its place while the others go by. They show beside the artwork, or beside YouTube's player without covering it. When they're wrong, find others, or move their timing.
- **Translated lyrics:** under each line, how it sounds in Latin letters, such as romaji for Japanese, and what it means in your language. Both are made on the device.
- **TikTok likes:** import your likes from the file TikTok gives you, or share a video to CrossBeat. Give each video its song, and say whether it shows dancing or AI dancing.
- **Radio:** a mix of the songs in those videos. What you liked often or lately comes more, dancing and AI dancing a little more, and nothing repeats.
- **YouTube (optional):** search for official videos, your playlists, and your liked videos, with a Google key of your own. They play in YouTube's own player while it's on screen, or in YouTube or YouTube Music.
- **Extensions (optional):** other apps can add playlists and name the songs in videos, after you've paired them.
- **Readable on any artwork:** text keeps a contrast of at least 4.5:1 and icons 3:1, over white and black covers too.

CrossBeat works without YouTube and without an extension. Where one is missing, the page says what it would add and how to get it.

## Controls

The controller works on both screens: up from the first line of the bottom screen leads to the top one.

| Button | What it does |
|---|---|
| D-pad, left stick | Move the highlight |
| Right stick | Run through a list |
| A | Choose |
| B | Back |
| X | Play or pause; with an empty queue, shuffle everything |
| Y | Options for the highlighted song, or for the lyrics |
| L1 / R1 | Tab to the left / right |
| L2 / R2 | Previous / next song |
| Select, or press the left stick | Jump between the page, the queue, and the controls |
| Start, or press the right stick | Now Playing, or the current song in the queue |

Everything also works by touch: hold a song for its options. On a keyboard, use the arrow keys, Enter, Esc, Space (play or pause), Menu (options), and Page Up and Page Down (tabs).

## Permissions

| Permission | What for | Without it |
|---|---|---|
| Music and audio | Reading the songs on the device. Android asks when you tap Allow | Everything but your library works |
| Notifications | The player in the notifications. Android asks when music first plays | Music still plays in the background, and you stop it in the app |
| Foreground service, wake lock | Playing on with the screen off | Android grants these by itself |
| Internet | YouTube, lyrics and their translation, and what a paired extension offers. Nothing else | Android grants this by itself |
| Network state | Google's library looks for a connection before it downloads a language | Android grants this by itself |

Answer Android's questions with a tap: the D-pad doesn't get to their buttons. When you've said no twice, Android doesn't ask again. The button then opens Android's settings for CrossBeat.

## Lyrics

The microphone button, in the controls and in the corner of Now Playing, shows the lyrics beside the song or hides them. The bottom screen also has a **Lyrics** page, for when another app is on the top one.

CrossBeat looks for them here, and takes the first synced ones. It shows plain ones when none are synced:

1. a file next to the song with the same name: `Song.lrc` for `Song.mp3`
2. the tags in the song's file
3. [LRCLIB](https://lrclib.net), a free database that its users fill
4. the extensions you've paired

| | By touch | With the controller |
|---|---|---|
| Go to a line in the song | Tap it | Up or down to it, then A |
| Look around | Swipe | Up and down |
| Follow the song again | **Follow the song**, or wait a moment | B, or wait a moment |
| Get to the buttons around the lines | Tap them | Left or right |
| Options | **⋯**, or hold a line | Y |

The options help when something is off:

- **Find other lyrics** searches LRCLIB for the title and artist you type. Each result shows its length, and whether it's synced.
- **Timing** moves the lines earlier or later, by a tenth of a second at a time. Or choose the line that's sung right now.
- **This song has no lyrics** hides them.
- **Undo your changes** goes back to what CrossBeat found by itself.

What you change is kept for that song, and works offline.

### Translation

**Translate with Google** shows up when the lyrics are in another language than yours. Under each line come its sound, when it's in another script, and its translation. The sound is romaji for Japanese, romaja for Korean, and pinyin for Chinese. The translation is powered by [Google Translate](https://cloud.google.com/translate), through Google's ML Kit, and made on the device.

The first time, CrossBeat asks before it downloads the song's language, 31 to 48 MB. After that, translations also work offline. English comes with the app; if you read another language, it needs that one too. The sound needs no download.

Pick your language in the lyrics' options or in the settings, both under **Translate to**. There are 59. Settings › **Languages on this device** shows what each one takes, and deletes those you don't need.

Google made this for casual and simple text, and it sees one line at a time. So a line can come out odd.

### What others learn

- LRCLIB learns the title, artist, and length of a song that has no synced lyrics on the device, once you open its lyrics. For a file without tags, title and artist come from its name. It also learns what you type into the search for lyrics, and sees the app's name and version and, as every server does, your internet address. Settings › **Look for lyrics online** turns all of this off. It's on at first.
- Google ML Kit translates the lyrics on the device, and they never leave it. Nothing goes to Google until you download a language. From then on, Google's library reports how it's used: an ID for this installation, the app with its version and signature, the device's maker and model, the Android version and build, the country, language and time zone, the type of network and any mobile operator, the languages you download, and for each line when it was translated, the two languages, the number of characters, how long it took, and any errors. The lyrics aren't part of it.
- A paired extension that has lyrics is asked for those of a song when the places before it have no synced ones.

LRCLIB has no license for commercial use, and lyrics belong to their authors and publishers. A CrossBeat that's sold or has ads needs [another source](../music-core/README.md#lyrics).

## Import your TikTok likes

1. In TikTok, open Settings and privacy › Account › Download your data.
2. Choose **JSON** as the file format and request the data. TikTok tells you when it's ready, which can take a few days.
3. Download it to the Thor. In CrossBeat, open TikTok › **Import** and choose it. The ZIP works, and so does the JSON file in it. With the controller, use the list view of Android's file picker: in its grid, the D-pad doesn't get past the first file.
4. Open **Waiting** and give each video its title and artist. **Watch it** opens the video in TikTok. While you type, CrossBeat suggests songs from your library. A song that's on the device plays from there; the others open in YouTube Music, or play from YouTube once that's set up.

Only the liked videos, favorite videos, and favorite sounds are kept, on the device. Messages, comments, and the rest are skipped. Importing a newer file adds what's new and keeps the songs you've named. CrossBeat never asks TikTok for anything, and the file has only a date and a link for each video, so it can't tell you the song by itself.

To add one video, tap Share in TikTok and pick CrossBeat. Short links (`vm.tiktok.com`, `vt.tiktok.com`, `tiktok.com/t/…`) don't say which video they lead to, so a video can be in the list twice when it also comes from a file.

## Set up YouTube

This needs a Google Cloud project of your own. It's free, and only you use it. [Set up YouTube](../music-core/README.md#set-up-youtube) has every step; in short:

1. In CrossBeat, open YouTube › **Set it up**. It shows the package name and the SHA-1 of the key that signed your copy.
2. On a computer, make a project with an Android OAuth client in Google's [setup for personal use](https://console.cloud.google.com/auth/overview/personal), with those two values.
3. In that project, turn on the [YouTube Data API v3](https://console.cloud.google.com/apis/library/youtube.googleapis.com) and make an [API key](https://console.cloud.google.com/apis/credentials) that only works for that API and this app.
4. Type the key in, or put it in a file and choose that. [`youtube-config.example.json`](../music-core/youtube-config.example.json) is an empty one:

```json
{
  "apiKey": "",
  "clientId": ""
}
```

5. **Sign in with Google** for your playlists and liked videos. CrossBeat can only read them.

The computer that built CrossBeat shows the SHA-1 too:

```bash
keytool -list -v -keystore keys/crossbeat.jks -alias crossbeat -storepass:file keys/crossbeat.pass | grep SHA1
```

Search works with the key alone. Google allows 100 searches a day, and CrossBeat shows how many are left. The key is encrypted on the device, never leaves it except to Google, and isn't in backups. Never commit a file with a key in it.

A YouTube video plays only while its player is on screen. When you leave CrossBeat or cover the player, it stops; that's Google's rule for its player. To listen with the screen off, open the song in YouTube Music.

## Extensions

An extension is a separate app that gives CrossBeat playlists, liked and saved songs, uploads, or lyrics, or names the songs in videos. None is needed, and none comes with CrossBeat.

1. Install the extension, and open Settings › **Extensions**. It's in the list by itself.
2. Choose it, check its package name and the fingerprint of its certificate, and tap **Pair**.
3. Open the extension from there, and approve CrossBeat in it as well. When you come back, the two are paired.

Its lists are then in Library › **Extensions**, and playing one puts up to 500 of its songs into the queue. To have it name the songs in your TikTok videos, tap **Let … name their songs** in TikTok › **Waiting**. CrossBeat sends it the links of the waiting videos, up to 500 at a time, and only when you tap that.

An extension learns nothing before you pair it, and its songs and covers open only while it's paired. If it's ever signed with another key, CrossBeat stops asking it and says so. **Take back the pairing** ends it at any time.

To write one, see the [extension contract](../music-core/EXTENSIONS.md), which has a complete example.

## Requirements

- AYN Thor, or another device with Android 13 or newer. It has run in Android's emulator with two screens in the Thor's sizes, and hasn't been tried on a device yet.
- To build: macOS or Linux, with the tools below.

## Build

`./build.sh` builds `build/CrossBeat.apk` without Gradle: aapt2, then javac, d8, zipalign, and apksigner. It expects:

- the [music core](../music-core/), next to this folder, in `~/music-core` or `~/Documents/music-core`, or where `MUSIC_CORE` says
- a JDK 17 or newer, in `JAVA_HOME_17` (default `~/xmb-launcher/tools/jdk/Contents/Home`, CrossBar's)
- `android.jar` from Android SDK platform 35, in `ANDROID_JAR` (default CrossBar's `tools/android-35/android.jar`)
- Android build-tools with aapt2, d8, zipalign, and apksigner, in `BUILD_TOOLS` (default `~/thor-naruto/tools/android-37.0`)

The first build downloads the [libraries for translated lyrics](../music-core/translate/README.md#libraries-and-their-licenses) and checks each file. They make up about 12.5 MB of the APK. It also creates a signing key in `keys/`. Keep it private and backed up: a build signed with another key can't update an installed copy, and needs a new OAuth client for YouTube.

For an emulator on a PC, build with `LYRICS_ABIS="arm64-v8a x86_64" ./build.sh`. The APK then has Google's library for a PC's processor too.

## Install

```sh
adb install -r build/CrossBeat.apk
```

Then open CrossBeat from the app list. It opens on both screens and starts with the button for your music.

## Development

- `./test.sh` runs the tests on a plain JVM. It needs the same JDK, `android.jar`, and core, and no device. They cover playback (audio focus, headphones, broken files, the saved queue), an extension's files, covers that don't load, the contrast of every color on made-up covers, the library's order, what the d-pad picks, which lyrics show when, which line is the current one, and where they go beside a song or a video. The core has [tests of its own](../music-core/README.md#tests) for the import, the radio, extensions, and where lyrics come from. All lyrics in the tests are made up.
- `test/fakes` stands in for Android's player, audio focus, and session, together with the core's `test/fakes`.
- `adb shell dumpsys activity dev.crossbeat.music/.MainActivity` prints what plays, the number of the current line of the lyrics, and the whole queue while the app is open. It leaves out what the lyrics say.

## Limits

- Related songs from extensions aren't shown yet, though the contract has them.
- A video that's longer or shorter than the song gets plain lyrics. Pick synced ones with **Find other lyrics**, and set their timing.
- Arabic, Persian, Urdu, Hebrew, and Thai are translated, but not written in Latin letters.
- Songs that are only on YouTube don't play in the background.
- TikTok's file doesn't name songs, so that's up to you or an extension.

## Credits

- [Inter](https://rsms.me/inter/) by Rasmus Andersson, under the SIL Open Font License (`app/assets/fonts/LICENSE.txt`).
- Google Translate, through ML Kit, translates the lyrics. The libraries for that and their licenses are in [the core](../music-core/translate/README.md#libraries-and-their-licenses).

## History

- **2026-12-30:** First version: Now Playing on the top screen, and the library, queue, and controls on the bottom one, or all of it on one screen; music from the device with background playback; TikTok likes, the songs you name for them, and the radio made from them; YouTube search, playlists, and liked videos with a key of your own; and optional extensions.
- **2026-12-30:** Lyrics that follow the song, on the top screen, beside YouTube's player, or on a page of their own, with a search for others, their timing, and a translation with the sound of each line under it.
