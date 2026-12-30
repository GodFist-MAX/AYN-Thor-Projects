# AniDeck A15 Test

A test version of [AniDeck](../anideck/README.md) for the Samsung Galaxy A15, to see how AniDeck runs on a slower phone. It works by touch on one screen and needs no other app. It keeps AniDeck's sources, player, downloads, AniList lists and casting, and adds a test report on how it runs.

It installs next to AniDeck. One APK runs on the 5G model (SM-A156) and the 4G one (SM-A155), on 64-bit and 32-bit systems, from Android 13 on.

Package: `dev.anideck.a15`

## What's different from AniDeck

- **Its own app:** name, package, icon, version, signing key, feed and download folder (`Movies/AniDeck A15`).
- **Android 14 to 17:** it targets Android 15, so newer phones don't warn that it was made for an older Android. Background downloads stop when they've used up Android 15's daily limit of 6 hours, and go on when you next open AniDeck.
- **32-bit libraries** next to the 64-bit ones.
- **Player:** turns with the phone. Its turn button switches between upright and sideways, also with auto-rotate off. Upright, subtitles go right under the picture. When the phone's video decoder fails, Android's own takes over and the episode goes on.
- **Little memory:** AniDeck keeps running when Android closes its hidden page for a source's Cloudflare check. Re:ANIME opens a hidden page of its own, which this doesn't cover.
- **Touch:** larger buttons, rows and tabs. Without internet, a strip above the page says so and covers none of them.
- **One screen:** a TV that mirrors the phone isn't taken for the Thor's second screen.
- **Test report:** see below.

What decides how fast AniDeck runs is unchanged: video quality, buffers, memory and the look of its pages.

## Test report

Open it from Settings › Test report, or with a long press on the app's icon. Share hands it to the app you pick, as text. Until then it stays on the phone. It never says who is logged in, which sources are installed or what was played.

- **Phone and versions:** model, Android, WebView and AniDeck versions, chip, memory, screen, video decoders and battery settings
- **This run:** start-up time, frame times, how often the pages were busy, memory and heat
- **Episodes:** the wait for the picture, video format and decoder, dropped frames, rebuffering, battery temperature and playback errors
- **Crashes and other stops:** when and where in the code, also when Android closed AniDeck to free memory
- **Earlier runs:** the last nine in short

It looks once a minute, only while AniDeck is open, and keeps the last ten runs and episodes in one small file. Clear empties it.

## Install

1. Get the APK onto the phone and open it in My Files.
2. If Android says the source isn't allowed, tap Settings and allow it for My Files (or the browser you used).
3. If Auto Blocker stops it, turn that off in Settings › Security and privacy › Auto Blocker, install, and turn it on again. Advanced Protection blocks it too, for as long as it's on.
4. If Play Protect asks, let it scan the app or choose to install anyway.
5. Open AniDeck A15 Test, then Extensions, and install Re:ANIME or AniZone.

A newer APK installs over this one when it has the same signing key. With another key, uninstall first, which clears AniDeck's settings, history and test report. Downloaded episodes stay on the phone.

## Build

`bash build.sh` builds `build/AniDeck-A15-<version>.apk`. It needs the same tools as [AniDeck](../anideck/README.md#build) and the `patch` command, and the first build downloads the same libraries and makes a signing key in `keys/`.

It never changes AniDeck: it works on a copy of [`../anideck`](../anideck/) in `build/`, applies `patches/`, puts the files in `overlay/` on top and runs AniDeck's own `build.sh` there. If AniDeck has changed so much that a patch no longer fits, the build stops and names the patch.

Raise the version name and code at the top of `build.sh` for each APK you hand out.

## History

- **2026-12-30:** First version, 2.0-a15.1.
