#!/bin/bash
# Runs the tests: ./test.sh [--device] [part of a class or method name ...]
# Normally on a plain JVM, for which a JDK 17 or newer is enough (JAVA_HOME_17, else the javac on the PATH). The app's
# sources are found from the tests, so code that a test uses can't import android.*: that fails to compile here.
# With --device they run on the connected Android device instead, in its storage, because Android's files, threads and
# ciphers aren't the JVM's. That also needs adb, ANDROID_JAR and BUILD_TOOLS as build.sh does. TEST_AT names another
# place for the files, such as /storage/1234-ABCD for an SD card, whose file system has rules of its own.
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD
. tools/jdk.sh
. tools/internet.sh
bash tools/libs.sh

DEVICE=
if [ "${1:-}" = --device ]; then DEVICE=1; shift; fi
OUT="$ROOT/build/test${DEVICE:+-device}"
rm -rf "$OUT"
mkdir -p "$OUT/classes" test/files
CP="$(cat libs/out/test.classpath)"
find test/java -name '*.java' | kept > "$OUT/tests.txt"
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -implicit:class \
  -sourcepath app/java -classpath "$CP" -d "$OUT/classes" @"$OUT/tests.txt"

if [ -z "$DEVICE" ]; then
  java -ea -Dtest.files="$ROOT/test/files" -cp "$OUT/classes:$CP" dev.thorfiles.TestRunner "$OUT/classes" "$@"
  exit
fi

BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
ON=/data/local/tmp/thorfiles-test
AT="${TEST_AT:-/sdcard}/thorfiles-test"
( cd "$OUT/classes" && zip -q -X -r "$OUT/classes.jar" . && find . -name '*Test.class' | sed -e 's/^\.\///' -e 's/\.class$//' -e 's/\//./g' \
  | grep -v '^dev\.thorfiles\.Test$' | sort > "$OUT/names.txt" )
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 33 --lib "$AJAR" --output "$OUT/tests.zip" \
  "$OUT/classes.jar" $(echo "$CP" | tr ':' ' ')
adb shell "rm -rf $ON $AT && mkdir -p $ON $AT" </dev/null
PUSHED="$(adb push "$OUT/tests.zip" "$OUT/names.txt" "$ROOT/test/files" "$ON/" 2>&1)" || { echo "$PUSHED" >&2; exit 1; }
RUN="CLASSPATH=$ON/tests.zip app_process -Djava.io.tmpdir=$AT -Dtest.files=$ON/files $ON dev.thorfiles.TestRunner $ON/names.txt"
adb shell "$RUN $*; echo \"exit \$?\"; rm -rf $AT" </dev/null | tee "$OUT/result.txt"
grep -q '^exit 0' "$OUT/result.txt"
