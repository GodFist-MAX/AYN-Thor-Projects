#!/bin/bash
# Puts the parts' lines into the app's manifest: manifest.sh AndroidManifest.xml [part.xml ...]
# A part's file is a small manifest of its own: what stands outside its <application> goes in front of the app's, what
# stands inside goes into it. <application> and </application> each have a line of their own there. A permission that
# several parts ask for is written once.
set -euo pipefail
MAIN=$1
shift
FILES=
for f in "$@"; do
  if [ -f "$f" ]; then FILES="$FILES $f"; fi
done

# shellcheck disable=SC2086 # The names of the parts have no spaces.
awk -v main="$MAIN" '
  function again(line) {
    gsub(/[[:space:]]/, "", line)
    return line ~ /^<uses-[a-z-]+[^>]*\/>$/ && seen[line]++
  }
  FILENAME != main {
    if (FNR == 1) where = "before"
    if (/<manifest/) where = "head"
    if (where == "before") next
    if (where == "head") { if (/>/) where = "outside"; next }
    if (/<application/) { where = "inside"; next }
    if (/<\/application>/) { where = "outside"; next }
    if (/<\/manifest>/) { where = "before"; next }
    if (where == "inside") inside = inside $0 "\n"
    else outside[++n] = $0
    next
  }
  /<application/ { for (i = 1; i <= n; i++) if (!again(outside[i])) print outside[i] }
  /<\/application>/ { printf "%s", inside }
  !again($0) { print }
' $FILES "$MAIN"
