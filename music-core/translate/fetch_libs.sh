#!/bin/bash
# Gets what translate/src needs and lays it out in libs/ for an app's build.sh: Google ML Kit's on-device translation,
# and the Japanese dictionary IPADIC from Apache Lucene. README.md has each part's license and the lines for build.sh.
# Every download has a fixed version and SHA-256, and libs/ stays out of git. When all of it is there, this does nothing,
# so it can run in every build, and only the first one needs the network.
# Tools: a JDK, an android.jar (ANDROID_JAR), and Android build-tools with d8 (BUILD_TOOLS), as in build.sh.
# LYRICS_ABIS: the processors to include, the Thor's if it isn't set. With an emulator: LYRICS_ABIS="arm64-v8a x86_64".
set -euo pipefail
cd "$(dirname "$0")"
# The shared tool folders are in ~ or ~/Documents.
tool() { for base in "$HOME" "$HOME/Documents"; do [ -e "$base/$1" ] && { echo "$base/$1"; return; }; done; echo "$HOME/$1"; }
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
ABIS="${LYRICS_ABIS:-arm64-v8a}"

GM=https://dl.google.com/dl/android/maven2
MC=https://repo1.maven.org/maven2

# ML Kit's translation and what it needs to run: sha256, then the url.
MLKIT="
b6194f7b42034309cf8299784b2d5d70a82a2e9287fbe1650dea4d1f3ad1fe55 $GM/com/google/mlkit/translate/17.0.3/translate-17.0.3.aar
66408a08dbb2465687ff5dd0c8f6410b56549ce3ecf449d9096f3712282131d0 $GM/com/google/mlkit/common/18.11.0/common-18.11.0.aar
59a5c0c2da12311d75d965ce1f419498536b1a167fb28ff7dfc2dfd9cefa4157 $GM/com/google/android/gms/play-services-base/18.5.0/play-services-base-18.5.0.aar
ce5c936fd66814b3602f5c6a5e929911ff973d4b05f6de9996da596bef97cad2 $GM/com/google/android/gms/play-services-basement/18.4.0/play-services-basement-18.4.0.aar
7f2aaa8f502068eaf54356ca92aec04271d6e7c416c52c45c0d23440fcbd1654 $GM/com/google/android/gms/play-services-tasks/18.2.0/play-services-tasks-18.2.0.aar
e62f73ba1c7f5d15f5d86d8e9a298c42ccd0648e7ce60b9e312f2ecd123b5ed0 $GM/com/google/android/datatransport/transport-api/2.2.1/transport-api-2.2.1.aar
d83ad23c134429691161c92476a3c83df236cd1f8badbfd4f00723b4eccd741c $GM/com/google/android/datatransport/transport-runtime/2.2.6/transport-runtime-2.2.6.aar
b22a14d560a590dc875e902424b29a13a02d1faf297b7c39a9007967ffadccbd $GM/com/google/android/datatransport/transport-backend-cct/2.3.3/transport-backend-cct-2.3.3.aar
82e91aa5ed186eedaf1f2210f5d241ba6e4456cf0c32949d5cdbe152b0e2e88b $GM/com/google/firebase/firebase-components/16.1.0/firebase-components-16.1.0.aar
8f89a74298bbccc2c543385208a2f0c67f603ce67e6ec21cc772e98e688f7cf5 $GM/com/google/firebase/firebase-encoders/16.1.0/firebase-encoders-16.1.0.jar
8295c755bcadc87a2aaee5b9e568f27fd138fd45ff1159a8ee747cf4c3a38d85 $GM/com/google/firebase/firebase-encoders-json/17.1.0/firebase-encoders-json-17.1.0.aar
8830f2e8a5e434cbc5e4bd18133073b6e8518a8ce8ec2ce6f3b273c91d9664c2 $GM/com/google/firebase/firebase-annotations/16.0.0/firebase-annotations-16.0.0.jar
97dc45afefe3a1e421da42b8b6e9f90491477c45fc6178203e3a5e8a05ee8553 $GM/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar
632a0e5407461de774409352940e292a291037724207a787820c77daf7d33b72 $GM/androidx/collection/collection/1.1.0/collection-1.1.0.jar
8bda3ee3a88887d54f6679fb6b6cd788629f73234ac91c8bbed924e721ec85b8 $GM/androidx/core/core/1.9.0/core-1.9.0.aar
20ad1520f625cf455e6afd7290988306d3a9886efa993e0860fbabf4bb3f7bda $GM/androidx/lifecycle/lifecycle-common/2.5.1/lifecycle-common-2.5.1.jar
8f25394193dffd55b11d70eede78086afef736174ccdf74a1e3f6f51b1a2e4aa $MC/com/squareup/okhttp3/okhttp/3.0.0/okhttp-3.0.0.jar
114bdc1f47338a68bcbc95abf2f5cdc72beeec91812f2fcd7b521c1937876266 $MC/com/squareup/okio/okio/1.6.0/okio-1.6.0.jar
91c77044a50c481636c32d916fd89c9118a72195390452c81065080f957de7ff $MC/javax/inject/javax.inject/1/javax.inject-1.jar
"
LUCENE_CORE_SHA=1a2aae423e3749578524dfdd94377dd8f24d94fa2685b41a34db0ebc1d04f00d
LUCENE_CORE=$MC/org/apache/lucene/lucene-core/8.11.4/lucene-core-8.11.4.jar
KUROMOJI_SHA=295850da9631c1e96e109d7ff5005ce52eaa45124c6e21bdad6df5ed215f92a1
KUROMOJI=$MC/org/apache/lucene/lucene-analyzers-kuromoji/8.11.4/lucene-analyzers-kuromoji-8.11.4.jar
# All that reading the dictionary takes. The rest of Lucene would be 60 times as large.
LUCENE_CLASSES="
analysis/ja/dict/BinaryDictionary analysis/ja/dict/CharacterDefinition analysis/ja/dict/ConnectionCosts
analysis/ja/dict/Dictionary analysis/ja/dict/TokenInfoDictionary analysis/ja/dict/TokenInfoFST
analysis/ja/dict/UnknownDictionary codecs/CodecUtil index/CorruptIndexException index/IndexFormatTooNewException
index/IndexFormatTooOldException search/QueryVisitor store/BufferedChecksumIndexInput store/ChecksumIndexInput
store/DataInput store/DataOutput store/IndexInput store/IndexOutput store/InputStreamDataInput
store/OutputStreamDataOutput store/RAMOutputStream util/Accountable util/BitUtil util/Constants util/IOUtils
util/IntsRef util/RamUsageEstimator util/Version util/fst/BitTableUtil util/fst/BytesStore util/fst/FST
util/fst/FSTStore util/fst/OnHeapFSTStore util/fst/Outputs util/fst/PositiveIntOutputs util/fst/ReverseBytesReader
"

