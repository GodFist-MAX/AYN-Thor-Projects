#!/usr/bin/env python3
"""Write Pioneer-style .lkd animations from pictures, a video, or a built-in demo.

The container is the one Carozerra documented for old Carrozzeria / Pioneer clips
(MIT, Copyright 2026 Yousuf Khan): 20 bytes, then gzip of a tar holding one
uncompressed 24-bit BMP. Frames are stacked top to bottom. Rows are bottom-up
BGR, padded to 4 bytes. There is no timing field. Versions 3, 4 and 5 share that
layout. This file started from crosswave-launcher/tools/lkd-gen and does not copy
Carozerra. The BMP here stores real BGR, so a correct player and this decoder agree.

    python3 lkd_gen.py --demo -o demo.lkd
    python3 lkd_gen.py --demo --frames 1 --width 256 --height 48 -o still.lkd
    python3 lkd_gen.py --images frame_000.png frame_001.png --version 4 -o clip.lkd
    python3 lkd_gen.py --video clip.mp4 --frames 48 --width 640 --height 360 -o clip.lkd

The wallpaper plays a finished file at 16 fps unless the picker says otherwise.
--fps only decides how a source video is sampled. Nothing in this folder is a
Pioneer or Carrozzeria clip.
"""
import argparse
import glob
import gzip
import struct
import subprocess
import sys

MAGIC = b"zLKD"
VERSIONS = (3, 4, 5)
MAX_EDGE = 4096
MAX_FRAMES = 2000


def _bmp24(width, height, rgb):
    """Bottom-up 24-bit BMP. rgb is top-down RGB, 3 bytes per pixel, no padding."""
    stride = (width * 3 + 3) & ~3
    pixels = stride * height
    header = 54
    out = bytearray(header + pixels)
    out[0:2] = b"BM"
    struct.pack_into("<IHHIIII", out, 2, header + pixels, 0, 0, header, 40, width, height)
    struct.pack_into("<HHIIiiII", out, 26, 1, 24, 0, pixels, 2835, 2835, 0, 0)
    for y in range(height):
        src = (height - 1 - y) * width * 3
        dst = header + y * stride
        for x in range(width):
            o = src + x * 3
            d = dst + x * 3
            out[d] = rgb[o + 2]
            out[d + 1] = rgb[o + 1]
            out[d + 2] = rgb[o]
    return bytes(out)


def _tar_member(name, data):
    """One ustar member plus the two empty blocks that end an archive."""
    header = bytearray(512)
    raw = name.encode("ascii", "replace")[:100]
    header[0:len(raw)] = raw
    header[100:108] = b"0000644\0"
    header[108:116] = b"0000000\0"
    header[116:124] = b"0000000\0"
    size = format(len(data), "o").rjust(11, "0") + "\0"
    header[124:136] = size.encode("ascii")
    header[136:148] = b"00000000000\0"
    header[148:156] = b"        "
    header[156] = ord("0")
    header[257:263] = b"ustar\0"
    header[263:265] = b"00"
    checksum = sum(header) & 0o777777
    header[148:156] = (format(checksum, "o").rjust(6, "0") + "\0 ").encode("ascii")
    pad = (512 - (len(data) % 512)) % 512
    return bytes(header) + data + (b"\0" * pad) + (b"\0" * 1024)


def pack(frames, version=3, unknown=1, category=7):
    """frames: list of (width, height, rgb bytes), all the same size. Returns .lkd bytes."""
    if version not in VERSIONS:
        raise ValueError("version must be 3, 4 or 5")
    if not frames:
        raise ValueError("no frames")
    if len(frames) > MAX_FRAMES:
        raise ValueError("too many frames")
    width, height = frames[0][0], frames[0][1]
    if width < 1 or height < 1 or width > MAX_EDGE or height > MAX_EDGE:
        raise ValueError("frame is %dx%d" % (width, height))
    chunks = []
    for i, (w, h, rgb) in enumerate(frames):
        if w != width or h != height or len(rgb) != w * h * 3:
            raise ValueError("frame %d is %dx%d, expected %dx%d" % (i, w, h, width, height))
        chunks.append(rgb)
    strip = b"".join(chunks)
    blob = _tar_member("frames.bmp", _bmp24(width, height * len(frames), strip))
    payload = gzip.compress(blob, mtime=0)
    return MAGIC + struct.pack("<4I", version, unknown, category, len(frames)) + payload


