#!/bin/bash
# Makes the samples in this folder again, with the tools that people really use. The tests need only the samples.
# Everything in them is made up. Tools: bzip2, xz, and a Python 3 for the contents.
set -euo pipefail
cd "$(dirname "$0")"
OUT=$PWD
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
export TZ=UTC
cd "$WORK"

# Text that packs like text: numbered lines of made-up words.
python3 - <<'PY'
import random
r = random.Random(3)
words = [''.join(r.choice('bcdfglmnprst') + r.choice('aeiou') for _ in range(r.randint(1, 4))) for _ in range(300)]
with open('words.txt', 'w') as f:
    for i in range(2000):
        f.write('%d %s\n' % (i, ' '.join(r.choice(words) for _ in range(r.randint(3, 12)))))
PY

# One file, packed by each tool: a small block, two streams one after the other, and blocks with sizes in their heads.
bzip2 -1 -c words.txt > "$OUT/words.bz2"
{ head -c 30000 words.txt | bzip2 -9; tail -c +30001 words.txt | bzip2 -1; } > "$OUT/words-two.bz2"
xz -6 -c words.txt > "$OUT/words.xz"
xz -3 -T2 --block-size=20000 --check=sha256 -c words.txt > "$OUT/words-blocks.xz"
xz --format=lzma -5 -c words.txt > "$OUT/words.lzma"
gzip -9 -n -c words.txt > "$OUT/words.gz"

# A folder with everything that can be in one: text, noise, nothing, depth, names of other languages, links.
mkdir -p album/deep/er/est "album/empty folder" album/Grüße big
head -n 300 words.txt > album/story.txt
printf 'Hello\n' > "album/read me.txt"
: > album/empty.txt
printf 'down here\n' > album/deep/er/est/note.txt
printf 'こんにちは\n' > album/Grüße/日本語.txt
ln -s story.txt album/link
ln -s ../../outside.txt "album/deep/way out"
python3 - <<'PY'
import random, struct
r = random.Random(5)
open('album/noise.bin', 'wb').write(r.randbytes(3000))
# Looks like a program for a PC: calls and jumps to a few places, from everywhere.
places = [r.randrange(0, 40000) for _ in range(40)]
b = bytearray()
while len(b) < 40000:
    k = r.random()
    if k < 0.15:
        b += bytes([r.choice([0xE8, 0xE8, 0xE9])]) + struct.pack('<i', r.choice(places) - len(b) - 5)
    elif k < 0.2:
        b += bytes([0x0F, 0x80 + r.randrange(16)]) + struct.pack('<i', r.choice(places) - len(b) - 6)
    else:
        b += bytes(r.choice([0x55, 0x89, 0xE5, 0x83, 0xEC, 0x8B, 0x45, 0xC3, 0x90, 0x00, 0xFF, 0xE8]) for _ in range(r.randrange(1, 9)))
open('calls.bin', 'wb').write(b)
# Too much for one part of a split .zip, which has 64 KB at least.
for i in range(3):
    open('big/%d.bin' % i, 'wb').write(r.randbytes(45000))
PY
find album big calls.bin -exec touch -h -d '2024-05-06 07:08:10' {} +
cp album/story.txt album/noise.bin calls.bin "$OUT/"
cp big/0.bin "$OUT/big-0.bin"; cp big/1.bin "$OUT/big-1.bin"; cp big/2.bin "$OUT/big-2.bin"

