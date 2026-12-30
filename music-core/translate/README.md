# Translated and romanized lyrics

`LyricsTranslator` gives each line of a song its translation and its sound in Latin letters. Both happen on the device: Google ML Kit translates, and the dictionary IPADIC knows how Japanese is read.

This folder is separate from the rest of the core because it needs libraries. `fetch_libs.sh` downloads them the first time, checks each file, and lays them out in `libs/`, which stays out of git. After that, builds work offline.

It adds about 12.5 MB to an APK for the Thor. The languages aren't part of that: the app downloads each one when the user asks for it, 31 to 48 MB.

## Use it in an app

One `LyricsTranslator` serves the whole app, and the user has one toggle:

1. **Show the toggle** only when `useful` says so. It's false when there's nothing to show, such as for lyrics that are already in the target language.
2. **When it's on,** call `translate`, and show each line's `romanization` and `translation` under the original. Interrupt its thread when the song changes.
3. **When `missing` isn't empty,** ask first, with each language's name and size, and then call `download` for each. Until they're there, `translate` gives only the romanization.
4. **In the settings,** let the user pick the target language from `languages`, and list the `models` with their sizes and a way to delete them. While that page is open, ask for `models` about once a second to show how far a download is.

Everything except `credit` and `notice` may wait for the disk or for a model, so it stays off the main thread.

**Google's terms ask for this** ([translation](https://developers.google.com/ml-kit/language/translation/translation-terms), [attribution](https://docs.cloud.google.com/translate/attribution)):

- The badge `CREDIT_IMAGE` right at translated lines, unchanged and with nothing over it. It's white, for a dark background. `credit()` says the same in words, for a screen reader.
- A button that says "Translate with Google".
- `notice()` in the settings. It also says [what Google gets](../README.md#privacy).
- A line in the app's README that Google Translate powers the translations, with a link to [Cloud Translation](https://cloud.google.com/translate).
- No permanent copies. The core keeps the last 500 songs, each for 30 days.
- Only apps for "smartphones, tablets, and laptop and desktop computers", and embedded devices such as TVs only with Google's written permission. A handheld like the Thor isn't named on either side.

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

## How lyrics are written in Latin letters

| Script | How |
|---|---|
| Japanese | Hepburn with long vowels, as in *Tōkyō*. The words around a character decide how it's read |
| Korean | Revised Romanization, as it's said: 백마 is *baengma* |
| Chinese | Pinyin with tones |
| Cyrillic | By the language: Russian, Ukrainian, Belarusian, Bulgarian, Macedonian, and Serbian |
| Greek, Georgian, and the scripts of Hindi, Marathi, Gujarati, Punjabi, Bengali, Tamil, Telugu, Kannada, and Malayalam | Android's own transliteration, made easier to read |

Of 20,000 everyday Japanese sentences, 94% came out right as a whole, and 98% of the words with kanji. Of 12,700 Chinese ones it was 92%, and 99% of the syllables.

## Limits

- **How good it is:** Google made ML Kit's translation for casual and simple text. It sees one line at a time, so a sentence over two lines suffers.
- **Between two languages other than English,** ML Kit goes through English and needs both models.
- **Readings only the singer knows:** a word that's sung in another way than it's usually read gets the usual reading.
- **Not in Latin letters:** Arabic, Persian, Urdu, Hebrew, and Thai. Their spelling alone doesn't say how they sound.
- **Telling the language** works by letters and everyday words. With everyday sentences in place of lyrics, it was right for 99.9% of the lines when a song had 30, and for 98.3% when it had 5. Languages that ML Kit doesn't have can pass for a related one, such as Kazakh for Russian.
- **Without a connection** a download waits. Android goes on with it by itself, sometimes a minute after the connection is back.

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
