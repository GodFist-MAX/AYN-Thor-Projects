#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD

# The shared tool folders are in ~ or ~/Documents.
tool() { for base in "$HOME" "$HOME/Documents"; do [ -e "$base/$1" ] && { echo "$base/$1"; return; }; done; echo "$HOME/$1"; }

# The shared music core: $MUSIC_CORE, next to this folder (links resolved), or in ~ or ~/Documents.
music_core() {
  local d
  for d in "${MUSIC_CORE:-}" "$(pwd -P)/../music-core" "$HOME/music-core" "$HOME/Documents/music-core"; do
    if [ -n "$d" ] && [ -d "$d/src/dev/crossbeat/core" ] && [ -f "$d/translate/fetch_libs.sh" ]; then (cd "$d" && pwd -P); return; fi
  done
  echo "music-core wasn't found. Put it next to this folder, or set MUSIC_CORE to where it is." >&2
  return 1
}
CORE="$(music_core)"

export JAVA_HOME="${JAVA_HOME_17:-$(tool xmb-launcher/tools/jdk/Contents/Home)}"
export PATH="$JAVA_HOME/bin:$PATH"
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
OUT="$ROOT/build"
KS="$ROOT/keys/crossbeat.jks"
KSPASS="$ROOT/keys/crossbeat.pass"
VERSION_CODE=$(date +%y%m%d%H)
VERSION_NAME="1.0.$(date +%m%d.%H%M)"

if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keys"; chmod 700 "$ROOT/keys"
  ( umask 077; openssl rand -hex 24 > "$KSPASS" )
  keytool -genkeypair -keystore "$KS" -alias crossbeat -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CrossBeat" -storepass:file "$KSPASS" -keypass:file "$KSPASS" >/dev/null
  chmod 600 "$KS"
fi

# What translates and romanizes lyrics. The first time, this downloads it. With an emulator on a PC, it also takes
# LYRICS_ABIS="arm64-v8a x86_64".
BUILD_TOOLS="$BT" ANDROID_JAR="$AJAR" bash "$CORE/translate/fetch_libs.sh"
LYRICS="$CORE/translate/libs"

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2" compile --dir app/res -o "$OUT/res.zip"
"$BT/aapt2" compile --dir "$LYRICS/res" -o "$OUT/lyrics-res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest app/AndroidManifest.xml --java "$OUT/gen" \
  --extra-packages com.google.mlkit.nl.translate:com.google.android.gms.common \
  --min-sdk-version 33 --target-sdk-version 33 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -0 ttf -A "$LYRICS/assets" -A app/assets "$OUT/res.zip" "$OUT/lyrics-res.zip" --auto-add-overlay

find "$CORE/src" "$CORE/translate/src" app/java "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -classpath "$AJAR$(printf ':%s' "$LYRICS"/jars/*.jar)" \
  -d "$OUT/classes" @"$OUT/sources.txt"

find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --min-api 33 --lib "$AJAR" --output "$OUT/dex" @"$OUT/classes.txt" "$LYRICS/dex/classes.dex"

( cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes*.dex )
( cd "$LYRICS/apk" && zip -q -r "$OUT/unsigned.apk" lib org )
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$KSPASS" --out "$OUT/CrossBeat.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/CrossBeat.apk"
ls -la "$OUT/CrossBeat.apk"
echo "version $VERSION_NAME ($VERSION_CODE)"