# A new version of this file or other processors lay everything out again.
STAMP="$(shasum -a 256 < fetch_libs.sh | cut -c1-16) $ABIS"
DONE="$(cat libs/.done 2>/dev/null || true)"
if [ "$DONE" = "$STAMP" ] && { [ -f libs/dex/classes.dex ] || [ ! -x "$BT/d8" ]; }; then exit 0; fi

mkdir -p libs/cache
fetch() {  # sha256 url: sets file to the checked download
  file="libs/cache/$(basename "$2")"
  if echo "$1  $file" | shasum -a 256 -c --status 2>/dev/null; then return; fi
  echo "downloading $(basename "$2")"
  if ! curl -fsSL --retry 3 -o "$file.part" "$2"; then echo "can't download $2" >&2; exit 1; fi
  mv "$file.part" "$file"
  if ! echo "$1  $file" | shasum -a 256 -c --status; then
    rm -f "$file"
    echo "checksum mismatch for $2" >&2
    exit 1
  fi
}

rm -rf libs/.done libs/jars libs/dex libs/res libs/assets libs/apk
mkdir -p libs/jars libs/res/values libs/assets/lyrics libs/apk
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# Not in a pipeline or a subshell: the Mac's bash 3.2 would go on after an error in one.
while read -r sha url; do
  if [ -z "$sha" ]; then continue; fi
  fetch "$sha" "$url"
  name="$(basename "$url")"
  if [ "${name%.aar}" = "$name" ]; then
    cp "$file" "libs/jars/$name"
    continue
  fi
  name="${name%.aar}"
  mkdir "$TMP/$name"
  unzip -q "$file" -d "$TMP/$name"
  cp "$TMP/$name/classes.jar" "libs/jars/$name.jar"
