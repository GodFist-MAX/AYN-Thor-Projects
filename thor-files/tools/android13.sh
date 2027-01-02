#!/bin/bash
# Names what an app uses and Android 13 doesn't have, and fails if there is anything: android13.sh <file.apk>
# build.sh runs it. The compiler knows Java 17 and Android 15, so a newer call builds, and the app breaks on the device
# as soon as somebody gets there. What may stay has a line in android13.txt, with the reason.
# It can't see what is looked up by name, nor constants, because the compiler puts in their values.
set -euo pipefail
APK="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
cd "$(dirname "$0")/.."
. tools/jdk.sh
BT="${BUILD_TOOLS:-$(tool thor-naruto/tools/android-37.0)}"
AJAR="${ANDROID_JAR:-$(tool xmb-launcher/tools/android-35/android.jar)}"

# What apps may use on Android 13, from Google's SDK. The SHA-256 is that of the android.jar in the .zip.
ADDRESS=https://dl.google.com/android/repository/platform-33-ext3_r03.zip
SUM=fd628aa21321859a9035c6aae4b084b7d3fdb3f230be5cd5ec76541e32f7c963
API="$PWD/libs/out/android-33.jar"

NEW="$PWD/libs/out/check.$$"
trap 'rm -rf "$NEW"' EXIT
mkdir -p "$NEW"

sha() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1" | cut -c1-64; else sha256sum "$1" | cut -c1-64; fi
}

if [ ! -f "$API" ] || [ "$(sha "$API")" != "$SUM" ]; then
  echo "fetching the API of Android 13"
  curl -fsSL --retry 3 -o "$NEW/sdk.zip" "$ADDRESS"
  unzip -p "$NEW/sdk.zip" android-13/android.jar > "$NEW/android.jar"
  got="$(sha "$NEW/android.jar")"
  if [ "$got" != "$SUM" ]; then
    echo "The android.jar from $ADDRESS has the SHA-256 $got, but tools/android13.sh says $SUM." >&2
    exit 1
  fi
  mv -f "$NEW/android.jar" "$API"
fi

classes() { unzip -Z1 "$1" | sed -n 's/\.class$//p' | LC_ALL=C sort; }
classes "$AJAR" > "$NEW/now.txt"
classes "$API" > "$NEW/then.txt"
LC_ALL=C comm -23 "$NEW/now.txt" "$NEW/then.txt" > "$NEW/newer.txt"

