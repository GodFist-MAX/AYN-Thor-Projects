#!/bin/bash
# Makes the samples in this folder again from the made-up app in garden/, with Google's own tools. The tests need only the samples.
# Set BUILD_TOOLS and ANDROID_JAR as for build.sh, and BUNDLETOOL to bundletool-all.jar (tried with 1.18.3). Needs Python 3.
set -euo pipefail
cd "$(dirname "$0")"
OUT=$PWD
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
cp -R garden "$WORK/garden"
cd "$WORK"
AAPT="$BUILD_TOOLS/aapt2"
link() { "$AAPT" link -I "$ANDROID_JAR" --auto-add-overlay --version-code 1204 --version-name 1.2.4 --replace-version "$@"; }

# One picture for each density, and something that looks like code for each processor.
python3 - <<'PY'
import os, struct, zlib
def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
def png(path, size):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    rows = (b'\0' + bytes((200, 40, 40, 255)) * size) * size
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
for name, size in (('mdpi', 24), ('hdpi', 36), ('xhdpi', 48), ('xxhdpi', 72), ('xxxhdpi', 96)):
    png('garden/res/drawable-%s/dot.png' % name, size)
png('garden/res/mipmap-mdpi/icon.png', 48)
png('garden/res/mipmap-xxhdpi/icon.png', 144)
for name, bits, machine in (('arm64-v8a', 2, 183), ('armeabi-v7a', 1, 40), ('x86_64', 2, 62), ('x86', 1, 3)):
    os.makedirs('base/lib/' + name)
    with open('base/lib/%s/libgarden.so' % name, 'wb') as f:
        f.write(b'\x7fELF' + bytes((bits, 1, 1)) + b'\0' * 9 + struct.pack('<HHI', 3, machine, 1))
PY

"$AAPT" compile --dir garden/res -o res.zip
link -o plain.apk --manifest garden/AndroidManifest.xml res.zip
link --proto-format -o base.ap_ --manifest garden/AndroidManifest.xml res.zip
link --proto-format -o levels.ap_ -I plain.apk --manifest garden/levels.xml --package-id 0x80 --allow-reserved-package-id
for m in base levels; do
  mkdir -p $m/manifest
  ( cd $m && unzip -q ../$m.ap_ && mv AndroidManifest.xml manifest/ && zip -q -r ../$m.zip . )
done
java -jar "$BUNDLETOOL" build-bundle --modules=base.zip,levels.zip --output=garden.aab
java -jar "$BUNDLETOOL" build-apks --bundle=garden.aab --output=garden.apks --aapt2="$AAPT"

unzip -p garden.apks toc.pb > "$OUT/garden.toc"
unzip -p plain.apk AndroidManifest.xml > "$OUT/manifest.xml"
unzip -p plain.apk resources.arsc > "$OUT/garden.arsc"
for f in mipmap-anydpi-v26/icon drawable/plant drawable/sky; do unzip -p plain.apk "res/$f.xml" > "$OUT/$(basename $f).xml"; done
unzip -p plain.apk 'res/drawable/$plant__0.xml' > "$OUT/plant-fill.xml"
unzip -p garden.apks splits/levels-master.apk > levels.apk
unzip -p levels.apk AndroidManifest.xml > "$OUT/levels.xml"
