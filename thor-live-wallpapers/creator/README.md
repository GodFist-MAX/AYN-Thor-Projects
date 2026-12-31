# .lkd creator

Builds a new `.lkd` file in the Pioneer / Carrozzeria layout the Thor wallpaper plays. This folder started from `crosswave-launcher/tools/lkd-gen` and leaves that copy untouched. Two things changed here: the BMP stores real BGR (a 24-bit BMP is blue, green, red), and the header version can be 3, 4 or 5. Frame size and frame count are whatever you pass, including a one-frame still.

The layout was documented by [Carozerra](https://github.com/youxufkhan/carozerra) (MIT, Copyright 2026 Yousuf Khan). This generator does not copy that project. See `../NOTICE`. No Pioneer or Carrozzeria clip is written by the tests or the demo.

The file has no timing field. The wallpaper plays it at 16 fps unless you pick another rate. `--fps` only samples a source video.

```sh
python3 creator/lkd_gen.py --demo -o demo.lkd
python3 creator/lkd_gen.py --demo --frames 1 --width 256 --height 48 --version 4 -o still.lkd
python3 creator/lkd_gen.py --images frames/*.png --width 640 --height 360 --version 5 -o clip.lkd
python3 creator/lkd_gen.py --video clip.mp4 --frames 48 --width 640 --height 360 --fps 12 -o clip.lkd
python3 creator/test_roundtrip.py
```

`--demo` needs only Python. `--images` needs Pillow. `--video` needs ffmpeg. `write_lkd` decodes the file it just wrote and checks every pixel.

`index.html` does the same encode in a current browser. Pictures and video stay on the machine. The page checks the BMP pixels before it downloads the file.

The wallpaper's decoder accepts versions 3, 4 and 5, up to 512 frames, and a frame up to 1920 pixels on a side, within 12 million pixels. A file outside that is rejected at import.
