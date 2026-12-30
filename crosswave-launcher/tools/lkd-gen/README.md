# lkd-gen

Writes a new `.lkd` animation in the Pioneer / Carrozzeria layout that Crosswave's Live Background plays.

The file is 20 bytes (`zLKD`, a version, and the frame count last) followed by a gzip stream. Unzipping that gives a tar archive with one 24-bit BMP: the frames stacked top to bottom, bottom-up in the BMP. Pixels in the file are BGR, which is how a BMP stores color. Classic Pioneer clips are small and mostly 4:1, such as 60 frames of 256×64 or 150 frames of 192×48. Their version is 3, 4 or 5 with the same layout; this tool writes 3. Files made here can be other sizes. At Normal speed Crosswave shows one frame every 60 ms (a still is drawn once), and it will not draw faster than Settings › Performance (30 or 60 FPS). Whatever its size, a clip fills the whole screen: Live Background › Scale either stretches it to the screen's shape or crops it.

Nothing in this folder is a Pioneer or Carrozzeria clip. The layout was documented by [Carozerra](https://github.com/youxufkhan/carozerra) (MIT, Copyright 2026 Yousuf Khan). This generator is Crosswave's own code.

## Command line

From `crosswave-launcher`:

```sh
python3 tools/lkd-gen/lkd_gen.py --demo -o demo.lkd
python3 tools/lkd-gen/lkd_gen.py --images frames/*.png --width 640 --height 360 -o clip.lkd
python3 tools/lkd-gen/lkd_gen.py --video clip.mp4 --frames 48 --width 640 --height 360 --fps 12 -o clip.lkd
```

- `--demo` writes an original moving background (a dark left side and a phosphor scene). No extra packages.
- `--images` reads a sequence in the order given. Needs [Pillow](https://pypi.org/project/pillow/).
- `--video` samples a video. Needs `ffmpeg` on `PATH`. `--fps` is how often frames are taken from the video, not a field stored in the file.

Copy the `.lkd` to `/sdcard/Crosswave/lkd` on the Thor, or pick it in Settings › Theme Settings › Live Background › Import from Storage. An https link can be imported from the same menu. The app does not ship animation files.

A 640×360 loop has the shape of the 1920×1080 top screen, so neither scale stretches or trims it. It can be bright anywhere: the menu brings its own dark plates. For Span both screens, `--width 960 --height 1080` has the shape of the shared 1920×2160 picture.

## Web page

Open `index.html` in a current Chrome, Edge or Firefox. Drop PNG or JPEG frames, or one video, and download an `.lkd`. The page encodes in the browser. Nothing is uploaded. Video and pictures are read locally; the page uses the browser's gzip (`CompressionStream`).

## Where the clips come from

Pioneer head units stored these as `.lkd` files. If you already have some, import those files. Carozerra can play a file you give it in the browser at [carozerra.yousufkhan.uk](https://carozerra.yousufkhan.uk/). This project does not redistribute those clips: Carozerra's MIT license covers its software, not the Pioneer artwork in its sample set.

[Dual Screen Wallpaper Tool](https://github.com/YesItsKira/Dual-Screen-Wallpaper-Tool) (GPL-3.0) is a still-image editor that places one picture across both screens. Its code is not included. Span both screens in Crosswave is the same idea for a moving `.lkd`: top 1920×1080 (display 0) and a centered 1240×1080 band (display 4 on the Thor) of one picture.

[Better Dual Screen Assistant](https://andreyvelsk.github.io/GAFT/project/better-dual-screen-assistant/) is a different app (quick settings and screen modes for the Thor). No files from it are included, and its page does not license that app for reuse.
