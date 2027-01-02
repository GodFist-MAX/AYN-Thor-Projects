#!/bin/bash
# Fetches the libraries that libs/*.txt name, each at a fixed version and checked by its SHA-256. build.sh and test.sh
# run it, and both read what it leaves in libs/out, which git ignores:
#   app.jars            what goes into the app, one path in each line
#   compile.classpath   what the app is compiled against, without android.jar
#   test.classpath      what the tests run with
#   aars.txt            folders of unpacked .aar files, for their native code, assets and resources
#   assets/             the list of libraries and their license texts, for the app's own page about them
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
OUT="$ROOT/libs/out"
mkdir -p "$OUT/files" "$OUT/aar"
# The lists are written beside the old ones first, so that a build and a test can run at the same time.
NEW="$OUT/new.$$"
trap 'rm -rf "$NEW"' EXIT
mkdir -p "$NEW/assets/licenses"

sha() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1" | cut -c1-64; else sha256sum "$1" | cut -c1-64; fi
}

: > "$NEW/all.tsv"
for list in "$ROOT"/libs/*.txt; do
  [ -e "$list" ] || continue
  awk -F'|' -v part="$(basename "$list" .txt)" '
    /^[[:space:]]*(#|$)/ { next }
    {
      for (i = 1; i <= NF; i++) gsub(/^[[:space:]]+|[[:space:]]+$/, "", $i)
      use = NF > 5 && $6 != "" ? $6 : "app"
      if (NF < 5 || NF > 6 || $1 == "" || $2 == "" || $3 !~ /^https:\/\/.*\.(jar|aar)$/ || length($4) != 64 || $5 == "" || use !~ /^(app|compile|test)$/) {
        print "libs/" part ".txt, line " FNR ": wanted name | version | https address of a .jar or .aar | SHA-256 | license | app, compile or test" > "/dev/stderr"
        exit 1
      }
      print $1 "\t" $2 "\t" $3 "\t" tolower($4) "\t" $5 "\t" use "\t" part
    }' "$list" >> "$NEW/all.tsv"
done

# Two parts may use one library, but only the same version of it.
awk -F'\t' '
  $1 in version {
    if (version[$1] != $2 || sum[$1] != $4) {
      print "libs/" part[$1] ".txt and libs/" $7 ".txt want different versions of " $1 ": " version[$1] " and " $2 > "/dev/stderr"
      bad = 1
      exit 1
    }
    if ($6 == "app" || use[$1] == "test") use[$1] = $6
    next
  }
  { version[$1] = $2; address[$1] = $3; sum[$1] = $4; license[$1] = $5; use[$1] = $6; part[$1] = $7; order[++n] = $1 }
  END {
    if (!bad) for (i = 1; i <= n; i++) { k = order[i]; print k "\t" version[k] "\t" address[k] "\t" sum[k] "\t" license[k] "\t" use[k] "\t" part[k] }
  }' "$NEW/all.tsv" > "$NEW/list.tsv"

: > "$NEW/app.jars"; : > "$NEW/compile.jars"; : > "$NEW/test.jars"; : > "$NEW/aars.txt"; : > "$NEW/assets/libraries.txt"
while IFS=$'\t' read -r name version address sum license use part; do
  file="$OUT/files/$name-$version.${address##*.}"
  if [ ! -f "$file" ] || [ "$(sha "$file")" != "$sum" ]; then
    echo "fetching $name $version"
    curl -fsSL --retry 3 -o "$NEW/file" "$address"
    got="$(sha "$NEW/file")"
    if [ "$got" != "$sum" ]; then
      echo "$name $version from $address has the SHA-256 $got, but libs/$part.txt says $sum." >&2
      exit 1
    fi
    mv -f "$NEW/file" "$file"
  fi
  case "$file" in
    *.aar)
      folder="$OUT/aar/$name-$version"
      if [ ! -f "$folder/.done" ]; then
        rm -rf "$folder"
        mkdir -p "$folder"
        unzip -q -o "$file" -d "$folder"
        touch "$folder/.done"
      fi
      jars="$(find "$folder" -name '*.jar' | sort)"
      # Only these two are code for the app. Others, such as lint.jar or one in assets/, are not.
      jars="$(ls "$folder"/classes.jar "$folder"/libs/*.jar 2>/dev/null || true)"
      if [ "$use" = app ]; then echo "$folder" >> "$NEW/aars.txt"; fi ;;
    *) jars="$file" ;;
  esac
  if [ -n "$jars" ]; then
    echo "$jars" >> "$NEW/test.jars"
    if [ "$use" != test ]; then echo "$jars" >> "$NEW/compile.jars"; fi
    if [ "$use" = app ]; then echo "$jars" >> "$NEW/app.jars"; fi
  fi
  if [ "$use" = app ]; then
    text="$ROOT/libs/licenses/$name.txt"
    if [ ! -f "$text" ]; then text="$ROOT/libs/licenses/$license.txt"; fi
    if [ ! -f "$text" ]; then
      echo "$name has no license text. Put the one that it comes with into libs/licenses/$name.txt." >&2
      exit 1
    fi
    cp "$text" "$NEW/assets/licenses/"
    printf '%s\t%s\t%s\t%s\n' "$name" "$version" "$license" "$(basename "$text")" >> "$NEW/assets/libraries.txt"
  fi
done < "$NEW/list.tsv"

paste -s -d: "$NEW/compile.jars" > "$NEW/compile.classpath"
paste -s -d: "$NEW/test.jars" > "$NEW/test.classpath"
for f in app.jars compile.classpath test.classpath aars.txt; do mv -f "$NEW/$f" "$OUT/$f"; done
rm -rf "$OUT/assets"
mv "$NEW/assets" "$OUT/assets"