rm -f "$OUT"/album* "$OUT"/big.* "$OUT"/calls.7z "$OUT"/holes*
zip -qry "$OUT/album.zip" album
zip -q -fz "$OUT/album-large.zip" album/story.txt album/noise.bin
zip -qr -P secret "$OUT/album-old-lock.zip" album/story.txt album/noise.bin "album/read me.txt" album/empty.txt
7z a -bd -tzip -mem=AES256 -psecret "$OUT/album-aes.zip" album/story.txt album/noise.bin "album/read me.txt" album/empty.txt > /dev/null
7z a -bd -tzip -mem=AES128 -mm=LZMA -pother "$OUT/album-aes.zip" album/deep/er/est/note.txt > /dev/null
7z a -bd -tzip -mm=Deflate64 "$OUT/album-methods.zip" album/story.txt > /dev/null
7z a -bd -tzip -mm=BZip2 "$OUT/album-methods.zip" album/noise.bin > /dev/null
7z a -bd -tzip -mm=LZMA "$OUT/album-methods.zip" "album/read me.txt" > /dev/null
head -n 40 words.txt > lines.txt
7z a -bd -tzip -mm=PPMd "$OUT/album-methods.zip" lines.txt > /dev/null
(cd big && zip -q -0 -s 64k "$OUT/big.zip" 0.bin 1.bin 2.bin)
7z a -bd -tzip -v3k "$OUT/album-parts.zip" album/story.txt album/noise.bin > /dev/null

7z a -bd -snl "$OUT/album.7z" album > /dev/null
7z a -bd -snl -mhc=off -ms=3f "$OUT/album-plain.7z" album > /dev/null
7z a -bd -mhe=on -psecret -ms=off "$OUT/album-closed.7z" album/story.txt album/noise.bin "album/read me.txt" > /dev/null
7z a -bd -psecret -m0=Copy "$OUT/album-lock.7z" album/story.txt album/noise.bin "album/read me.txt" > /dev/null
7z a -bd -m0=BCJ2 -m1=LZMA:d=64k -m2=LZMA:d=64k -m3=LZMA:d=64k -mb0s0:1 -mb0s1:2 -mb0s2:3 "$OUT/calls.7z" calls.bin album/story.txt > /dev/null
7z a -bd -mf=BCJ -m0=LZMA2 "$OUT/album-mixed.7z" calls.bin > /dev/null
7z a -bd -m0=BZip2 "$OUT/album-mixed.7z" album/story.txt > /dev/null
7z a -bd -m0=Deflate64 "$OUT/album-mixed.7z" album/noise.bin > /dev/null
7z a -bd -m0=PPMd "$OUT/album-mixed.7z" lines.txt > /dev/null
7z a -bd -v3k "$OUT/album-parts.7z" album/story.txt album/noise.bin > /dev/null

long=album/$(printf 'a long name %.0s' {1..12})/$(printf 'x%.0s' {1..120}).txt
mkdir -p "$(dirname "$long")"
printf 'far away\n' > "$long"
ln "album/read me.txt" "album/same as read me.txt"
find album -exec touch -h -d '2024-05-06 07:08:10' {} +
T="tar --sort=name --owner=0 --group=0 --numeric-owner"
$T --format=gnu -cf album-gnu.tar album
$T --format=pax --pax-option=delete=atime,delete=ctime -cf album-pax.tar album
$T --format=ustar -cf album-ustar.tar album/story.txt album/noise.bin album/deep album/link
$T --format=v7 -cf album-v7.tar album/story.txt album/noise.bin album/deep album/link
for k in gnu ustar v7; do gzip -9 -n -c album-$k.tar > "$OUT/album-$k.tar.gz"; done
xz -6 -c album-pax.tar > "$OUT/album.tar.xz"
bzip2 -9 -c album-pax.tar > "$OUT/album.tar.bz2"
split -b 3000 -a 3 --numeric-suffixes=1 "$OUT/album-gnu.tar.gz" "$OUT/album-parts.tar.gz."
split -b 4000 "$OUT/album.tar.xz" "$OUT/album-parts.tar.xz."

# A file with holes, in the four ways in which GNU tar stores them.
python3 - <<'PY'
with open('holes.bin', 'wb') as f:
    f.write(b'start')
    for i in range(1, 9):
        f.seek(i * 300_000)
        f.write(b'piece %d' % i * 700)
    f.truncate(3_000_000)
PY
touch -d '2024-05-06 07:08:10' holes.bin
$T -S --format=gnu -czf "$OUT/holes-gnu.tar.gz" holes.bin
for v in 0.0 0.1 1.0; do $T -S --format=posix --sparse-version=$v --pax-option=delete=atime,delete=ctime -czf "$OUT/holes-$v.tar.gz" holes.bin; done
