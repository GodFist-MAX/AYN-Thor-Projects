#!/usr/bin/env python3
"""Write Pioneer-style .lkd animations from pictures, a video, or a built-in demo.

The container is the one Carozerra documented for old Carrozzeria / Pioneer OEL clips
(MIT, Yousuf Khan): 20 bytes, then gzip(tar(one 24-bit BMP)). This file does not copy
that project. It writes the same layout so Crosswave, and Carozerra, can open the result.

    python3 lkd_gen.py --demo -o demo.lkd
    python3 lkd_gen.py --images frame_000.png frame_001.png -o clip.lkd
    python3 lkd_gen.py --video clip.mp4 --frames 48 --width 640 --height 360 -o clip.lkd

Playback of a finished file is one frame every 60 ms (about 16.7 fps) at speed 1.
--fps only decides how a source video is sampled into that sequence.
"""
import argparse
import glob
import gzip
import struct
import subprocess
import sys

MAGIC = b"zLKD"
FRAME_MS = 60


def _bmp24(width, height, rgb):
    """Bottom-up 24-bit BMP. rgb is top-down, 3 bytes per pixel, no padding."""
    stride = (width * 3 + 3) & ~3
    pixels = stride * height
    header = 54
    out = bytearray(header + pixels)
    out[0:2] = b"BM"
    struct.pack_into("<IHH I", out, 2, header + pixels, 0, 0, header)
    struct.pack_into("<IiiHHIIiiII", out, 14, 40, width, height, 1, 24, 0, pixels, 2835, 2835, 0, 0)
    for y in range(height):
        src = (height - 1 - y) * width * 3
        dst = header + y * stride
        out[dst:dst + width * 3] = rgb[src:src + width * 3]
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


def pack(frames):
    """frames: list of (width, height, rgb bytes), all the same size. Returns .lkd bytes."""
    if not frames:
        raise ValueError("no frames")
    width, height = frames[0][0], frames[0][1]
    chunks = []
    for i, (w, h, rgb) in enumerate(frames):
        if w != width or h != height or len(rgb) != w * h * 3:
            raise ValueError("frame %d is %dx%d, expected %dx%d" % (i, w, h, width, height))
        chunks.append(rgb)
    strip_h = height * len(frames)
    strip = b"".join(chunks)
    blob = _tar_member("frames.bmp", _bmp24(width, strip_h, strip))
    payload = gzip.compress(blob, mtime=0)
    return MAGIC + struct.pack("<4I", 3, 1, 7, len(frames)) + payload


def decode(data):
    """Return (width, height, frames) where each frame is top-down RGB. For checks."""
    if data[:4] != MAGIC or len(data) < 20:
        raise ValueError("not an .lkd file")
    count = struct.unpack_from("<I", data, 16)[0]
    payload = gzip.decompress(data[20:])
    size = int(payload[124:135].split(b"\0", 1)[0].decode("ascii").strip() or "0", 8)
    bmp = payload[512:512 + size]
    if bmp[:2] != b"BM":
        raise ValueError("tar member is not a BMP")
    off = struct.unpack_from("<I", bmp, 10)[0]
    width, height = struct.unpack_from("<ii", bmp, 18)
    bpp = struct.unpack_from("<H", bmp, 28)[0]
    if bpp != 24 or width <= 0 or height <= 0:
        raise ValueError("expected a 24-bit BMP")
    if count <= 0:
        count = 1
    frame_h = height // count
    stride = (width * 3 + 3) & ~3
    frames = []
    for i in range(count):
        rgb = bytearray(width * frame_h * 3)
        for y in range(frame_h):
            file_row = height - 1 - (i * frame_h + y)
            src = off + file_row * stride
            dst = y * width * 3
            rgb[dst:dst + width * 3] = bmp[src:src + width * 3]
        frames.append(bytes(rgb))
    return width, frame_h, frames


def _clamp(n):
    return 0 if n < 0 else (255 if n > 255 else int(n))


