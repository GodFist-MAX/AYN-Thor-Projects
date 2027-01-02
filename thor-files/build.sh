#!/bin/bash
# Builds build/thor-files.apk without Gradle: aapt2 -> javac -> R8 -> zipalign -> apksigner.
# Tools: a JDK 17 or newer (JAVA_HOME_17, default CrossBar's), android.jar for API 35 (ANDROID_JAR) and
# Android build-tools 37 with aapt2, R8, zipalign and apksigner (BUILD_TOOLS).
# DEV=1 ./build.sh also puts dev/java in: a tool that shows every element of the kit.
# NO_INTERNET=1 ./build.sh makes build/thor-files-no-internet.apk, without everything that talks to other computers and
# without Android's permission for that (tools/internet.sh).
# The app's visible name is the string app_name in app/res/values/strings.xml, and nowhere else.
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD
. tools/jdk.sh
. tools/internet.sh
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
OUT="$ROOT/build/app"
APK="$ROOT/build/thor-files${NO_INTERNET:+-no-internet}.apk"
KS="$ROOT/keys/thor-files.jks"
KSPASS="$ROOT/keys/thor-files.pass"

VERSION_CODE=$(date +%y%m%d%H)
VERSION_NAME="1.0.$(date +%m%d.%H%M)${NO_INTERNET:+ without internet}"

if [ ! -f "$KS" ]; then
  mkdir -p "$ROOT/keys"
  chmod 700 "$ROOT/keys"
  ( umask 077; openssl rand -hex 24 > "$KSPASS" )
  keytool -genkeypair -keystore "$KS" -alias thor-files -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Thor Files" -storepass:file "$KSPASS" -keypass:file "$KSPASS" >/dev/null 2>&1
  chmod 600 "$KS"
fi

bash tools/libs.sh
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/assets" "$OUT/apk"

# Each part has its own lines for the manifest in app/manifest/<part>.xml.
bash tools/manifest.sh app/AndroidManifest.xml $(find app/manifest -name '*.xml' | kept | sort) > "$OUT/AndroidManifest.xml"

if [ -d app/assets ]; then cp -R app/assets/. "$OUT/assets/"; fi
if [ -n "${NO_INTERNET:-}" ]; then for p in ${INTERNET_PACKAGES//|/ }; do rm -rf "$OUT/assets/$p"; done; fi
cp -R libs/out/assets/. "$OUT/assets/"
"$BT/aapt2" compile --dir app/res -o "$OUT/res.zip"
echo "$OUT/res.zip" > "$OUT/res.txt"
while read -r folder; do
  if [ -d "$folder/assets" ]; then cp -R "$folder/assets/." "$OUT/assets/"; fi
  if [ -d "$folder/jni" ]; then mkdir -p "$OUT/apk/lib"; cp -R "$folder/jni/." "$OUT/apk/lib/"; fi
  if [ -n "$(ls "$folder/res" 2>/dev/null)" ]; then
    "$BT/aapt2" compile --dir "$folder/res" -o "$OUT/res-$(basename "$folder").zip"
    echo "$OUT/res-$(basename "$folder").zip" >> "$OUT/res.txt"
  fi
done < libs/out/aars.txt
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest "$OUT/AndroidManifest.xml" --java "$OUT/gen" \
  --min-sdk-version 33 --target-sdk-version 33 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -A "$OUT/assets" @"$OUT/res.txt" --auto-add-overlay

find app/java "$OUT/gen" -name '*.java' | kept > "$OUT/sources.txt"
if [ -n "${DEV:-}" ]; then find dev/java -name '*.java' >> "$OUT/sources.txt"; fi
CP="$AJAR:$(cat libs/out/compile.classpath)"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -classpath "$CP" -d "$OUT/classes" @"$OUT/sources.txt"
( cd "$OUT/classes" && zip -q -X -r "$OUT/classes.jar" . )

# R8 leaves out library code that nothing uses. It renames nothing, so that reports of crashes stay readable.
cat app/keep.pro $(find libs -maxdepth 1 -name '*.pro' | kept | sort) > "$OUT/keep.pro"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 33 --lib "$AJAR" \
  --pg-conf "$OUT/keep.pro" --output "$OUT/dex.zip" "$OUT/classes.jar" $(cat libs/out/app.jars)
unzip -q -o "$OUT/dex.zip" 'classes*.dex' -d "$OUT/apk"
unzip -q -o "$OUT/dex.zip" 'META-INF/services/*' -d "$OUT/apk" 2>/dev/null || true
( cd "$OUT/apk" && zip -q -X -r "$OUT/unsigned.apk" . )

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$KSPASS" --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify "$APK"
if [ -n "${NO_INTERNET:-}" ] && "$BT/aapt2" dump permissions "$APK" | grep 'android\.permission\.INTERNET' >&2; then
  echo "A part asks for the internet and isn't named in tools/internet.sh." >&2
  rm -f "$APK"
  exit 1
fi
rm -f "$APK.idsig"
ls -la "$APK"
echo "version $VERSION_NAME ($VERSION_CODE)"
