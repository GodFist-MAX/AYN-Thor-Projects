# AYN Thor Projects

Software I made for my AYN Thor with [Grok Build](https://x.ai/cli). The Thor is a two-screen Android 13 handheld with a Snapdragon 8 Gen 2 and an Adreno 740 GPU.

| Project | What it is |
|---|---|
| [CrossBar](crossbar-launcher/) | A PSP/PS3 XMB-style home launcher for both screens, with a game library, emulator launching, and 30/60 FPS presets |
| [Crosswave](crosswave-launcher/) | CrossBar's XMB launcher in the Crosswave theme (or any Cocoon theme), with a quick menu, notification controls, categories you choose apps for, and a one-screen mode |
| [CrossBeat](crossbeat/) | A two-screen music app: Now Playing on top with synced and translated lyrics, and the library, queue, and controls below, with a radio made from your TikTok likes |
| [AniDeck](anideck/) | A two-screen anime app built on Aniyomi extensions, with its own player, offline downloads, controller support and AniList lists |
| [Coronamon](coronamon/) | An on-screen companion that installs, updates and watches over the apps made for the Thor |
| [Turnip drivers](turnip-drivers/) | Thor-tuned Mesa Turnip from StevenMXZ v27.0.0-R4-patch, packaged for AdrenoTools |
| [Thor Finder](thor-finder/) | Shows the Thor's storage in macOS Finder over USB |
| [Thor tools](thor-tools/) | Small helpers for scripting the Thor over adb |

## Timeline

Commits are in the order the projects were last updated, and each is dated to when its files last changed. Each project's README has its own history.

- **2026-11-11:** Turnip drivers, Thor Finder
- **2026-11-12:** CrossBar (with its bottom screen and joystick lights), AniDeck, Coronamon
- **2026-11-13:** CrossBar performance presets and bottom-screen feeds; AniDeck crash recovery, recently played and saved shows; Coronamon bug log, with new bugs sent to Grok Build and GitHub issues; CrossBar problem reports to Coronamon; AniDeck renderer crash reports to Coronamon
- **2026-11-14:** CrossBar Now Playing for video apps; AniDeck on the bottom screen
- **2026-11-15:** checks in with Grok Build each time the Thor is plugged in and hands new bugs to automatic fix runs
- **2026-11-16:** Coronamon: adds a Grok Build page to the Den with buttons to check status, pause or resume automatic runs, turn them off or on, stop the cu…; Downloads: save episodes on the Thor and watch them offline; Updates install on the Thor again
- **2026-11-18:** Coronamon gets a Grok brain: chat in the Den's Talk tab, plus fresh lines every day
- **2026-11-21:** CrossBar: video › Folders now shows the real folder tree, with internal storage and the SD card merged (show and season folders, episodes i…; AniDeck 2.0: a native app on Aniyomi extensions, with its own player and offline downloads; AniDeck: Re:ANIME (reanime.cz) as a recommended source, ready-made MKV downloads, sound in separate-audio downloads, and intro marks offline; no more gray haze over the bottom screen
- **2026-11-22:** Recently watched videos for Coronamon's TV; Played downloads for Coronamon's TV; Coronamon's home, house button and messages
- **2026-11-25:** Coronamon: coronamon has a new personality and can talk out loud
- **2026-11-29:** CrossBar: subtitles in the video player, with ASS styling
- **2026-11-30:** CrossBar: finished LibreTorrent downloads sorted into show and season folders; CrossBar: fixes videos that played with sound but no picture (G Gundam); Coronamon: the Update button can have the Mac rebuild an app; CrossBar: app icons update with the app; Crosswave: a new home launcher built on the Crosswave theme, for one or both screens; Coronamon: publishes Crosswave too; Crosswave: rebuilt as CrossBar's menu in the Crosswave theme; Coronamon: publishes the rebuilt Crosswave
- **2026-12-01:** Coronamon: Claude Opus brain and Grok Build on the Thor, through the Mac's Grok Build
- **2026-12-02:** Fixes the freeze and the bottom screen; Crosswave can read the feed
- **2026-12-06:** AniDeck: downloads keep their English subtitles inside the file (MKV), so they show in any player; earlier downloads are updated
- **2026-12-07:** Crosswave: themes get a background for each category, changing like CrossBar's, under their own moving light
- **2026-12-08:** Crosswave: themes can bring swappable background sets and a live wallpaper, chosen in Theme Settings
- **2026-12-09:** Coronamon: the Mac's folders in the Thor's Files app, the Thor in Finder on plug-in, and apps that update by themselves
- **2026-12-14:** Coronamon: Mac rebuilds look up the newest release first, so a deleted release's link can't break an update; Coronamon: apps listed in a private file on the Mac stay out of this repo
- **2026-12-20:** AniDeck: downloads tracked across AniZone and Re:ANIME, each labeled with its site; AniDeck: Cast to TV, for Chromecasts and TVs with Chromecast built in; CrossBar: the video player casts to Chromecasts and TVs with Chromecast built in
- **2026-12-29:** Turnip drivers packaged from StevenMXZ v27.0.0-R4-patch for the Adreno 740; Crosswave: the video player casts to Chromecasts and TVs with Chromecast built in

## Building

The Android apps build without Gradle (aapt2, javac, d8, zipalign, apksigner) from a single `build.sh`. Each README lists the toolchain it expects.

- Signing keys aren't in this repository. Each build script creates a new key in `keys/` the first time it runs.
- An APK signed with a different key can't update an installed copy; uninstall it first, which clears that app's data.

## What isn't here

- Games, ROMs, BIOS files, keys, firmware and saves.
- Emulators, other people's apps and their APKs.
- Toolchains (JDK, Android SDK, NDK and build-tools), the Mesa source tree, and third-party libraries. Each README says where to get them.
