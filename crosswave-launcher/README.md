# Crosswave

Crosswave is a home launcher for the AYN Thor. It is built on the Crosswave theme for the [Cocoon](https://cocoon-shell.com/) frontend: glass orbs on a cyan wave. The top screen keeps Cocoon's Crosswave look (round icons over the wallpaper, an animated selection ring and a dock), arranged in rows you control. The bottom screen shows the selection the way Cocoon does: the folder's orb on the wave, the app's icon, or the game's art and logo.

Package: `dev.crosswave.launcher`

## Features

- **Rows:** Game, Apps, Network and Media to start with. New apps land in the row their kind belongs to, and you can move any app, folder or game to another row, add apps to a row from a picker, reorder a row, sort it (My Order, Recently Used, Name, Most Played), rename it, change its orb, hide it, or add rows of your own.
- **Same selection by every input:** the d-pad, left stick, touch and swipes all move the same ring.
  - On the top screen, tap an icon to select it and tap it again to open it (or turn on Open With One Tap).
  - Swipe a row and the icons slide under the ring, selecting each one as it passes, as if you held the d-pad.
  - Swipe up or down to change rows, and long-press for an icon's options.
  - On the bottom screen, swipe to step through the icons above, and tap the card or Open to open the selection.
- **Bottom screen:** Cocoon's hero view, with a name card, a status pill (notifications, Wi-Fi, battery, time), Open and Options buttons, play time, an app's latest notifications, and the newest social messages under the Network row. While a game or app is open on the top screen it shows what's running, with Return to Crosswave and the quick menu.
- **Quick menu (R1, or tap the status pill):**
  - switches: Wi-Fi, Bluetooth, Quiet (Do Not Disturb), Lights (the stick lights), Music (the theme's music), Screens (one or two) and Settings
  - brightness and volume sliders, and what's playing, with its controls
  - notifications, with their buttons; dismiss one with Y, a swipe or ✕
  - Wi-Fi and Bluetooth switch through [Shizuku](https://github.com/RikkaApps/Shizuku) when it has said yes to Crosswave; without it they open Android's own panel.
- **Notifications:** each app can be turned off (Settings › Notifications, or the Network row's Notification Controls, which list social apps such as X, YouTube, Discord and Twitch). Allowed apps get badges on their icons and pop-up banners on the bottom screen.
- **Themes:** the built-in Crosswave, every theme Cocoon has downloaded (`/sdcard/Cocoon/themes`, with the sound, music and platform-art packs they use), and your own in `/sdcard/Crosswave/themes`, in Cocoon's format. A theme sets:
  - the wallpapers for both screens (pictures or videos)
  - the colors, icon shape and highlight
  - the system orbs: folder and platform art where the theme has it; otherwise Crosswave's symbols drawn on the theme's empty orb (lifted from a Crosswave-style theme's own icons, or drawn in its colors)
  - its interface sounds and background music
- **Themed App Icons (option):** apps that ship an Android 13 monochrome icon, and a list of supported apps (emulators, browsers, Settings, Files and others), get the theme's glass orbs.
- **Stick lights:** the joystick rings take the theme's colors (Theme Colors), follow the artwork of what's playing (Match Media), or keep your own Thor colors. Your light brightness and per-stick switches are kept, and Crosswave only sets the lights while it's the home app.
- **Single-screen mode:** the details, status and quick menu move to the top screen, and the bottom screen goes back to Android's own launcher.
- **From Cocoon:**
  - platform folders built from `/sdcard/Roms/<system>`, with Cocoon's downloaded art and gamelist descriptions
  - Play Log: playtime and launches for every app and game
  - Screenshots, grouped by the game they were taken in
  - a Start menu, the All Apps list with an A–Z index, search, the dock, theme sounds and music
- **Launcher basics:** app info, uninstall, rename, hide, pin to the dock, open on the bottom screen, close a background app, and app shortcuts once Crosswave is the default home.
- **Problem reports:** when [Coronamon](../coronamon/README.md) is installed, script errors, renderer crashes and launches that fail go to his bug log.

## Controls

| Button | Home | All Apps, folders and other lists |
|---|---|---|
| D-pad, left stick | Move | Move |
| A | Open | Choose |
| B | Back to the row's first icon | Back |
| Y | Options | Options |
| X | Search | |
| Start | Start menu | |
| R1 | Quick menu | Quick menu |
| L1 | The row's own orb | Previous letter (or page) |
| L2 / R2 | First / last row | Previous / next letter (or page) |

## Requirements

- AYN Thor on firmware 1.0.0.377 (Android 13). Other devices aren't tested.
- A Mac with [adb](https://developer.android.com/tools/releases/platform-tools).

## Build

`./build.sh` builds `build/Crosswave.apk` without Gradle: aapt2, then javac, d8, zipalign and apksigner. It expects:

- a JDK 17 or newer, in `JAVA_HOME_17` (default `~/xmb-launcher/tools/jdk/Contents/Home`, CrossBar's)
- `android.jar` from Android SDK platform 35, in `ANDROID_JAR` (default CrossBar's `tools/android-35/android.jar`)
- Android build-tools with aapt2, d8, zipalign and apksigner, in `BUILD_TOOLS` (default `~/thor-naruto/tools/android-37.0`)
- the Shizuku API 13.1.5 client (Apache-2.0); `libs/fetch_shizuku.sh` downloads it from Maven Central and checks its checksums, and the build runs it when the jars are missing

The first build creates a signing key in `keys/`. Keep it private and backed up; builds signed with another key can't update an installed copy.

## Install

```sh
adb install -r build/Crosswave.apk
P=dev.crosswave.launcher
adb shell appops set $P MANAGE_EXTERNAL_STORAGE allow     # themes and ROM folders
adb shell pm grant $P android.permission.READ_MEDIA_IMAGES # screenshots
adb shell appops set $P GET_USAGE_STATS allow             # play time, Recently Used
adb shell appops set $P WRITE_SETTINGS allow              # the brightness slider
adb shell cmd notification allow_listener $P/$P.NotifListener
adb shell cmd package set-home-activity $P/.MainActivity
```

Crosswave also asks for photo access when it first opens, and its Settings › System and Settings › Notifications turn on the rest. To try it without making it the home app, open Crosswave from the app list; Home then still goes to the current launcher.

The first time you press Wi-Fi or Bluetooth in the quick menu, Shizuku asks whether Crosswave may use it.

## Making themes

A theme is a folder with a `theme.json`, in Cocoon's format (`wallpapers/`, `folder_art/`, `icons/`, `smart_folders/`, `icon_overlays/`, `sounds/`, `music/`). Crosswave also reads:

- `orb.png`: a 512 px glass orb with no symbol, which Crosswave draws its symbols on
- `"lights": ["#RRGGBB", "#RRGGBB"]` in `theme.json`: the left and right stick colors (default: the accent gradient)

## Development

- `dev/preview.py` serves both pages with made-up data, so the UI can be worked on in a desktop browser.
- `dev/shoot.py top|bottom OUT.png [key:NAME | tap:X,Y | drag:… | eval:JS ...]` drives the preview in headless Chrome, with stand-ins for the Android side, and saves a screenshot.
- `tools/make_glyphs.py THEME_DIR` draws Crosswave's symbols and lifts the empty orb from the Crosswave theme's icons.
- `tools/import_theme.py SRC_DIR ID` copies a Cocoon theme into the built-in themes in smaller formats.
- `tools/make_icon.py` draws the app icon.

## Credits

- The Crosswave theme (glass icons, wave wallpapers, interface sounds and music) is original, first made for Cocoon.
- [Poppins](https://github.com/itfoundry/Poppins) by the Poppins Project Authors, under the SIL Open Font License (`app/assets/www/fonts/OFL.txt`), the font Cocoon uses.
- Platform launch rules, the ROM scanner and the stick light driver come from [CrossBar](../crossbar-launcher/).

## History

- **2026-11-30:** First version: Cocoon's Crosswave theme as a home launcher for both screens. The top screen keeps Crosswave's orbs, selection ring and dock, in Game, Apps, Network and Media rows that you can add apps to, move apps between, sort and rename; taps and swipes select exactly like the d-pad and stick. The bottom screen shows Crosswave's hero view and what's running, and R1 opens a quick menu there with Wi-Fi, Bluetooth, Quiet, stick lights, brightness, volume, media controls and notifications. Themes (the built-in Crosswave, Cocoon's downloaded themes and your own) set the wallpapers, the system orbs, optional themed app icons and the stick light colors. Also: notification controls for social apps like X and YouTube, a single-screen mode, and Cocoon's platform folders, Play Log, Screenshots, Start menu and A–Z app list.
