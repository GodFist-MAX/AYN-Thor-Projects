#!/bin/bash
# Runs the core's tests on a plain JVM, with stand-ins for Android's classes and with made-up data only.
# Tools: a JDK 17 or newer (JAVA_HOME_17, default CrossBar's, else JAVA_HOME or the one in PATH). With an android.jar
# (ANDROID_JAR) and Android build-tools with d8 (BUILD_TOOLS), it also compiles the core for Android itself.
# The first run downloads the lyrics' libraries.
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(pwd -P)"
OUT="$ROOT/build"
# The shared tool folders are in ~ or ~/Documents.
tool() { for base in "$HOME" "$HOME/Documents"; do [ -e "$base/$1" ] && { echo "$base/$1"; return; }; done; echo "$HOME/$1"; }
for jdk in "${JAVA_HOME_17:-}" "$(tool xmb-launcher/tools/jdk/Contents/Home)" "${JAVA_HOME:-}"; do
  if [ -n "$jdk" ] && [ -x "$jdk/bin/javac" ]; then
    export JAVA_HOME="$jdk" PATH="$jdk/bin:$PATH"
    break
  fi
done
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"

# javac reads the files to compile from a list. The quotes are for paths with spaces.
sources() { find "$@" -name '*.java' | sed 's/.*/"&"/'; }
compile() { javac --release 17 -encoding UTF-8 -Xlint:all,-options,-serial,-processing,-classfile "$@"; }

"$ROOT/translate/fetch_libs.sh"
LIBS="$ROOT/translate/libs"
JARS="$(printf ':%s' "$LIBS"/jars/*.jar)"

rm -rf "$OUT"
mkdir -p "$OUT/tests"
sources "$ROOT/src" "$ROOT/translate/src" "$ROOT/test" > "$OUT/tests.txt"
compile -classpath "${JARS#:}" -d "$OUT/tests" @"$OUT/tests.txt"
# Little memory on purpose: a large export has to fit in it too.
java -Xmx128m -cp "$OUT/tests$JARS:$LIBS/apk" dev.crossbeat.core.Tests "$ROOT"

# The stand-ins could be wrong about Android, and the real android.jar isn't.
if [ ! -f "$AJAR" ]; then
  echo "Not compiled for Android: there's no android.jar at $AJAR (set ANDROID_JAR)."
  exit 0
fi
mkdir -p "$OUT/android" "$OUT/dex"
sources "$ROOT/src" "$ROOT/translate/src" > "$OUT/sources.txt"
compile -classpath "$AJAR$JARS" -d "$OUT/android" @"$OUT/sources.txt"
echo "Compiled for Android with $AJAR."
if [ ! -x "$BT/d8" ]; then
  echo "Not dexed: there's no d8 in $BT (set BUILD_TOOLS)."
  exit 0
fi
find "$OUT/android" -name '*.class' > "$OUT/classes.txt"
CP=()
for jar in "$LIBS"/jars/*.jar; do CP+=(--classpath "$jar"); done
"$BT/d8" --release --min-api 33 --lib "$AJAR" "${CP[@]}" --output "$OUT/dex" @"$OUT/classes.txt"
echo "Dexed for Android 13: $(($(wc -c < "$OUT/dex/classes.dex"))) bytes."
