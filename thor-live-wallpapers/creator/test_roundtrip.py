#!/usr/bin/env python3
"""Encode synthetic frames and decode them back to the same pixels. No Pioneer files."""
import os
import struct
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lkd_gen


def ramp(width, height, frame):
    rgb = bytearray(width * height * 3)
    for y in range(height):
        for x in range(width):
            o = (y * width + x) * 3
            rgb[o] = (frame * 40 + x) & 255
            rgb[o + 1] = (y * 3 + frame) & 255
            rgb[o + 2] = (x + y + frame * 17) & 255
    return bytes(rgb)


class RoundTripTest(unittest.TestCase):
    def test_shapes_versions_and_stills(self):
        cases = [
            (3, 256, 64, 8),
            (4, 128, 33, 5),
            (5, 192, 48, 4),
            (3, 256, 48, 1),
            (4, 128, 33, 1),
            (5, 192, 48, 1),
            (3, 96, 96, 1),
            (4, 64, 66, 2),
            (5, 127, 9, 3),
            (3, 17, 5, 1),
        ]
        for version, w, h, count in cases:
            frames = [(w, h, ramp(w, h, i)) for i in range(count)]
            data = lkd_gen.pack(frames, version=version, unknown=1, category=7)
            self.assertEqual(data[:4], b"zLKD")
            got_version, unknown, category, declared = struct.unpack_from("<4I", data, 4)
            self.assertEqual(version, got_version)
            self.assertEqual(1, unknown)
            self.assertEqual(7, category)
            self.assertEqual(count, declared)
            width, height, back = lkd_gen.decode(data)
            self.assertEqual(w, width)
            self.assertEqual(h, height)
            self.assertEqual(count, len(back))
            for i, (_w, _h, rgb) in enumerate(frames):
                self.assertEqual(rgb, back[i], "frame %d of %dx%d v%d" % (i, w, h, version))

    def test_demo_still_and_loop(self):
        for count in (1, 6):
            frames = lkd_gen.demo_frames(48, 27, count)
            width, height, back = lkd_gen.decode(lkd_gen.pack(frames, version=5))
            self.assertEqual(48, width)
            self.assertEqual(27, height)
            self.assertEqual([rgb for (_w, _h, rgb) in frames], back)

    def test_rejects_bad_version_and_empty(self):
        frames = [(4, 2, ramp(4, 2, 0))]
        with self.assertRaises(ValueError):
            lkd_gen.pack(frames, version=2)
        with self.assertRaises(ValueError):
            lkd_gen.pack([], version=3)
        data = bytearray(lkd_gen.pack(frames, version=3))
        data[4] = 9
        with self.assertRaises(ValueError):
            lkd_gen.decode(bytes(data))


if __name__ == "__main__":
    unittest.main()
