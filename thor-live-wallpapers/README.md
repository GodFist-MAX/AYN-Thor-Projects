# Thor live wallpapers

A live wallpaper for the AYN Thor (Android 13, Snapdragon 8 Gen 2, Adreno 740) and a tool that writes `.lkd` files. The top panel is display 0, 1920×1080. The bottom panel is display 4, 1240×1080. Each display gets its own wallpaper engine. A span assignment is one picture shared by both: the top shows the upper 1920×1080 of a 1920×2160 canvas, and the bottom shows a centered 1240-wide window of the lower half.

A wallpaper of any size fills its screen, or both screens in a span. **Scale** in the picker's menu says how, for every wallpaper: **Stretch to fill** shows all of the picture, and **Crop/zoom to fill** keeps its shape and trims the edges. Stretch is the default, also for wallpapers that were assigned before the setting existed. Pictures are sampled nearest-neighbor, so a 256×64 clip keeps its hard pixels.

`.lkd` plays at 16 fps unless you pick another rate (8, 12, 16, 24 or 30). GIF, image sequences and video are capped at 30 or 60. A one-frame still draws once and the GL thread stops. Each engine pauses on `onVisibilityChanged(false)` and when its surface is destroyed. It does not look at window focus, and it does not take touches or scroll offsets.

The app also plays your own wallpapers: a still picture, a sequence of pictures, a GIF, or an MP4/WebM sent to the surface with MediaCodec. They do not have to look like Pioneer clips.

Nothing in this folder is a Pioneer or Carrozzeria animation, an APK, or a signing key. Tests build synthetic frames only.

## Modules

`lkd-core` (`dev.thor.lkd`) is the piece Crosswave can depend on later.

- `LkdDecoder.decode(byte[])` reads an `.lkd` into an `LkdClip`: version, the two unknown header fields, and top-down RGB frames.
- `LkdRenderer` draws a `FrameSource` into a `Surface` on its own thread. `setSource(source, fps)` sets the frames and the cap. `pause()`, `resume()`, `attach()`, `detach()` and `release()` are the controls. `Fit.Crop` is `FIT`, `SPAN_TOP` or `SPAN_BOTTOM`. `setScale()` takes a `Fit.Scale`: `STRETCH`, `CROP`, or `LETTERBOX`, which keeps the whole picture between black bars and is what the renderer does until it is told otherwise.
- `FrameClock` sleeps until the next frame. A still is drawn once.

`app` is the wallpaper and the picker. Imported files stay in the app's private storage. The picker's views are in `ui/`, plain Android views with no extra libraries.

`creator/` is the `.lkd` writer, copied forward from `crosswave-launcher/tools/lkd-gen` and extended. The Crosswave copy is unchanged.

## The picker

The top screen plays the wallpaper under the cursor at full size. The bottom screen has the library, where the wallpapers play in miniature, and the buttons. The Top, Bottom and Span cards show what is on each screen right now and choose where the next wallpaper goes. With one screen, or when the second one goes away, everything shares that screen. If you open the picker from the bottom screen, its preview moves to the top one, unless the top one is off.

| Button | In the library | Trying a wallpaper on | In a menu |
| --- | --- | --- | --- |
| D-pad or stick | Move | Left and right: another wallpaper | Move. Left and right change the scale or a speed |
| A | Put it on the chosen screen | Put it on and go back | Choose |
| B | Back to the library, then leave | Go back without changing anything | Back |
| X | Import | | Close Import |
| Y | Try it on | Put it on and go back | |
| L1 and R1 | Top, Bottom or Span | Top, Bottom or Span | |
| START | Menu: live wallpaper, clear, scale, speeds, delete | | Close the menu |

Trying a wallpaper on shows both screens as they would look with it, without the readouts. By touch, tap a wallpaper to choose it, then tap it again or tap the large preview to try it on. Tap a card to choose a screen.

The previews and the cards are filled the way the screens are. The library shows each wallpaper whole, in its own shape.

Putting a wallpaper on one screen turns Span off, because the span would cover it. The other screen goes back to its own wallpaper.

Each screen has its own activity, `PickerActivity` on top and `DeckActivity` on the bottom, so each can hide its own navigation bar. The top one opens and closes the other. The buttons work whichever screen has the focus, and Home on either screen leaves both.

`Filmstrips` decodes small copies of the library on one background thread, only for the tiles on screen and one row either way. The copy of a video is its first 2.4 seconds, and videos go last because they take longest. `ui/Ticker` moves everything from one timer, at most 12 times a second. It stops when nothing on screen moves and while the picker is in the background.

The colors are in `ui/Oel.java`. Text and icons are drawn on solid plates, never straight on a clip, and need at least 4.5:1 contrast with what is around them. `ReadabilityTest` draws the picker over clips in its own colors and measures that from the pixels.

## Build

Java 17 and Android SDK 34 (build-tools 34). From this directory:

```sh
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :lkd-core:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
python3 creator/test_roundtrip.py
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. The app tests run on Robolectric, which downloads its copy of Android 13 the first time.

## Install on the Thor

Device checks below are not done in this change. After the APK is approved:

```sh
adb -s 62dff1b0 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s 62dff1b0 shell am start -n dev.thor.livewallpaper/.PickerActivity
```

In the app: press X to import an `.lkd` (or a gif, pictures, or a video) from storage or an https link. Choose Top, Bottom or Span with L1 and R1, and press A to put it there. Then choose **SET AS WALLPAPER** at the top right, or **Set as live wallpaper** in the menu. The system sheet has to be confirmed on the device. After that the button says LIVE.

```sh
adb -s 62dff1b0 logcat -s ThorWallpaper:I LkdCore:I
adb -s 62dff1b0 shell dumpsys wallpaper
adb -s 62dff1b0 shell dumpsys display
```

`dumpsys display` should show display 0 at 1920×1080 and display 4 at 1240×1080. `dumpsys wallpaper` should list this service. Logcat should contain `wallpaper engine created for display 0` and `display 4 engine is up`.

If Android never starts an engine for the bottom panel, about fifteen seconds after the first engine the log contains:

```
No wallpaper engine for display 4 (bottom screen, 1240x1080). Android did not create one, so the bottom screen will not show this wallpaper. Manual check: adb logcat -s ThorWallpaper ; adb shell dumpsys wallpaper ; adb shell dumpsys display
```

The picker shows the same gap: the Bottom card says "not started yet" and the menu says why. `android:supportsMultipleDisplays="true"` is set. Whether AYN actually creates the second engine has to be confirmed on the device.

Still to check on the Thor, with a charger and a short clip so the run is easy to see:

- The picker shows its preview on the top panel and the library on the bottom one. The buttons work after a touch on either panel, no navigation bar covers the bottom row, and Home closes both. After sleep and wake, the picker is still on both.
- Both panels draw. Display 0 shows its assignment, display 4 shows its own, and span puts one picture across the hinge with the bottom part centered.
- A wide 256×64 clip leaves no black bars on either panel, or in a span, with either choice under Scale in the menu. A still changes as well. Logcat names the scale at the end of each `play` line.
- Opening another app, or turning the screen off, logs `visible=false` for that display and the GPU work stops. Coming back logs `visible=true` and playback continues. Do not use window focus as the signal.
- A one-frame still logs a single draw and then goes quiet. An `.lkd` at 16 fps draws about 16 times a second, not 60. Note frame time and whether the Adreno stays busy in `adb shell dumpsys gfxinfo dev.thor.livewallpaper` and the battery screen.
- A theme video inside Crosswave is a separate layer. If both are set to the same clip, turn Crosswave's Live Background off so the picture is not drawn twice.

## Switching Crosswave onto lkd-core later

Do this in its own change, coordinated with the Digivice wheel work. This folder does not edit `crosswave-launcher/`.

Crosswave's `build.sh` compiles every `.java` it is pointed at, against `android.jar`. Add `thor-live-wallpapers/lkd-core/src/main/java` to that compile once the wheel branch has landed, and replace the private types:

- `LkdFile.decode` becomes `LkdDecoder.decode`. The clip is top-down RGB. Crosswave's current decoder copies BMP bytes straight through, so real Pioneer clips have red and blue swapped on the GPU. After the switch they will not.
- Replace `LkdLayer`'s `GLSurfaceView` painter with an `LkdRenderer` on the surface behind the WebView. Call `pause()` from the same places `LkdDirector` already sleeps (app in front, screen off), and `detach()` when the activity surface is gone.
- Use `Fit.Crop.FIT` for one screen and `SPAN_TOP` / `SPAN_BOTTOM` for span. Crosswave's Scale setting maps onto `setScale(Fit.Scale.STRETCH)` and `setScale(Fit.Scale.CROP)`. Without it the renderer letterboxes. Nearest-neighbor, 16 fps, and stills that stop are already in the renderer.
- Keep Crosswave's own picker, `/sdcard/Crosswave/lkd`, and the page that clears the theme wallpaper. Point those at the shared decoder rather than reimplementing it.
- Leave the Crosswave `tools/lkd-gen` in place until that change. New files should be written with `thor-live-wallpapers/creator/lkd_gen.py`, which stores BGR. The old generator writes RGB into the BMP, so the browser preview (which swaps channels) and a correct player disagree with it.

## Format and licenses

20-byte header: `zLKD`, then little-endian uint32 version, unknown, category, and frame count. From byte 20: gzip, then a tar whose first member is one uncompressed 24-bit BMP. Rows are bottom-up BGR, padded to 4 bytes. Frames are stacked top to bottom. Frame height is the BMP height divided by the frame count. Versions 3, 4 and 5 are accepted. The decoder rejects a bad magic, a bad version, a non-positive or oversized frame count, a short gzip, a tar member that overruns the archive, a compressed or non-24-bit BMP, a size that does not divide into frames, and a pixel buffer that runs past the file.

Carozerra (MIT, Copyright 2026 Yousuf Khan) documented that layout. The notice is in `NOTICE`. This code does not copy Carozerra. Dual-Screen-Wallpaper-Tool (GPL-3.0) is the source of the two-screen span idea only. Better Dual Screen Assistant is proprietary and is not used. The wallpaper is a `WallpaperService`, not an overlay.
