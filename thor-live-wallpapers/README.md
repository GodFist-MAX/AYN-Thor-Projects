# Thor live wallpapers

A live wallpaper for the AYN Thor (Android 13, Snapdragon 8 Gen 2, Adreno 740) and a tool that writes `.lkd` files. The top panel is display 0, 1920×1080. The bottom panel is display 4, 1240×1080. Each display gets its own wallpaper engine. A span assignment is one picture shared by both: the top shows the upper 1920×1080 of a 1920×2160 canvas, and the bottom shows a centered 1240-wide window of the lower half. The frame is letterboxed with nearest-neighbor sampling, so a wide 256×64 clip stays whole.

`.lkd` plays at 16 fps unless you pick another rate (8, 12, 16, 24 or 30). GIF, image sequences and video are capped at 30 or 60. A one-frame still draws once and the GL thread stops. Each engine pauses on `onVisibilityChanged(false)` and when its surface is destroyed. It does not look at window focus, and it does not take touches or scroll offsets.

The app also plays your own wallpapers: a still picture, a sequence of pictures, a GIF, or an MP4/WebM sent to the surface with MediaCodec. They do not have to look like Pioneer clips.

Nothing in this folder is a Pioneer or Carrozzeria animation, an APK, or a signing key. Tests build synthetic frames only.

## Modules

`lkd-core` (`dev.thor.lkd`) is the piece Crosswave can depend on later.

- `LkdDecoder.decode(byte[])` reads an `.lkd` into an `LkdClip`: version, the two unknown header fields, and top-down RGB frames.
- `LkdRenderer` draws a `FrameSource` into a `Surface` on its own thread. `setSource(source, fps)` sets the frames and the cap. `pause()`, `resume()`, `attach()`, `detach()` and `release()` are the controls. `Fit.Crop` is `FIT`, `SPAN_TOP` or `SPAN_BOTTOM`.
- `FrameClock` sleeps until the next frame. A still is drawn once.

`app` is the wallpaper and the picker. Imported files stay in the app's private storage.

`creator/` is the `.lkd` writer, copied forward from `crosswave-launcher/tools/lkd-gen` and extended. The Crosswave copy is unchanged.

## Build

Java 17 and Android SDK 34 (build-tools 34). From this directory:

```sh
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :lkd-core:testDebugUnitTest :app:assembleDebug
python3 creator/test_roundtrip.py
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`.

## Install on the Thor

Device checks below are not done in this change. After the APK is approved:

```sh
adb -s 62dff1b0 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s 62dff1b0 shell am start -n dev.thor.livewallpaper/.PickerActivity
```

In the app: import an `.lkd` (or a gif, pictures, or a video) from storage or an https link, assign it to display 0, display 4, or span, then **Set as live wallpaper**. The system sheet has to be confirmed on the device.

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

The picker shows the same gap. `android:supportsMultipleDisplays="true"` is set. Whether AYN actually creates the second engine has to be confirmed on the device.

Still to check on the Thor, with a charger and a short clip so the run is easy to see:

- Both panels draw. Display 0 shows its assignment, display 4 shows its own, and span puts one picture across the hinge with the bottom band centered.
- Opening another app, or turning the screen off, logs `visible=false` for that display and the GPU work stops. Coming back logs `visible=true` and playback continues. Do not use window focus as the signal.
- A one-frame still logs a single draw and then goes quiet. An `.lkd` at 16 fps draws about 16 times a second, not 60. Note frame time and whether the Adreno stays busy in `adb shell dumpsys gfxinfo dev.thor.livewallpaper` and the battery screen.
- A theme video inside Crosswave is a separate layer. If both are set to the same clip, turn Crosswave's Live Background off so the picture is not drawn twice.

## Switching Crosswave onto lkd-core later

Do this in its own change, coordinated with the Digivice wheel work. This folder does not edit `crosswave-launcher/`.

Crosswave's `build.sh` compiles every `.java` it is pointed at, against `android.jar`. Add `thor-live-wallpapers/lkd-core/src/main/java` to that compile once the wheel branch has landed, and replace the private types:

- `LkdFile.decode` becomes `LkdDecoder.decode`. The clip is top-down RGB. Crosswave's current decoder copies BMP bytes straight through, so real Pioneer clips have red and blue swapped on the GPU. After the switch they will not.
- Replace `LkdLayer`'s `GLSurfaceView` painter with an `LkdRenderer` on the surface behind the WebView. Call `pause()` from the same places `LkdDirector` already sleeps (app in front, screen off), and `detach()` when the activity surface is gone.
- Use `Fit.Crop.FIT` for one screen and `SPAN_TOP` / `SPAN_BOTTOM` for span. Letterbox, nearest-neighbor, 16 fps, and stills that stop are already in the renderer.
- Keep Crosswave's own picker, `/sdcard/Crosswave/lkd`, and the page that clears the theme wallpaper. Point those at the shared decoder rather than reimplementing it.
- Leave the Crosswave `tools/lkd-gen` in place until that change. New files should be written with `thor-live-wallpapers/creator/lkd_gen.py`, which stores BGR. The old generator writes RGB into the BMP, so the browser preview (which swaps channels) and a correct player disagree with it.

## Format and licenses

20-byte header: `zLKD`, then little-endian uint32 version, unknown, category, and frame count. From byte 20: gzip, then a tar whose first member is one uncompressed 24-bit BMP. Rows are bottom-up BGR, padded to 4 bytes. Frames are stacked top to bottom. Frame height is the BMP height divided by the frame count. Versions 3, 4 and 5 are accepted. The decoder rejects a bad magic, a bad version, a non-positive or oversized frame count, a short gzip, a tar member that overruns the archive, a compressed or non-24-bit BMP, a size that does not divide into frames, and a pixel buffer that runs past the file.

Carozerra (MIT, Copyright 2026 Yousuf Khan) documented that layout. The notice is in `NOTICE`. This code does not copy Carozerra. Dual-Screen-Wallpaper-Tool (GPL-3.0) is the source of the two-screen span idea only. Better Dual Screen Assistant is proprietary and is not used. The wallpaper is a `WallpaperService`, not an overlay.