def decode(data):
    """Return (width, height, frames) where each frame is top-down RGB."""
    if len(data) < 20 or data[:4] != MAGIC:
        raise ValueError("not an .lkd file")
    version, _unknown, _category, count = struct.unpack_from("<4I", data, 4)
    if version not in VERSIONS:
        raise ValueError("unsupported version %s" % version)
    if count < 1 or count > MAX_FRAMES:
        raise ValueError("frame count is out of range")
    payload = gzip.decompress(data[20:])
    if len(payload) < 512:
        raise ValueError("truncated archive")
    field = payload[124:136].split(b"\0", 1)[0].decode("ascii").strip()
    size = int(field or "0", 8)
    if size <= 0 or 512 + size > len(payload):
        raise ValueError("archive member overruns the file")
    bmp = payload[512:512 + size]
    if len(bmp) < 54 or bmp[:2] != b"BM":
        raise ValueError("tar member is not a BMP")
    off = struct.unpack_from("<I", bmp, 10)[0]
    width, height_signed = struct.unpack_from("<ii", bmp, 18)
    planes, bpp = struct.unpack_from("<HH", bmp, 26)
    compression = struct.unpack_from("<I", bmp, 30)[0]
    if planes != 1 or bpp != 24 or compression != 0:
        raise ValueError("expected an uncompressed 24-bit BMP")
    bottom_up = height_signed > 0
    height = abs(height_signed)
    if width < 1 or height < 1 or height % count != 0:
        raise ValueError("frame count does not match the picture")
    frame_h = height // count
    stride = (width * 3 + 3) & ~3
    if off < 54 or off + stride * height > len(bmp):
        raise ValueError("truncated picture")
    frames = []
    for i in range(count):
        rgb = bytearray(width * frame_h * 3)
        for y in range(frame_h):
            file_row = height - 1 - (i * frame_h + y) if bottom_up else i * frame_h + y
            src = off + file_row * stride
            dst = y * width * 3
            for x in range(width):
                rgb[dst + x * 3] = bmp[src + x * 3 + 2]
                rgb[dst + x * 3 + 1] = bmp[src + x * 3 + 1]
                rgb[dst + x * 3 + 2] = bmp[src + x * 3]
        frames.append(bytes(rgb))
    return width, frame_h, frames


def _clamp(n):
    return 0 if n < 0 else (255 if n > 255 else int(n))


