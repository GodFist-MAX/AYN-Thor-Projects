#!/bin/bash
# Builds Crosswave.apk without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Tools: a JDK 17 (JAVA_HOME_17, default CrossBar's), android.jar for API 35 (ANDROID_JAR) and
# Android build-tools with aapt2/d8/zipalign/apksigner (BUILD_TOOLS).
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD
# The shared tool folders are in ~ or ~/Documents.
tool() { for base in "$HOME" "$HOME/Documents"; do [ -e "$base/$1" ] && { echo "$base/$1"; return; }; done; echo "$HOME/$1"; }
export JAVA_HOME="${JAVA_HOME_17:-$(tool xmb-launcher/tools/jdk/Contents/Home)}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
# The shared music core: $MUSIC_CORE, next to this folder (links resolved), or in ~ or ~/Documents.
music_core() {
  local d
  for d in "${MUSIC_CORE:-}" "$(pwd -P)/../music-core" "$HOME/music-core" "$HOME/Documents/music-core"; do
    if [ -n "$d" ] && [ -d "$d/translate/src/dev/crossbeat/core" ]; then (cd "$d" && pwd -P); return; fi
  done
  echo "music-core wasn't found. Put it next to this folder, or set MUSIC_CORE to where it is." >&2
  return 1
}
CORE="$(music_core)"
OUT="$ROOT/build"
KS="$ROOT/keys/crosswave.jks"
KSPASS="$ROOT/keys/crosswave.pass"
# Shizuku's client (libs/fetch_shizuku.sh downloads it): the quick menu's Wi-Fi and Bluetooth switches run through it.
LIBS=(libs/shizuku/shizuku-api.jar libs/shizuku/shizuku-aidl.jar libs/shizuku/shizuku-provider.jar libs/shizuku/shizuku-shared.jar)
[ -f "${LIBS[0]}" ] || bash libs/fetch_shizuku.sh >/dev/null
# What translates and romanizes lyrics. The first time, this downloads it.
BUILD_TOOLS="$BT" ANDROID_JAR="$AJAR" bash "$CORE/translate/fetch_libs.sh"
LYRICS="$CORE/translate/libs"

VERSION_CODE=$(date +%y%m%d%H)
VERSION_NAME="1.0.$(date +%m%d.%H%M)"

if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keys"
  chmod 700 "$ROOT/keys"
  ( umask 077; openssl rand -hex 24 > "$KSPASS" )
  keytool -genkeypair -keystore "$KS" -alias crosswave -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Crosswave Launcher" -storepass:file "$KSPASS" -keypass:file "$KSPASS" >/dev/null
  chmod 600 "$KS"
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

python3 tools/walls.py --index >/dev/null
"$BT/aapt2" compile --dir app/res -o "$OUT/res.zip"
"$BT/aapt2" compile --dir "$LYRICS/res" -o "$OUT/lyrics-res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest app/AndroidManifest.xml --java "$OUT/gen" \
  --min-sdk-version 33 --target-sdk-version 33 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -0 jpg -0 png -0 webp -0 mp3 -0 ogg -0 m4a -0 wav \
  -A "$LYRICS/assets" --extra-packages com.google.mlkit.nl.translate:com.google.android.gms.common \
  -A app/assets "$OUT/res.zip" "$OUT/lyrics-res.zip" --auto-add-overlay

find "$CORE/src" "$CORE/translate/src" app/java "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
CP="$AJAR$(printf ':%s' "${LIBS[@]}" "$LYRICS"/jars/*.jar)"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -classpath "$CP" \
  -d "$OUT/classes" @"$OUT/sources.txt"

find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 33 --lib "$AJAR" --output "$OUT/dex" @"$OUT/classes.txt" "${LIBS[@]}" "$LYRICS/dex/classes.dex"
( cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes*.dex )

# The native player's sound decoder (FFmpeg); stored uncompressed so it can load straight from the APK.
bash tools/build_audio.sh >/dev/null
mkdir -p "$OUT/native/lib/arm64-v8a"
cp tools/ffmpeg-android/lib/arm64-v8a/libcbaudio.so "$OUT/native/lib/arm64-v8a/"
( cd "$OUT/native" && zip -q -0 -r "$OUT/unsigned.apk" lib )
# Google ML Kit's native library and the Japanese dictionary.
( cd "$LYRICS/apk" && zip -q -r "$OUT/unsigned.apk" lib org )

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$KSPASS" \
  --out "$OUT/Crosswave.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/Crosswave.apk"
ls -la "$OUT/Crosswave.apk"
echo "version $VERSION_NAME ($VERSION_CODE)"
