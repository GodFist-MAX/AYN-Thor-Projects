# Coronamon

Coronamon, the fire Digimon, lives on the Thor's screens as an overlay and looks after the apps made for it with Grok Build.

Package: `dev.grokbuild.coronamon`

## What he does

- **Lives on both screens:** he's drawn in code, with no sprites. He walks, hops between screens, sleeps at night (23:00–07:00), and reacts to taps, petting, dragging and flinging.
- **Stays out of the way:** for games, emulators and videos he hops to the other screen. When both screens are busy, he becomes a see-through ghost at the edge that doesn't block touches.
- **Talks out loud:** double-tap him (or press Talk out loud in the Den's Talk tab) and he listens with xAI's speech-to-text, answers in character with his Grok brain, and talks back with xAI's text-to-speech, his mouth moving with the words. He keeps listening a few seconds in case you answer. Tap him when you've finished talking, or to hush him. Voice, speed and follow-up listening are in Settings, and his voice counts toward the brain's daily limit.
- **Waits in his room when the screens dim:** when nobody's touched the Thor for a while, he goes to his room on the bottom screen, and comes back out when you're back. The touch that wakes the screens doesn't press anything in the room except him, so you can double-tap him there to talk.
- **Keeps a registry:** every app built with Grok Build or installed over adb, with versions and history.
- **Installs and updates apps:** as their installer of record, through Shizuku. He keeps the last three APKs of each in `/sdcard/Coronamon/apks/`, and checks GitHub releases every 12 hours.
- **Watches for crashes and ANRs:** he saves reports to `/sdcard/Coronamon/reports/<package>/`.
- **Keeps a bug log:** crashes, freezes and native crashes of the apps built with Grok Build (and of other apps while they're on screen), plus problems those apps report themselves, such as script errors, renderer crashes and launches that fail. A repeat counts against the same bug. A bug marked fixed that shows up again in the fixed version or later reopens.
- **Report a problem:** from the Den or his notification. He takes screenshots of both screens and the logs of the apps on them; you pick the app, what went wrong, and whether it may go to GitHub.
- **The Den:** an in-app page with the registry, history, crash reports, the bug log and settings.
- **Reacts to builds and installs** run through the `coro` command-line tool on the Mac.
- **Speech:** his lines are in `app/assets/lines.json`. Add your own in `/sdcard/Coronamon/lines.json`.

## coro (the Mac side)

`coro` is a Python 3 script (standard library only) that talks to the app over adb. It uses `~/platform-tools/adb`, or the path in the `ADB` environment variable.

```text
coro status                          what he's doing, permissions, screens
coro install APK [--label L] [--project DIR] [--notes N] [--fixes BUGS] [--no-publish]
                                     install or update an app with Coronamon as its installer,
                                     then publish the update here (see below)
coro wrap LABEL -- CMD...            run a build while he bakes; reports success or failure
coro register PKG [--github OWNER/REPO] [--update-mode ask|auto|notify|off] [--avoid yes|no]
coro registry | history [N] | reports [PKG] | check [PKG] | update PKG
coro say TEXT | act MOVE | moves | hide [SECS] | show | summon top|bottom | den
coro shot [top|bottom|both] [--hide]
coro voice [status] | listen | stop | say TEXT | hear WAV [--reply] | voices | use VOICE
                                     talk out loud with him, or test his voice from the Mac
coro setup                           grant permissions, start Shizuku, wake him
```

Run `coro --help` for everything.

## Bugs, GitHub and Grok Build

`corolink.py`, loaded by `coro`, connects the bug log to this repository and to Grok Build.

- **To Grok Build:** while the Thor is plugged into the Mac, a watcher (`coro watch`) pulls new bugs into `~/thor-coronamon/bugs/`. The Grok Build hook shows a summary when a session starts and gives the model the details once, after its next tool call. `coro grok-hook install` writes the hook to `~/.grok/hooks/coronamon.json`.
- **To GitHub issues:** each new bug in an app built here opens an issue, labeled `from-thor`, the kind of bug and the project. Repeats, regressions and fixes add comments. A fix closes the issue, and the issue reopens if the bug comes back. The issue holds the crash's signature and a short excerpt, with paths, accounts, addresses, tokens and the device serial removed. Screenshots and full logs stay on the Mac. A problem you report yourself goes to GitHub only if you choose that.
- **Updates:** `coro install APK --notes "..."` commits the project's changed files here as "Update <app> to <version>", listing the files and adding "Fixes #N" for the bugs it fixes (`--fixes`). It adds a line to the project's History and pushes. Without internet, the commit waits and is pushed later.

```text
coro sync [--dry-run] [--no-github]  pull new bugs, open or update issues, push waiting commits
coro bugs [--all] | coro bug ID [fixed [VERSION] | open | ignore | forget]
coro bug-report PKG "TEXT" [--category C] [--github]
coro publish PROJECT|--all [--notes N] [--version V] [--fixes BUGS] [--dry-run]
coro github status|on|off|push       coro watch [--status|--stop]
coro grok-hook install
```

`github.json` maps each project's source files to its folder in this repository and sets which bugs become issues. `coro github off` stops all posting and pushing; bugs still go to Grok Build.

Apps report their own problems through the provider `content://dev.grokbuild.coronamon.bugs` (method `report`, with `kind`, `title` and `detail` extras). Only apps in his registry that were built with Grok Build can use it. The title may be posted publicly; the detail only goes to Grok Build.

## Build

1. Run `libs/fetch_shizuku.sh` once. It downloads the Shizuku API 13.1.5 libraries (Apache-2.0) from Maven Central into `libs/shizuku/`.
2. Run `./build.sh` to build `build/Coronamon.apk` without Gradle.

It uses CrossBar's JDK and `android.jar` from `~/xmb-launcher/tools` (see [CrossBar's README](../crossbar-launcher/README.md#build)), and Android build-tools 37 at `~/thor-naruto/tools/android-37.0`. The first build creates a signing key in `keys/`.

## Install and set up

```sh
coro install build/Coronamon.apk --label Coronamon
coro setup
```

`coro setup` grants these over adb:
- the overlay, all-files, usage-stats and install permissions
- log and dumpsys access, notifications, and the microphone (for talking out loud)

Silent installs and updates on the device also need [Shizuku](https://github.com/RikkaApps/Shizuku). Grant it from the Den's settings.

## Other tools

- `preview/preview.sh` renders his art and animations on the Mac with Java AWT: sprite sheets, single moves, the app icon, and how far each move reaches.
- `test/crashtest/build.sh` builds a throwaway app that crashes on command, for testing installs and crash reports.

## Credits

Coronamon is a Digimon (© Bandai, Toei Animation). This is a fan project. Speech lines tagged `ts` quote Digimon Story: Time Stranger; the other lines are original.

## History

- **2026-11-12:** First version: the overlay on both screens, the app registry, installs and updates, crash reports, GitHub update checks, the Den, and the `coro` tool.
- **2026-11-12:** Art redesigned twice the same evening to look like his Digimon Story: Time Stranger model. The head and mane were traced from the in-game silhouette, with a new face and bigger fists.
- **2026-11-12:** Silent installs and updates through Shizuku.
- **2026-11-13:** Bug log: crashes, freezes and the problems apps report themselves, plus Report a problem with screenshots and logs. When the Thor is plugged into the Mac, new bugs go to Grok Build and to GitHub issues here, and coro install publishes each update to this repository.
- **2026-11-15:** Coronamon now checks in with Grok Build every time the Thor is plugged into the Mac. He logs whether Grok Build is open, signed in and online, runs his update check, and hands new bugs in Grok-made apps (and your own reports) to an automatic Grok Build run that fixes them, tests them on the Thor and publishes the fix here with its changelog. Runs wait while you're using Grok Build or while a game or video is on screen, and pause if the Mac goes offline. His Activity tab shows each run as it starts and finishes, with a notification when it's done. Updates to apps you didn't make still wait for you to tap Update, as his settings say. Update and crash notifications now go away by themselves once the app is updated or the bug is fixed, and each app keeps its own Update button. On the Mac, a login agent keeps the watcher running, and coro autofix shows, holds or stops the runs.
- **2026-11-16:** Adds a Grok Build page to the Den with buttons to check status, pause or resume automatic runs, turn them off or on, stop the current run, stop the Mac's watcher, and run diagnostics (Thor and Mac checks, saved in Coronamon/diagnostics). Adds coro diagnostics. A run stopped on purpose is no longer reported as a failure.
- **2026-11-16:** Fixed updates installed on the Thor itself (the Update button and automatic updates): they always failed, because Android won't let the package manager read the shared storage where Coronamon saves downloads, and the log showed an unrelated SELinux line instead of the real error. He now hands the APK to the package manager directly, and a failed install shows the actual reason. On the Mac, a Coronamon command that gets no answer now says what the Thor printed instead of just 'no reply', and the update check that runs when the Thor is plugged in tries again in 5 minutes (up to 3 times) if it fails. Verified by installing the Eden Duo 1.4.0 and Persona 5 Royal 0.5.13 updates that had failed.
- **2026-11-18:** Grok brain: Coronamon can now think with xAI's Grok. Chat with him in the Den's new Talk tab (or coro brain ask from the Mac). He looks up the Thor's battery, screens, apps, bugs, updates and diagnostics, and asks before opening an app, installing an update or saving a bug report. Every day Grok writes a fresh batch of lines in his voice that mix in with his built-in ones. The API key is stored encrypted on the Thor (Android Keystore) and only ever sent to xAI. Settings has a daily spending limit (default $1) and a Smartest/Fastest model choice, and diagnostics show the brain's state.
- **2026-11-22:** Coronamon has a home. While you watch or play something on the top screen he goes home, and his room fills the bottom screen: a bed, a desk with his computer and gaming chair, a bean bag, and a TV that replays what you watched lately in CrossBar and AniDeck (muted, and never past where you stopped). Tap his furniture and he'll use it; tap the TV to skip or watch on top. When a game or emulator uses the bottom screen too, he still goes home but leaves a draggable house button there instead. It opens his messages about updates, crashes and anything he needs from you, plus a button to open his home. Going home is the new default for games and videos (Settings, Games & videos). New coro commands: home, messages and tv.
- **2026-11-25:** Coronamon has a new personality and can talk out loud. His Grok brain follows his new character sheet: pure-hearted, justice-minded, optimistic and full of guts, with short, fired-up replies, and his fresh lines were rewritten to match. Double-tap him, or press Talk out loud in the Den's Talk tab, and he listens with xAI's speech-to-text, answers in character and talks back with xAI's text-to-speech (voice Kepler by default), then listens a few more seconds for your answer. When the screens dim he goes to his room on the bottom screen, and comes back out when you touch the Thor. Settings adds voice chat, his voice, voice speed, follow-up listening and what he does when the screens dim. New coro command: voice.
- **2026-11-30:** The Update button can have the Mac rebuild an app (registry update mode "mac"): the Mac downloads the release, checks its SHA-256, rebuilds it with the project's update.sh and installs it. Without the Mac plugged in, he says so.
- **2026-11-30:** Publishes the new Crosswave launcher: github.json maps it to crosswave-launcher/, files its Thor bugs as GitHub issues, and checks published files for its signing key's password.
- **2026-11-30:** Publishes the rebuilt Crosswave launcher: github.json now maps its CrossBar-based files (dev tools, wallpaper and FFmpeg build scripts) to crosswave-launcher/.
- **2026-12-01:** Claude Opus brain. While the Thor is plugged into the Mac, Coronamon thinks with Claude Opus 5.5 through the Mac's signed-in Grok Build: relay.py runs in coro's watcher, adb reverse carries ACP to grok agent stdio in brain/ (files and shell denied there), and his own tools reach it through a local MCP server. Other Grok Build tool requests become Allow buttons in his chat. In Termux, grok (grok-mac) shows the Mac's full Grok Build on the Thor's screen, and Den Settings gets Open Grok Build and a Claude thinking level. Grok Build in Termux's Debian works too once it's signed in.
- **2026-12-09:** While the Thor is plugged into the Mac, the Mac's Desktop, Documents, Downloads, Movies, Music and Pictures show up as Mac in Android's Files app and every app's file picker (a document provider served over the USB cable by the watcher's new macfiles.py, with the relay's token). Files open straight from the Mac, copy either way, and anything deleted from the Thor goes to the Mac's Trash. On each plug-in he also asks the Mac to open the Thor's storage in Finder, and shows a quiet notification with Browse the Mac and Open in Finder. Settings has switches for both (Mac files, Thor in Finder); the Grok Build page has the same two buttons. Apps can now update by themselves (an Auto-update chip on their card, or coro register --auto-update yes): he waits until the app isn't running, and for an app the Mac rebuilds, until the Thor is plugged in; each version gets three tries. coro macfiles tests the Mac's folders the way the Files app uses them.
- **2026-12-14:** Mac rebuilds now look up the newest GitHub release themselves instead of using the link Coronamon stored when it found the update. Some developers delete old releases, so a link stored while the Thor was away from the Mac could be dead. If the newest release is already installed, the Mac asks the Thor to re-check so the stale update goes away; if GitHub can't be reached, the stored link is used as before.
- **2026-12-14:** Apps listed in a private file on the Mac (github-private.json, never published) stay out of this repo: coro won't publish a change, file name or note that mentions them, their bugs never become public issues, and their signing-key passwords join the secret scan.