def demo_frames(width=320, height=180, count=12):
    """An original animation: a dark menu side and a moving phosphor scene. Not a Pioneer clip."""
    frames = []
    for i in range(count):
        rgb = bytearray(width * height * 3)
        t = i / max(1, count)
        orb_x = int(width * (0.42 + 0.46 * (0.5 - abs((t * 2) % 2 - 1))))
        orb_y = int(height * (0.38 + 0.16 * (1 if i % 2 == 0 else -1) * 0 + 0.22 * ((i % count) / count)))
        orb_y = int(height * (0.32 + 0.36 * (i / max(1, count - 1))))
        for y in range(height):
            row = y * width * 3
            for x in range(width):
                nx = x / width
                ny = y / height
                # Left side stays dark so a menu can sit on it. The right side moves.
                shade = 0.28 + 0.72 * min(1.0, max(0.0, (nx - 0.18) / 0.45))
                band = 1.0 if ((y + i * 3) // 2) % 5 == 0 else 0.0
                r = 8 + 18 * ny
                g = 40 + 90 * (1 - ny) + 70 * band
                b = 70 + 110 * (1 - abs(nx - 0.72))
                dx = x - orb_x
                dy = (y - orb_y) * (width / height)
                if dx * dx + dy * dy < (width * 0.07) ** 2:
                    r, g, b = 255, 176, 48
                elif dx * dx + dy * dy < (width * 0.11) ** 2:
                    r, g, b = 40, 210, 190
                sweep = abs(((nx + t) % 1.0) - 0.5)
                if sweep < 0.03 and nx > 0.34:
                    r, g, b = 230, 70, 150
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
        im = im.resize((width, height), Image.Resampling.LANCZOS)
    return im.width, im.height, im.tobytes()


def frames_from_images(paths, width, height):
    frames = []
    for p in paths:
        frames.append(_load_image(p, width, height))
    return frames


def frames_from_video(path, width, height, count, fps):
    if not width or not height:
        width, height = 640, 360
    vf = "fps=%s,scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d" % (fps, width, height, width, height)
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


def write_lkd(frames, path):
    data = pack(frames)
    width, height, back = decode(data)
    if len(back) != len(frames) or width != frames[0][0] or height != frames[0][1]:
        raise SystemExit("the file just written does not decode")
    with open(path, "wb") as f:
        f.write(data)
    print("wrote a new .lkd file: %s (%d bytes, %d frames, %dx%d)" % (
        path, len(data), len(frames), width, height), flush=True)
    return data


def main(argv=None):
    ap = argparse.ArgumentParser(description="Build a .lkd animation Crosswave can play.")
    ap.add_argument("-o", "--output", required=True, help="path of the .lkd file to write")
    ap.add_argument("--demo", action="store_true", help="write an original moving background (no Pioneer art)")
    ap.add_argument("--images", nargs="*", default=[], help="PNG, JPEG or other pictures, in order")
    ap.add_argument("--video", help="a video to sample (needs ffmpeg)")
    ap.add_argument("--width", type=int, default=0)
    ap.add_argument("--height", type=int, default=0)
    ap.add_argument("--frames", type=int, default=24, help="how many frames to take from a video or the demo")
    ap.add_argument("--fps", type=float, default=12, help="sample rate when reading a video")
    args = ap.parse_args(argv)
    sources = sum(bool(x) for x in (args.demo, args.images, args.video))
    if sources != 1:
        ap.error("choose one of --demo, --images, or --video")
    if args.demo:
        w = args.width or 320
        h = args.height or 180
        frames = demo_frames(w, h, max(1, args.frames))
    elif args.video:
        frames = frames_from_video(args.video, args.width, args.height, max(1, args.frames), args.fps)
    else:
        paths = []
        for p in args.images:
            paths.extend(sorted(glob.glob(p)) or [p])
        if not paths:
            ap.error("no pictures matched")
        frames = frames_from_images(paths, args.width or None, args.height or None)
    write_lkd(frames, args.output)


if __name__ == "__main__":
    main()