done <<< "$MLKIT"
T="$(echo "$TMP"/translate-*)"
for abi in $ABIS; do
  mkdir -p "libs/apk/lib/$abi"
  cp "$T/jni/$abi/libtranslate_jni.so" "libs/apk/lib/$abi/"
done
cp -R "$T/res/raw" "$T/res/xml" libs/res/
cp "$TMP"/play-services-basement-*/res/values/values.xml libs/res/values/google_play_services.xml

mkdir "$TMP/lucene" "$TMP/dictionary"
fetch "$LUCENE_CORE_SHA" "$LUCENE_CORE"
unzip -q "$file" -d "$TMP/lucene"
fetch "$KUROMOJI_SHA" "$KUROMOJI"
unzip -q -o "$file" -d "$TMP/lucene"
for c in $LUCENE_CLASSES; do
  mkdir -p "$TMP/dictionary/org/apache/lucene/$(dirname "$c")"
  cp "$TMP/lucene/org/apache/lucene/$c".class "$TMP/dictionary/org/apache/lucene/$(dirname "$c")/"
  for inner in "$TMP/lucene/org/apache/lucene/$c"\$*.class; do
    if [ -f "$inner" ]; then cp "$inner" "$TMP/dictionary/org/apache/lucene/$(dirname "$c")/"; fi
  done
done
( cd "$TMP/dictionary" && zip -q -X -r lucene-dictionary.jar org )
mv "$TMP/dictionary/lucene-dictionary.jar" libs/jars/
# Lucene reads its dictionary as resources of its classes, so in an APK the files are at the top.
mkdir -p libs/apk/org/apache/lucene/analysis/ja/dict
cp "$TMP"/lucene/org/apache/lucene/analysis/ja/dict/*.dat libs/apk/org/apache/lucene/analysis/ja/dict/

cp assets/lyrics/* libs/assets/lyrics/
{
  echo "The lyrics' translation and romanization use:"
  echo
  echo "- Google ML Kit, under https://developers.google.com/ml-kit/terms, with Google Play services' client libraries,"
  echo "  under https://developer.android.com/studio/terms. Their notices come last."
  echo "- Firebase's and Google's data transport libraries, AndroidX, OkHttp, Okio, and javax.inject, under the Apache"
  echo "  License 2.0, which is part of those notices."
  echo "- Apache Lucene's Kuromoji, under the Apache License 2.0, with the dictionary mecab-ipadic-2.7.0-20070801, under"
  echo "  its own license. Their notice comes first."
  echo
  cat "$TMP/lucene/META-INF/NOTICE.txt"
  cat "$T/third_party_licenses.txt"
} > libs/assets/lyrics/licenses.txt

echo "$STAMP" > libs/.done
echo "lyrics libraries ready: $(ls libs/jars | wc -l | tr -d ' ') jars, for $ABIS"
if [ ! -x "$BT/d8" ] || [ ! -f "$AJAR" ]; then
  echo "Not dexed: that takes d8 in $BT (BUILD_TOOLS) and $AJAR (ANDROID_JAR)."
  exit 0
fi
mkdir -p "$TMP/dex"
"$BT/d8" --release --min-api 33 --lib "$AJAR" --output "$TMP/dex" libs/jars/*.jar
mv "$TMP/dex" libs/dex