# Goes through the code in $NEW/dex and writes down what Android 13 lacks and android13.txt doesn't name.
check() {
  sources=()
  for f in "$NEW"/dex/*.dex; do sources+=(--source "$f"); done
  if ! java -cp "$BT/lib/d8.jar" com.android.tools.r8.tracereferences.TraceReferences --check \
    --map-diagnostics:MissingDefinitionsDiagnostic error warning --lib "$API" "${sources[@]}" > "$NEW/missing.txt" 2>&1; then
    cat "$NEW/missing.txt" >&2
    return 1
  fi
  # Two things it doesn't name. Where the app extends, implements or catches a newer class of Android, R8 puts an empty
  # class of that name into the app.
  "$BT/dexdump" "$NEW"/dex/*.dex | LC_ALL=C sed -n "s/^  Class descriptor  : 'L\(.*\);'\$/\1/p" | LC_ALL=C sort > "$NEW/own.txt"
  LC_ALL=C comm -12 "$NEW/own.txt" "$NEW/newer.txt" | sed 's/^/Missing class /' | tr / . >> "$NEW/missing.txt"
  LC_ALL=C comm -23 "$NEW/own.txt" "$NEW/newer.txt" | tr / . >> "$NEW/app.txt"
  # And for Java 17 these return a MappedByteBuffer. On Android 13 only those of ByteBuffer are there.
  for m in 'position(int)' 'limit(int)' 'mark()' 'reset()' 'clear()' 'flip()' 'rewind()' 'slice()' 'duplicate()' 'compact()'; do
    echo "Look for method java.nio.MappedByteBuffer java.nio.MappedByteBuffer.$m" >> "$NEW/missing.txt"
  done

  # dexdump shows where each of them stands. It leaves out annotations, and Android doesn't mind a missing class there.
  # It writes half a million lines. Some kinds of awk take seconds for one pattern on all of them, but not for index().
  "$BT/dexdump" -d -n "$NEW"/dex/*.dex | LC_ALL=C awk '
    function trim(s) { gsub(/^[ \t]+|[ \t]+$/, "", s); return s }
    function quoted(line,  part) { split(line, part, "\047"); return part[2] }
    # How dex code writes a type of Java, and back.
    function dex(type,  dims) {
      while (sub(/\[\]$/, "", type)) dims = dims "["
      if (type in short) return dims short[type]
      gsub(/\./, "/", type)
      return dims "L" type ";"
    }
    function java(type) { type = substr(type, 2, index(type, ";") - 2); gsub("/", ".", type); return type }
    function look(code, name, class) {
      names[code] = name
      owner[code] = class
      if (!(class in known)) { known[class]; kind[++kinds] = dex(class) }
    }
    # Whether a name is that of a class or package, or belongs to it.
    function within(name, whole) { return index(name, whole) == 1 && substr(name, length(whole) + 1, 1) !~ /[A-Za-z0-9_]/ }
    function allowed(name, place,  i, k, n, part) {
      n = split(name, part, /[(), ]+/)
      for (i = 1; i <= rules; i++) if (within(place, where[i])) for (k = 1; k <= n; k++) if (within(part[k], what[i])) return 1
      return 0
    }
    function say(place, code) {
      print "  " place inside "  uses  " names[code] (owner[code] == "java.nio.MappedByteBuffer" ? "  (a variable of the type ByteBuffer helps)" : "")
    }
    # R8 moves newer calls into small methods that several classes share, and method references into small classes that
    # they share as well. So this goes back to who uses those. With a shared class it can be any of them.
    function tell(holder, code,  i, n, user, all, place, places) {
      if ((holder, code) in told) return
      told[holder, code]
      n = split(users[holder], user, " ")
      if (holder in small && n) { for (i = 1; i <= n; i++) tell(user[i], code); return }
      if (!(holder in made) || !n) { user[1] = holder; n = 1 }
      all = 1
      for (i = 1; i <= n; i++) {
        place = java(user[i])
        if (!allowed(names[code], place)) all = 0
        sub(/[$].*/, "", place)
        if (!index(" " places " ", " " place " ")) places = places (places == "" ? "" : " or ") place
      }
      if (!all) say(places, code)
    }
    BEGIN {
      split("void V boolean Z byte B short S char C int I long J float F double D", part, " ")
      for (i = 1; i < 18; i += 2) short[part[i]] = part[i + 1]
    }

    step == 1 { own[$0]; next }

    step == 2 && /^[ \t]*(#|$)/ { next }
    step == 2 {
      if (split($0, part, "|") != 3 || trim(part[1]) == "" || trim(part[2]) == "" || trim(part[3]) == "") {
        print "tools/android13.txt, line " FNR ": wanted what | where | why" > "/dev/stderr"
        bad = 1
        exit 1
      }
      what[++rules] = trim(part[1])
      where[rules] = trim(part[2])
      next
    }

    # "Missing class a.B", "Missing field int a.B.c" or "Missing method void a.B.c(int, d.E)", and then a place.
    step == 3 {
      from = $0
      sub(/^.*[(]referenced from: /, "", from)
      sub(/( and [0-9]+ other|[()]).*/, "", from)
      sub(/^.* /, "", from)
      sub(/ [(]referenced from: .*/, "")
      sure = /Missing/
      if (sub(/^.*Missing class /, "")) {
        gone[$0]
        # What the app starts later may use the classes of the app.
        if (!($0 in own)) { empty[dex($0)]; look(dex($0), $0, $0) }
      }
      else if (sub(/^.*(Missing|Look for) (method|field) /, "")) {
        type = $1
        name = substr($0, length(type) + 2)
        open = index(name, "(")
        end = open ? open - 1 : length(name)
        for (dot = end; substr(name, dot, 1) != "."; dot--);
        code = dex(substr(name, 1, dot - 1)) "." substr(name, dot + 1, end - dot) ":"
        if (open) {
          n = split(substr(name, open + 1, length(name) - open - 1), part, ", ")
          code = code "("
          for (i = 1; i <= n; i++) code = code dex(part[i])
          code = code ")"
        }
        code = code dex(type)
        look(code, name, substr(name, 1, dot - 1))
        if (sure) must[code] = from
      }
      next
    }

    # The rest is from dexdump. "class" and "holder" say where a line stands, "made" has the classes that R8 made, "small"
    # its methods in them that take newer calls, and "users" who names such a class or method.
    { start = substr($0, 1, 12) }
    start == "  Class desc" { class = holder = quoted($0); next }
    start == "  Access fla" { if (index($0, "SYNTHETIC")) made[class]; next }
    start == "      name  " { name = quoted($0); next }
    !index($0, ";") { next }
    start == "      type  " {
      holder = class
      if (class in made && name ~ /^m([$][0-9]+)?$/) { holder = class "." name ":" quoted($0); small[holder] }
    }
    index($0, "$") && match($0, /L[^ ;]*[$][A-Za-z]*[0-9]+;([.]m([$][0-9]+)?:[^ ]+)?/) {
      used = substr($0, RSTART, RLENGTH)
      if (index(used, class) != 1 && !((holder, used) in seen)) { seen[holder, used]; users[used] = users[used] " " holder }
    }
    {
      for (i = 1; i <= kinds && !index($0, kind[i]); i++);
      if (i > kinds || class in empty) next
      for (code in names) if (index($0, code)) {
        found[code]
        # A newer class is named once, and not each of its methods.
        if (names[code] == owner[code] || !(owner[code] in gone)) uses[holder, code]
      }
    }

    END {
      if (bad) exit 1
      for (u in uses) { split(u, part, SUBSEP); tell(part[1], part[2]) }
      # What the code does not show, such as a newer constant in an annotation, stands where TraceReferences says.
      for (code in must) if (!(code in found || owner[code] in gone || allowed(names[code], must[code]))) say(must[code], code)
    }' inside="${1:+ (in $1)}" step=1 "$NEW/app.txt" step=2 tools/android13.txt step=3 "$NEW/missing.txt" step=4 - \
    | LC_ALL=C sort -u >> "$NEW/result.txt"
}

: > "$NEW/app.txt"; : > "$NEW/result.txt"
unzip -q "$APK" 'classes*.dex' -d "$NEW/dex"
check
# An app can bring more code that it starts later, such as a .jar in its assets.
unzip -Z1 "$APK" | grep -E '\.(dex|jar|apk|zip)$' | grep -vE '^classes[0-9]*\.dex$' > "$NEW/inside.txt" || true
while read -r name; do
  rm -rf "$NEW/dex"
  mkdir "$NEW/dex"
  unzip -p "$APK" "$name" > "$NEW/inside"
  case "$name" in
    *.dex) mv "$NEW/inside" "$NEW/dex/classes.dex" ;;
    *) unzip -q "$NEW/inside" 'classes*.dex' -d "$NEW/dex" >/dev/null 2>&1 || continue ;;
  esac
  check "$name"
done < "$NEW/inside.txt"

if [ -s "$NEW/result.txt" ]; then
  echo "Android 13 doesn't have all that the app uses, and it would break there:" >&2
  cat "$NEW/result.txt" >&2
  echo "Use something older. If Android 13 never gets to that place, add a line with the reason to tools/android13.txt." >&2
  exit 1
fi
