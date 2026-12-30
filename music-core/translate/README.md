# Translated and romanized lyrics

`LyricsTranslator` gives each line of a song its translation and its sound in Latin letters. Both happen on the device: Google ML Kit translates, and the dictionary IPADIC knows how Japanese is read.

This folder is separate from the rest of the core because it needs libraries. `fetch_libs.sh` downloads them the first time, checks each file, and lays them out in `libs/`, which stays out of git. After that, builds work offline.

It adds about 12.5 MB to an APK for the Thor. The languages aren't part of that: the app downloads each one when the user asks for it, 31 to 48 MB.

## Use it in an app's build.sh

After `$CORE`, `$BT`, and `$AJAR` are set:

```bash
# What translates and romanizes lyrics. The first time, this downloads it.
BUILD_TOOLS="$BT" ANDROID_JAR="$AJAR" bash "$CORE/translate/fetch_libs.sh"
LYRICS="$CORE/translate/libs"
```

Then six steps of the build get something from there:

```bash
# 1. aapt2: the resources
"$BT/aapt2" compile --dir "$LYRICS/res" -o "$OUT/lyrics-res.zip"
"$BT/aapt2" link …  -A "$LYRICS/assets" --extra-packages com.google.mlkit.nl.translate:com.google.android.gms.common \
  -A app/assets "$OUT/res.zip" "$OUT/lyrics-res.zip" --auto-add-overlay
# 2. the sources
find "$CORE/src" "$CORE/translate/src" app/java "$OUT/gen" -name '*.java' | sed 's/.*/"&"/' > "$OUT/sources.txt"
# 3. javac: the libraries' classes
javac … -classpath "$AJAR$(printf ':%s' "$LYRICS"/jars/*.jar)" …
# 4. d8: the libraries, already dexed
"$BT/d8" …  @"$OUT/classes.txt" "$LYRICS/dex/classes.dex"
# 5. every dex file, in case it's more than one
( cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes*.dex )
# 6. ML Kit's native library and the Japanese dictionary, before zipalign
( cd "$LYRICS/apk" && zip -q -r "$OUT/unsigned.apk" lib org )
```

A test that compiles the app without building it needs steps 2 and 3.

**In an emulator on a PC:** build with `LYRICS_ABIS="arm64-v8a x86_64" ./build.sh`, so that ML Kit's native library is there for a PC's processor too. The ARM version crashed in the Android 13 emulator we tried, which translates ARM code.

## Add it to the app's manifest

Two permissions:

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
```

And inside `<application>`:

```xml
<!-- Google ML Kit, for translated lyrics (music-core/translate). It starts when the app calls it. -->
<service android:name="com.google.mlkit.common.internal.MlKitComponentDiscoveryService" android:exported="false">
    <meta-data android:name="com.google.firebase.components:com.google.mlkit.common.internal.CommonComponentRegistrar" android:value="com.google.firebase.components.ComponentRegistrar" />
    <meta-data android:name="com.google.firebase.components:com.google.mlkit.nl.translate.NaturalLanguageTranslateRegistrar" android:value="com.google.firebase.components.ComponentRegistrar" />
</service>
<service android:name="com.google.android.datatransport.runtime.backends.TransportBackendDiscovery" android:exported="false">
    <meta-data android:name="backend:com.google.android.datatransport.cct.CctBackendFactory" android:value="cct" />
</service>
<service android:name="com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />
<receiver android:name="com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver" android:exported="false" />
<meta-data android:name="com.google.android.gms.version" android:value="@integer/google_play_services_version" />
```

ML Kit's own manifest also has a provider, `MlKitInitProvider`, that starts it with the app. It's left out on purpose: the core starts ML Kit itself, and only when it's needed.

## Libraries and their licenses

| What | Version | License |
|---|---|---|
| [ML Kit's translation](https://developers.google.com/ml-kit/language/translation) | 17.0.3 | [ML Kit terms](https://developers.google.com/ml-kit/terms). Not open source |
| Google Play services' client libraries | base 18.5.0, basement 18.4.0, tasks 18.2.0 | [Android SDK license](https://developer.android.com/studio/terms) |
| Firebase's and Google's transport libraries, AndroidX, OkHttp, Okio, javax.inject | in `fetch_libs.sh` | Apache License 2.0 |
| [Apache Lucene](https://lucene.apache.org)'s Kuromoji, only what reads the dictionary | 8.11.4 | Apache License 2.0 |
| The dictionary mecab-ipadic, in Lucene's format | 2.7.0-20070801 | Its own, from NAIST and ICOT: free to pass on with its notice |
| Google's badge "translated by Google" in `assets/`, unchanged | | [Google's attribution rules](https://docs.cloud.google.com/translate/attribution) |

Their notices are in the APK, in `assets/lyrics/licenses.txt`.
