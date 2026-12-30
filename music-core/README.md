# Music core

The shared music logic of [CrossBeat](../crossbeat) and [Crosswave](../crosswave-launcher): tracks and the play queue, the TikTok import, the radio, YouTube, and the client for optional music extensions. It has no screens, services, or activities; those belong to each app.

It's plain Java for Android 13 (API 33) without any library, in the package `dev.crossbeat.core`. Nothing here is prebuilt: each app compiles these sources together with its own.

## Use it in an app's build.sh

The app folders are also built on their own, outside the repository. So `build.sh` looks for the core in `$MUSIC_CORE`, then next to the app's folder, then in `~/music-core` and `~/Documents/music-core`. After `cd "$(dirname "$0")"`, add:

```bash
# The shared music core: $MUSIC_CORE, next to this folder (links resolved), or in ~ or ~/Documents.
music_core() {
  local d
  for d in "${MUSIC_CORE:-}" "$(pwd -P)/../music-core" "$HOME/music-core" "$HOME/Documents/music-core"; do
    if [ -n "$d" ] && [ -d "$d/src/dev/crossbeat/core" ]; then (cd "$d" && pwd -P); return; fi
  done
  echo "music-core wasn't found. Put it next to this folder, or set MUSIC_CORE to where it is." >&2
  return 1
}
CORE="$(music_core)"
```

Then give its sources to javac with the app's own. The quotes keep a path with spaces in one piece:

```bash
find "$CORE/src" app/java "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
```

A missing core stops the build with that message.
