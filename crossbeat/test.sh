#!/bin/bash
# Runs CrossBeat's tests on a plain JVM, with stand-ins for Android's classes and with made-up data only.
# It needs the JDK, the android.jar, and the music core that build.sh uses, and no build-tools or device. The first run
# downloads the libraries for translated lyrics, as build.sh does.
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

for jdk in "${JAVA_HOME_17:-}" "$(tool xmb-launcher/tools/jdk/Contents/Home)" "${JAVA_HOME:-}"; do
  if [ -n "$jdk" ] && [ -x "$jdk/bin/javac" ]; then
    export JAVA_HOME="$jdk" PATH="$jdk/bin:$PATH"
    break
  fi
done
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"
if [ ! -f "$AJAR" ]; then echo "There's no android.jar at $AJAR (set ANDROID_JAR)." >&2; exit 1; fi
OUT="$ROOT/build/tests"
ANDROID_JAR="$AJAR" bash "$CORE/translate/fetch_libs.sh"
LIBS="$(printf ':%s' "$CORE"/translate/libs/jars/*.jar)"

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/app" "$OUT/core-fakes" "$OUT/fakes" "$OUT/tests"

# build.sh gets the resource IDs from aapt2. Here any numbers do.
{
  echo "package dev.crossbeat.music;"
  echo "final class R { static final class drawable {"
  grep -rhoE 'R\.drawable\.[a-z0-9_]+' app/java | sort -u | awk -F. '{ print "static final int " $3 " = " NR ";" }'
  echo "} }"
} > "$OUT/gen/R.java"

# compile <folder> <classpath> <source folders>
compile() {
  local out="$1" path="$2"
  shift 2
  find "$@" -name '*.java' | sed 's/.*/"&"/' > "$out.txt"
  javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -classpath "$path" -d "$out" @"$out.txt"
}
# The app is compiled against Android itself and runs with the stand-ins in front of it, so one that differs from
# Android fails. What has no stand-in throws "Stub!".
compile "$OUT/app" "$AJAR$LIBS" "$CORE/src" "$CORE/translate/src" app/java "$OUT/gen"
compile "$OUT/core-fakes" "$AJAR" "$CORE/test/fakes"
compile "$OUT/fakes" "$OUT/core-fakes:$AJAR" test/fakes
RUN="$OUT/fakes:$OUT/core-fakes:$OUT/app:$AJAR$LIBS"
compile "$OUT/tests" "$RUN" test/dev
java -cp "$OUT/tests:$RUN" dev.crossbeat.music.Tests