def demo_frames(width=320, height=180, count=12):
    """An original animation: a dark side and a moving phosphor dot. Not a Pioneer clip."""
    frames = []
    for i in range(count):
        rgb = bytearray(width * height * 3)
        t = i / max(1, count)
        orb_x = int(width * (0.42 + 0.46 * (0.5 - abs((t * 2) % 2 - 1))))
        orb_y = int(height * (0.32 + 0.36 * (i / max(1, count - 1))))
        for y in range(height):
            row = y * width * 3
            for x in range(width):
                nx = x / width
                ny = y / height
                shade = 0.28 + 0.72 * min(1.0, max(0.0, (nx - 0.18) / 0.45))
                band = 1.0 if ((y + i * 3) // 2) % 5 == 0 else 0.0
                r = 8 + 18 * ny
                g = 40 + 90 * (1 - ny) + 70 * band
                b = 70 + 110 * (1 - abs(nx - 0.72))
                dx = x - orb_x
                dy = (y - orb_y) * (width / max(1, height))
                if dx * dx + dy * dy < (width * 0.07) ** 2:
                    r, g, b = 255, 176, 48
                elif dx * dx + dy * dy < (width * 0.11) ** 2:
                    r, g, b = 40, 210, 190
                o = row + x * 3
                rgb[o] = _clamp(r * shade)
                rgb[o + 1] = _clamp(g * shade)
                rgb[o + 2] = _clamp(b * shade)
        frames.append((width, height, bytes(rgb)))
    return frames


def _load_image(path, width, height):
    try:
        from PIL import Image
    except ImportError:
        raise SystemExit("reading pictures needs Pillow (pip install pillow), or use --demo")
    im = Image.open(path).convert("RGB")
    if width and height:
        im = im.resize((width, height), Image.Resampling.NEAREST)
    return im.width, im.height, im.tobytes()


def frames_from_images(paths, width, height):
    frames = []
    for p in paths:
        frames.append(_load_image(p, width, height))
    return frames


def frames_from_video(path, width, height, count, fps):
    if not width or not height:
        width, height = 640, 360
    vf = "fps=%s,scale=%d:%d:flags=neighbor:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2" % (
        fps, width, height, width, height)
    cmd = ["ffmpeg", "-v", "error", "-i", path, "-vf", vf, "-frames:v", str(count),
           "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1"]
    try:
        proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    except FileNotFoundError:
        raise SystemExit("reading video needs ffmpeg on PATH, or export a PNG sequence and use --images")
    if proc.returncode != 0:
        err = proc.stderr.decode("utf-8", "replace").strip()
        raise SystemExit("ffmpeg failed: " + (err or "exit %d" % proc.returncode))
    need = width * height * 3
    raw = proc.stdout
    frames = []
    for i in range(0, len(raw) - need + 1, need):
        frames.append((width, height, raw[i:i + need]))
        if len(frames) >= count:
            break
    if not frames:
        raise SystemExit("ffmpeg wrote no frames")
    return frames


def write_lkd(frames, path, version=3):
    data = pack(frames, version=version)
    width, height, back = decode(data)
    if len(back) != len(frames) or width != frames[0][0] or height != frames[0][1]:
        raise SystemExit("the file just written does not decode")
    for i, (w, h, rgb) in enumerate(frames):
        if back[i] != rgb:
            raise SystemExit("pixel mismatch at frame %d" % i)
    with open(path, "wb") as f:
        f.write(data)
    print("wrote a new .lkd file: %s (%d bytes, %d frames, %dx%d, version %d)" % (
        path, len(data), len(frames), width, height, version), flush=True)
    return data


def main(argv=None):
    ap = argparse.ArgumentParser(description="Build a .lkd animation the Thor wallpaper can play.")
    ap.add_argument("-o", "--output", required=True, help="path of the .lkd file to write")
    ap.add_argument("--demo", action="store_true", help="write an original moving background (no Pioneer art)")
    ap.add_argument("--images", nargs="*", default=[], help="PNG, JPEG or other pictures, in order")
    ap.add_argument("--video", help="a video to sample (needs ffmpeg)")
    ap.add_argument("--width", type=int, default=0)
    ap.add_argument("--height", type=int, default=0)
    ap.add_argument("--frames", type=int, default=24, help="how many frames to take from a video or the demo")
    ap.add_argument("--fps", type=float, default=12, help="sample rate when reading a video")
    ap.add_argument("--version", type=int, default=3, choices=VERSIONS, help="header version, 3, 4 or 5")
    args = ap.parse_args(argv)
    sources = sum(bool(x) for x in (args.demo, args.images, args.video))
    if sources != 1:
        ap.error("choose one of --demo, --images, or --video")
    count = max(1, args.frames)
    if args.demo:
        w = args.width or 320
        h = args.height or 180
        frames = demo_frames(w, h, count)
    elif args.video:
        frames = frames_from_video(args.video, args.width, args.height, count, args.fps)
    else:
        paths = []
        for p in args.images:
            paths.extend(sorted(glob.glob(p)) or [p])
        if not paths:
            ap.error("no pictures matched")
        frames = frames_from_images(paths, args.width or None, args.height or None)
    write_lkd(frames, args.output, args.version)


if __name__ == "__main__":
    main()
