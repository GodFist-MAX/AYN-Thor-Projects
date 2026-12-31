# Crosswave

Crosswave is [CrossBar](../crossbar-launcher/) in the Crosswave theme: the same PSP/PS3-style XrossMediaBar on the top screen and the same touch companion on the bottom screen, dressed in the Crosswave theme made for the [Cocoon](https://cocoon-shell.com/) frontend: glass orbs on a cyan wave. It also wears any other Cocoon theme, and adds a quick menu, notification controls, categories you choose apps for, and a one-screen mode.

Package: `dev.crosswave.launcher`. It installs next to CrossBar and keeps its own settings.

## Features

- **CrossBar's menu, exactly:** the Settings, Photo, Music, Video, TV & Video, Game, Apps, Network and Friends categories, the game library from `/sdcard/Roms/<system>` with emulator launching, the PS5-style detail panel, local music and the native video player (subtitles, picture-in-picture, and Cast to TV), Google TV downloads, Friends, the bottom-screen pages and feeds, Now Playing, and the frame-rate presets. See [CrossBar's README](../crossbar-launcher/README.md).
- **Themes (Settings › Theme Settings › Theme):** the built-in Crosswave, every theme Cocoon has downloaded (`/sdcard/Cocoon/themes`, with the sound, music and platform-art packs they use), your own in `/sdcard/Crosswave/themes` in Cocoon's format, and CrossBar Classic (CrossBar's own wallpapers, light wave and symbols). A theme sets:
  - the wallpapers for both screens, pictures or videos (Cocoon's `main` for the top screen, `external` for the bottom)
  - **Theme Background Animation (on by default):** a theme can bring a background for each category, which changes like CrossBar's wallpapers, with its own moving light over them
  - **Theme Backgrounds:** a theme can bring more than one set of category backgrounds; pick one set, or All of Them to take turns between every set
  - **Live Wallpaper (off by default):** a theme can bring animated wallpapers that play behind every category in place of its backgrounds, and pause while a game or app covers the menu
  - **Live Background (Settings › Theme Settings › Live Background, off by default):** an `.lkd` animation (the old Pioneer / Carrozzeria OEL format) drawn by the GPU behind the whole top screen. It does not take touches, scroll, or input from the XMB, and it stays behind a Digivice wheel and home-screen widgets when that layout is in front of it. Playback speed, brightness and scale are in the same menu. **Scale** covers the whole screen either way: Stretch to fill (the default) shows all of a clip in the screen's shape, and Crop/zoom to fill keeps the clip's own shape and trims the rest. It pauses while an app is in front or the screen is off, and it never draws faster than the 30 or 60 FPS preset. While it shows, the menu's text and icons sit on dark translucent plates, and dark theme icons get a thin light outline, so they stay readable over any clip. **Bottom Screen › Span both screens** shares one picture: the top (display 0, 1920×1080) shows the upper half and the bottom (display 4 on the Thor, 1240×1080) shows a centered band of the lower half. Import a file from storage or an https link into `/sdcard/Crosswave/lkd`. The list under Animation shows what's in that folder each time it opens. While the chosen file can't be read, its rows say so and the theme's own background shows, and the animation starts by itself once the file is there. See [tools/lkd-gen](tools/lkd-gen/README.md) to make new files. No Pioneer clips are included.
  - the colors of the menus, panels, highlights and buttons
  - **Theme Icons:** the menu's own icons as the theme's glass orbs: its folder and platform art where it has some, otherwise the symbol drawn on the theme's empty orb
  - **Themed App Icons (option):** apps with an Android 13 themed icon, and apps Crosswave has a symbol for (emulators, browsers, Settings, Files and others), get the theme's orb too
  - **Theme Sounds** and **Theme Music:** the theme's interface sounds, and its background music while the menu is on screen; the music steps aside for other music and videos
  - **Stick Lights:** the joystick rings in the theme's colors (Theme Colors), following the artwork of what's playing (Match Media), or your own Thor colors. Crosswave only sets them while it's the home screen or on screen.
- **Digivice layout (Settings › Theme Settings › Top Screen, off by default):** a round wheel docked at one side of the top screen takes the menu's place, and Android widgets and pinned apps fill the rest. It has six categories: Games, Video & TV, Apps, Settings, Music and Photos.
  - A swipe, or left and right on the d-pad and on both sticks, turns the wheel. Down or A opens the category's list beside it, where a setting's row shows its value.
  - The rows below Top Screen choose the look (Time Stranger with white icons, or Cyber Sleuth), the side and the size. The Widget and Pin buttons on the top screen add widgets and apps, which can be moved, resized and removed. With Crosswave as the home app, other apps can add their widgets and shortcuts there too.
  - The bottom screen follows the wheel, without the Friends button. Video & TV has two folders there, TV with the video apps and Video with the files, and the first tile of each leads to the other. While only the wheel shows, a tap on a folder or an app opens the wheel's list at it.
- **Same selection by every input:** the d-pad, left stick and touch move through the same menu. On the top screen, a swipe steps once for every icon it passes (left and right for categories, up and down for items), a tap selects and a second tap opens, and a long press opens the options. The bottom screen works by touch as in CrossBar.
- **Categories you choose apps for:** every app is in Apps, and also in the category it fits. Crosswave knows many apps, and goes by the category the others give themselves. One that gives none is a video app when it is simply called Video, Movies or TV, or when it opens videos and its name says video or player, but not when it says gallery, files, music or the like. Android's own Gallery, which gives none either, and Google Photos are photo apps. On the bottom screen, the apps in Photo come before its pictures and albums. Every icon of an app counts by itself, such as a gallery's second one for videos. The video player of a system app, such as a gallery's, is listed under its own name even if it has no icon, and opens that app's list of videos.
  - Options › **Add to Category…** on any app puts it in Game, Apps, Network, TV & Video, Music, Photo or Friends (or takes it out again). A video app that only its name tells moves there from TV & Video.
  - Each of those categories ends with **Add Apps**, a list of every app to switch in or out with A. In Apps it pins apps to the top.
  - Options › **Hide App** takes an app out of every category; Settings › System Settings › Hidden Apps brings it back.
- **More in Music:** four rows add songs from elsewhere to the ones on the Thor, all in one queue. All four are optional, and a row says what it needs while it can't do anything yet.
  - **TikTok:** reads the file with your data that TikTok makes for you (JSON or ZIP), and takes links from Android's share menu. Crosswave keeps your liked videos, favorite videos and favorite sounds, and skips everything else in the file. The file doesn't say which song is in a video, so each one waits in a list until you give it a title and artist.
  - **Radio:** a mix of the songs you named under TikTok, with more of those you liked often or lately. A song that's on the Thor plays from there. The others play as their official YouTube video, once YouTube is set up.
  - **YouTube:** search, your playlists and your liked videos, with your own free key from Google ([how to set it up](../music-core/README.md#set-up-youtube)). A video plays in YouTube's own player on the top screen and stops when something covers it, or opens in the YouTube or YouTube Music app.
  - **Music Extensions:** separate apps that bring their own songs and playlists, once you've paired them in both apps. Anyone can [write one](../music-core/EXTENSIONS.md).
- **Quick menu:** one of two windows at a time. They open on the bottom screen, and the controller still drives them from the top.
  - **Quick Settings (Select, or tap the time on the bottom screen):** Wi-Fi, Bluetooth, Quiet (Do Not Disturb), stick lights, theme music, one or two screens, and Settings; brightness and volume sliders; and what's playing, with its controls. Wi-Fi and Bluetooth switch through [Shizuku](https://github.com/RikkaApps/Shizuku) once it has said yes to Crosswave; without it they open Android's own panel.
  - **Notifications (Alerts on the bottom screen, or X in Quick Settings):** your notifications with their buttons (Y dismisses one, a sideways swipe too), and below them the recent messages from social apps that you dismissed.
- **Notification controls:** Friends › Notification Controls and Network › Notification Controls list social apps such as X, YouTube, Discord and Twitch with an on/off switch each. Settings › Notification Settings has the same for every app, and Pop-up Banners: new notifications slide in on the bottom screen.
- **One-screen mode (Settings › System Settings › Screens, or the quick menu):** the bottom screen goes back to Android's launcher, and the quick menu and banners show on the top screen.
- **Swipe-Up Tabs (Settings › System Settings, off by default):** while another app is on the bottom screen, a swipe up from its bottom edge shows Music, Friends and Home over that app. A swipe down or a tap anywhere else hides them.
  - **Music** opens the player, and **Friends** lists who's online on Steam and Discord and what they're playing. Both open on the bottom screen, so a game on the top screen keeps running. **Home** brings Crosswave back there.
  - It needs Android's "Display over other apps". The setting leads to that page: choose Crosswave and turn on "Allow display over other apps".
  - **Games with two screens** draw their lower one over every app down there, so the player, the list and Crosswave's page lie over that screen. The game keeps running and keeps the controller. The X or **Back to the Game** brings its lower screen back, and it comes back by itself when another app comes to the front or when Crosswave crashes. Crosswave knows melonDS, DraStic, Azahar, Citra, Mandarine, Eden Duo and PPSSPP Duo. Any other such game gives itself away with the first touch on its lower screen.
  - An invisible strip, 12 dp tall, along the bottom edge (or right above Android's three buttons) waits for the swipe. A tap on it doesn't reach the app. A centered 4:3 picture of a DS or 3DS game ends well above it. A page of Eden Duo or PPSSPP Duo fills the screen, so a button at its very edge takes taps only above the strip.
  - Android's own Settings, permission dialogs and apps that hide such windows hide the strip for as long as they show, on either screen.
- **From Cocoon:** Game › Play Log (play time and launches for every app and game) and Photo › Screenshots by Game (grouped by the app they were taken in), plus Cocoon's themes, game art and descriptions.
- **Launcher basics:** open on either screen, app shortcuts (once Crosswave is the default home), Close App, App Info and Uninstall.
- **Problem reports:** when [Coronamon](../coronamon/README.md) is installed, script errors, renderer crashes and launches that fail go to his bug log.

## Controls

The same as CrossBar's, with Select for Quick Settings.

| Button | Menu | Quick menu |
|---|---|---|
| D-pad, left stick | Move | Move |
| A | Open | Press |
| B | Back | Close |
| X | | Change to the other window |
| Y | Options | Dismiss a notification |
| Select | Quick Settings | Close; in Notifications, back to Quick Settings |
| Start | Music | |
| L1 / R1 | Up / down 5 items | |
| L2 / R2 | First / last item | |

In the YouTube player, A plays or pauses, ◀ ▶ skip 10 seconds, L1 and R1 go to the previous and next track, ▼ moves to the buttons, X opens the video in YouTube and Y in YouTube Music, and B closes the player.

With a controller, switch Android's file picker to its list view. In its grid view, the d-pad doesn't get past the first file.

## Requirements

- AYN Thor on firmware 1.0.0.377 (Android 13). Other devices aren't tested.
- A Mac with [adb](https://developer.android.com/tools/releases/platform-tools). The dev scripts expect it at `~/platform-tools/adb`.

## Build

`./build.sh` builds `build/Crosswave.apk` without Gradle: aapt2, then javac, d8, zipalign and apksigner. It expects:

- a JDK 17 or newer, in `JAVA_HOME_17` (default `~/xmb-launcher/tools/jdk/Contents/Home`, CrossBar's)
- `android.jar` from Android SDK platform 35, in `ANDROID_JAR` (default CrossBar's `tools/android-35/android.jar`)
- Android build-tools with aapt2, d8, zipalign and apksigner, in `BUILD_TOOLS` (default `~/thor-naruto/tools/android-37.0`)
- the shared [music core](../music-core/), which is compiled with the app: in `MUSIC_CORE`, next to this folder, or in `~/music-core` or `~/Documents/music-core`
- Python 3, which `tools/walls.py --index` uses to rebuild the wallpaper index
- the Android NDK at `NDK` (default `~/thor-turnip/android-ndk-r29`) for the video player's sound decoder: `tools/build_audio.sh` downloads FFmpeg 7.1.5, checks its checksum and builds `libcbaudio.so` once (FFmpeg stays out of the repository)
- the Shizuku API 13.1.5 client (Apache-2.0); `libs/fetch_shizuku.sh` downloads it from Maven Central and checks its checksums, and the build runs it when the jars are missing

The first build creates a signing key in `keys/`. Keep it private and backed up; builds signed with another key can't update an installed copy.

## Install

```sh
adb install -r build/Crosswave.apk
P=dev.crosswave.launcher
adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow     # themes and ROM folders
adb shell appops set $P GET_USAGE_STATS allow             # play time, Play Log, Swipe-Up Tabs over games with two screens
adb shell appops set $P WRITE_SETTINGS allow              # the brightness slider
adb shell cmd notification allow_listener $P/$P.NotifListener
adb shell cmd package set-home-activity $P/.MainActivity
```

Crosswave asks for notification, music, video and photo access when it first opens. To try it without making it the home app, open Crosswave from the app list; Home then still goes to the current launcher. Settings › System Settings › Default Home App makes it the home screen.

Swipe-Up Tabs need one more permission, which Android only gives on a page of its own: Settings › System Settings › Swipe-Up Tabs › On › Open Settings, choose Crosswave, turn on "Allow display over other apps", then go back. The same page is in Android under Settings › Apps › Special app access › Display over other apps. After a restart or an update, the swipe works again by itself when Crosswave has notification access, otherwise once Crosswave is opened.

Crosswave reads `/sdcard/Crosswave/config.json` for Steam, Discord and YouTube keys, and CrossBar's `/sdcard/CrossBar/config.json` when it has none of its own. With CrossBar installed too, only CrossBar sorts finished LibreTorrent downloads into show folders, so the two never move the same files.

Music › YouTube has a key of its own. It's entered in YouTube Settings there and stays encrypted in the app's private storage.

## Making themes

A theme is a folder with a `theme.json`, in Cocoon's format (`wallpapers/`, `folder_art/`, `icons/`, `smart_folders/`, `icon_overlays/`, `sounds/`, `music/`). Crosswave also reads:

- `orb.png`: a 512 px glass orb with no symbol, which Crosswave draws its symbols on
- `"lights": ["#RRGGBB", "#RRGGBB"]` in `theme.json`: the left and right stick colors (default: the accent gradient)
- `wallpapers/<key>/`: pictures for one category, shown in name order and changing like CrossBar's wallpapers. The keys are CrossBar's: `settings`, `photo`, `music`, `video`, `tv`, `game`, `apps`, `network`, `friends`, the emulator keys (`psp`, `nds`, `n3ds`, `ps2`, `switch`, `retroarch`, `rpgmaker`, `android`), and `all` for every category without a set of its own. Keep the left side dark, where the menu sits.
- `"wallpaper_sets": [{"id", "name", "dir"}]` in `theme.json`: sets of category backgrounds for Theme Settings › Theme Backgrounds. Each `dir` (under `wallpapers/`; `wallpapers` itself when left out) holds `<key>/` folders like the ones above. The first set is the default.
- `"live_wallpapers": [{"id", "name", "file"}]` in `theme.json`: videos under `wallpapers/` (MP4, WebM, MOV or MKV) for Theme Settings › Live Wallpaper. They play muted and looping behind the menu, drawn natively like video wallpapers; a 1920x1080 H.264 loop with a dark left side works best.
- Live Background is separate from the theme: `.lkd` files in `/sdcard/Crosswave/lkd`, chosen in Settings › Theme Settings › Live Background. Make them with [tools/lkd-gen](tools/lkd-gen/README.md). A 640×360 (or 1920×1080) sequence has the top screen's shape. It can be bright anywhere: the menu brings its own dark plates. The app does not include Pioneer or Carrozzeria clips.
- `"wave"` in `theme.json`: the moving light drawn over the theme's pictures (not over videos), `"vibranium"` (chevrons, hatched lines and traveling energy) or `"ribbon"` (CrossBar's light wave)

## Development

- `dev/preview.py` serves both pages with made-up data, so the UI can be worked on in a desktop browser. `dev/preview_tunes.py` has the part for Music's TikTok, Radio, YouTube and extensions.
- `dev/shoot.py top|bottom OUT.png [key:NAME | tap:X,Y | drag:… | eval:JS ...]` drives the preview in headless Chrome, with stand-ins for the Android side, and saves a screenshot.
- `dev/dual.sh`, `dev/shot.sh`, `dev/perf.py`, `dev/cdp.py`, `dev/connect.sh` and `dev/devserver.py` work as in CrossBar, on the Thor.
- `adb shell setprop debug.crosswave.cast HOST:PORT` adds a receiver at that address to the player's Cast to TV list, for testing with [AniDeck's stand-in Chromecast](../anideck/README.md#development) through `adb reverse tcp:8009 tcp:8009`. It's cleared on reboot.
- `dev/CastEntryCheck.java` asks the player's cast entry with nothing connected. It prints `no active cast session`.
- `dev/LkdCheck.java` checks the live background without a Thor: both scales on both screens, the glow, the frame timing, and a file from `tools/lkd-gen` opened by the app's reader. Its first lines say how to run it.
- `tools/make_glyphs.py THEME_DIR` draws Crosswave's symbols and lifts the empty orb from the Crosswave theme's icons.
- `tools/import_theme.py SRC_DIR ID` copies a Cocoon theme into the built-in themes in smaller formats.
- `tools/make_icon.py` draws the app icon.
- `tools/walls.py` and `tools/sync_googletv.sh` are CrossBar's (wallpapers, Google TV downloads).

## Credits

- The menu, both screens and most of the native code are [CrossBar](../crossbar-launcher/)'s.
- The Crosswave theme (glass icons, wave wallpapers, interface sounds and music) is original, first made for Cocoon.
- The `.lkd` layout (20-byte `zLKD` header, then gzip of a tar holding one 24-bit BMP of stacked frames) was documented by [Carozerra](https://github.com/youxufkhan/carozerra) (MIT, Copyright 2026 Yousuf Khan). Crosswave's reader, player and `tools/lkd-gen` are written here and do not copy that project. Pioneer and Carrozzeria animation files are not included; put ones you already have in `/sdcard/Crosswave/lkd`, or import an https link in Theme Settings. Carozerra's own clips are not part of this license.
- [Dual Screen Wallpaper Tool](https://github.com/YesItsKira/Dual-Screen-Wallpaper-Tool) (GPL-3.0) describes laying one picture across both screens of a Pocket DS or AYN Thor. None of its code or artwork is included. Span both screens uses the Thor sizes (top 1920×1080 on display 0, bottom 1240×1080 on display 4) as one 1920×2160 picture, with the narrower bottom band centered.
- [Better Dual Screen Assistant](https://andreyvelsk.github.io/GAFT/project/better-dual-screen-assistant/) is a separate assistant for the Thor's two screens (display modes, quick settings, recording). Its page does not grant a license to reuse the app, and none of its files are included. It is only a reference for the dual-screen handheld, not for the animation format.
- [Inter](https://rsms.me/inter/) by Rasmus Andersson, under the SIL Open Font License (`app/assets/www/fonts/LICENSE.txt`), as in CrossBar.

## History

- **2026-11-30:** First version: Cocoon's Crosswave theme as a home launcher for both screens. The top screen keeps Crosswave's orbs, selection ring and dock, in Game, Apps, Network and Media rows that you can add apps to, move apps between, sort and rename; taps and swipes select exactly like the d-pad and stick. The bottom screen shows Crosswave's hero view and what's running, and R1 opens a quick menu there with Wi-Fi, Bluetooth, Quiet, stick lights, brightness, volume, media controls and notifications. Themes (the built-in Crosswave, Cocoon's downloaded themes and your own) set the wallpapers, the system orbs, optional themed app icons and the stick light colors. Also: notification controls for social apps like X and YouTube, a single-screen mode, and Cocoon's platform folders, Play Log, Screenshots, Start menu and A–Z app list.
- **2026-11-30:** Rebuilt on CrossBar: Crosswave is now CrossBar's XrossMediaBar and bottom-screen companion, exactly, in the Crosswave theme. A theme (Crosswave, any theme Cocoon has downloaded, your own, or CrossBar Classic) sets both screens' wallpapers (pictures or videos), the menu colors, the system icons as glass orbs, optional themed app icons, its interface sounds and music, and the stick light colors. Added to CrossBar's menu: Add to Category and Add Apps for Game, Apps, Network and the other categories, Hide App and Close App; a quick menu on Select with Wi-Fi, Bluetooth, Quiet, lights, music, screens, brightness, volume, what's playing and notifications; notification controls for social apps like X and YouTube in Friends and Network, with pop-up banners; a one-screen mode; Play Log and Screenshots by Game; and swipes on the top screen that step through the menu like the d-pad.
- **2026-12-02:** Fixes the freeze (Input dispatching timed out) and the crash report from Dec 1: theme video and animated GIF wallpapers now play natively behind the menu on both screens instead of inside the two WebViews, whose shared GPU thread stalled while drawing them. The bottom screen now stays Crosswave's while Crosswave is on top: when the default home's bottom screen covers it (CrossBar's, for example), Crosswave takes it back within a second, and it gives the bottom screen back when another home comes to the top screen. Themes can bring their own fonts (theme.json fonts: file, unicode_range, weight). dev/preview.py can preview any theme folder (PREVIEW_THEME).
- **2026-12-07:** Themes can give each menu category its own backgrounds (wallpapers/<category>/ in the theme), which change like CrossBar's wallpapers, with the theme's own moving light over them (theme.json "wave"): CrossBar's light wave, or the new vibranium style with chevrons, hatched lines and traveling energy. Settings › Theme Settings › Theme Background Animation turns it on or off (on by default).
- **2026-12-08:** Themes can bring more than one set of category backgrounds (theme.json "wallpaper_sets"), chosen in Settings › Theme Settings › Theme Backgrounds, where All of Them takes turns between every set. Themes can also bring live wallpapers (theme.json "live_wallpapers"): videos that play natively behind every category when Settings › Theme Settings › Live Wallpaper turns one on (off by default), and pause while a game or app covers the menu. The theme's own moving light stays off over video wallpapers.
- **2026-12-29:** Settings › Theme Settings › Live Background plays an `.lkd` animation on the GPU behind the top screen (1920×1080). It stays behind the menu, ignores touch and scrolling, and pauses when an app is in front or the screen is off. Speed, brightness, scale (Stretch to fill or Crop/zoom to fill), import from storage or an https link, and an optional span onto the bottom screen are in that menu. `tools/lkd-gen` writes new `.lkd` files from a demo, pictures, or a video. No Pioneer clips are included.
- **2026-12-29:** The video player casts: Y › Cast to TV… lists the Chromecasts and TVs with Chromecast built in on the same Wi-Fi, and the video carries on there from where it was. The Thor serves the file (MP4, MKV or WebM; the TV plays its first sound track), its text subtitles as WebVTT and its thumbnail, and keeps serving with the screen off. The player becomes the remote: A, ◀ ▶, ▲ ▼, L1 and R1 work the TV, the next video in the folder follows, Y switches the TV's subtitles or stops casting (carrying on here from the TV's spot), X or Home makes a small remote over the menu, and B stops casting and closes the player.
- **2026-12-30:** Music plays more than the songs on the Thor: videos you liked on TikTok (import the file with your data or share a link, then give each one its title and artist), a Radio of those songs, YouTube (search, playlists and liked videos with your own API key, in YouTube's own player on the top screen or in its apps) and Music Extensions (separate apps, paired on both sides). It all plays in one queue, and the rest works without YouTube and without an extension. The logic comes from the shared [music core](../music-core/), which `build.sh` now needs. Also fixes the bottom screen's Up Next: its rows no longer run into each other, and it no longer comes back empty after an options panel. The speaker symbol shows its sound waves, which were too dark to see.
- **2026-12-31:** Swipe-Up Tabs: a swipe up from the bottom edge of the bottom screen shows Music, Friends and Home over any app and over the lower screen of games with two screens, with "Display over other apps" allowed. Friends is a new list on the bottom screen that also works while a game covers the top screen, and with the Digivice wheel on.
