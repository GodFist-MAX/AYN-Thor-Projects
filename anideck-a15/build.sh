#!/bin/bash
# Builds the Galaxy A15 test version of AniDeck: AniDeck-A15-<version>.apk in build/.
# It works on a copy of ../anideck in build/anideck: patches/ and overlay/ go on top, then AniDeck's own build.sh runs
# there. AniDeck itself stays as it is. Needs the same tools as AniDeck's build.sh, in the same places.
set -euo pipefail
cd "$(dirname "$0")"

# Raise both for every APK that's handed out, so it installs over the one before.
export A15_VERSION_NAME=2.0-a15.1 A15_VERSION_CODE=26123001
export A15="$PWD"
# zip would write the building account's number and the file times into the APK.
export ZIPOPT=-X
WORK="$A15/build/anideck"

rm -rf "$WORK/app" "$WORK/build" "$WORK/build.sh" build/*.apk
mkdir -p "$WORK/tools" "$WORK/libs"
cp -R ../anideck/app ../anideck/build.sh "$WORK/"
cp ../anideck/tools/fetch_libs.sh "$WORK/tools/"
# What AniDeck's own build already downloaded.
if [ -d ../anideck/libs/cache ] && [ ! -d "$WORK/libs/cache" ]; then cp -R ../anideck/libs/cache "$WORK/libs/"; fi

for p in patches/*.patch; do
  patch -d "$WORK" -p1 -N -F0 -s < "$p" || { echo "$p no longer fits AniDeck. Update the patch, then build again." >&2; exit 1; }
done
find "$WORK/app" "$WORK/tools" -name '*.orig' -delete
cp -R overlay/. "$WORK/"

cd "$WORK"
if ! cmp -s tools/fetch_libs.sh libs/.fetched; then
  tools/fetch_libs.sh
  cp tools/fetch_libs.sh libs/.fetched
fi
./build.sh
mv build/AniDeck.apk "$A15/build/AniDeck-A15-$A15_VERSION_NAME.apk"
echo "built anideck-a15/build/AniDeck-A15-$A15_VERSION_NAME.apk"
