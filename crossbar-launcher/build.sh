#!/bin/bash
# Builds CrossBar.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD
# Sibling projects live in ~ or ~/Documents.
tool() { for base in "$HOME" "$HOME/Documents"; do [ -e "$base/$1" ] && { echo "$base/$1"; return; }; done; echo "$HOME/$1"; }
export JAVA_HOME="$ROOT/tools/jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$(tool thor-naruto/tools/android-37.0)"
AJAR="$ROOT/tools/android-35/android.jar"
OUT="$ROOT/build"
KS="$ROOT/keys/crossbar.jks"
KSPASS="$ROOT/keys/crossbar.pass"

VERSION_CODE=$(date +%y%m%d%H)
VERSION_NAME="1.0.$(date +%m%d.%H%M)"

if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keys"
  chmod 700 "$ROOT/keys"
  ( umask 077; openssl rand -hex 24 > "$KSPASS" )
  keytool -genkeypair -keystore "$KS" -alias crossbar -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CrossBar Launcher" -storepass:file "$KSPASS" -keypass:file "$KSPASS" >/dev/null
  chmod 600 "$KS"
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

python3 tools/walls.py --index >/dev/null
"$BT/aapt2" compile --dir app/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest app/AndroidManifest.xml --java "$OUT/gen" \
  --min-sdk-version 33 --target-sdk-version 33 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -0 jpg -0 png -0 webp -0 mp3 -0 ogg \
  -A app/assets "$OUT/res.zip" --auto-add-overlay

find app/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -classpath "$AJAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"

find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 33 --lib "$AJAR" --output "$OUT/dex" @"$OUT/classes.txt"
( cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes.dex )

# The native player's sound decoder (FFmpeg); stored uncompressed so it can load straight from the APK.
bash tools/build_audio.sh >/dev/null
mkdir -p "$OUT/native/lib/arm64-v8a"
cp tools/ffmpeg-android/lib/arm64-v8a/libcbaudio.so "$OUT/native/lib/arm64-v8a/"
( cd "$OUT/native" && zip -q -0 -r "$OUT/unsigned.apk" lib )

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$KSPASS" \
  --out "$OUT/CrossBar.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/CrossBar.apk"
ls -la "$OUT/CrossBar.apk"
echo "version $VERSION_NAME ($VERSION_CODE)"
