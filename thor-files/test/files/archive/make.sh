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
