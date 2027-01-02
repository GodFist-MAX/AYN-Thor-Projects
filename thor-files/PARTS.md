# How a part of this app is made

The app is built from parts. Each one has packages of its own under `dev.thorfiles` and works with the others only through what this page describes.

## Files of a part

| What | Where |
|---|---|
| Code | `app/java/dev/thorfiles/<package>/` |
| Tests, and small samples for them | `test/java/dev/thorfiles/<package>/`, `test/files/<package>/` |
| Libraries | `libs/<part>.txt`, `libs/licenses/`, `libs/<part>.pro` |
| Lines for the manifest | `app/manifest/<part>.xml` |

Engines import nothing from `android.*`. What needs Android sits in classes of its own.

## Build and test

- `./build.sh` makes `build/thor-files.apk`.
- `./test.sh` runs all tests on a plain JVM, `./test.sh archive.Zip` only those with that in their class or method name. Code that a test uses and that imports `android.*` doesn't compile there.
- `./test.sh --device` runs the same tests on the connected Android device, in `/sdcard`. Do that for everything that touches files, threads or ciphers: Android's shared storage refuses names with `:` or `?`, has no links, and renames in its own way.

A test is a method with `@Test` in a class whose name ends with `Test`. Each one gets a new object and 60 seconds (`@Test(seconds = 300)` for more). `Check` has `that`, `same` and `fails`, `Check.folder()` gives a new empty folder that is deleted afterwards, and `Check.sample("archive/split.z01")` a file from `test/files/`.

`SourceContract` checks what every `FileSource` has to keep to: `writing(source, folder)` and `reading(source, files)`. Call them from a test of your own source.

## Libraries

One line each in `libs/<part>.txt`:

```
name | version | https address of the .jar or .aar | SHA-256 | license | use
```

- `use` is `app` (or left out), `compile` for what Android or another app brings along, or `test`.
- `libs/licenses/<name>.txt` is the license text that the library comes with. Several libraries under Apache-2.0 can share `libs/licenses/Apache-2.0.txt`, with the license column saying `Apache-2.0`. The app shows the texts on its page about libraries, and the build stops when one is missing.
- Two parts may name the same library, but only the same version of it.
- R8 leaves out what nobody uses. Rules for your library go into `libs/<part>.pro`, for example for classes that it finds by name.
- From a .jar, only its classes and `META-INF/services` get into the app. From an .aar, also its native code, assets and resources.

## Manifest

`app/manifest/<part>.xml` is a small manifest of its own. `build.sh` puts what stands outside `<application>` in front of the app's, and what stands inside into it. `<application>` and `</application>` each need a line of their own. A permission that several parts name is written once. Each permission has a comment that says what it is for.

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- To install apps from .apk files. Android asks the user once. -->
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />

    <application>
        <service android:name=".apk.InstallService" android:exported="false" />
    </application>
</manifest>
```

## Storage

Everything that holds files is a `FileSource`. Its comments say exactly what each call does. In short:

- `Sources.hold(id)` finds a source by its id, also after a restart, and keeps it open until you call `Sources.release(source)`. Everything that reads or writes holds its source, and works with the one that `hold` returns. `Sources.get(id)` is only for a short look, such as at its name: the inside of an archive is closed when its last holder lets go.
- `Sources.maker("smb", id -> …)` says which ids a part makes. Making a source opens no connection. A source inside another one, such as an archive in an archive, holds the outer one in its maker and releases it in its `close()`.
- A `Spot` is a source and a path in it. `save()` and `Spot.parse()` turn it into text and back, `hold()` and `release()` do the same as for its source.
- `Volumes.all()` are the device's own volumes, each a source of its own, so a file never moves between volumes inside one source. `Volumes.spot(file)` finds the source and path of a real file, `source.file(path)` the real file of a path.
- A source that shows the inside of a file says so with `inside()`.
- `commit()` returns when the file is on the storage for good: written, its size checked, renamed, and the folder's list written too. Until then it has a name for which `FileSink.isPart(name)` is true. After a crash, such files can be deleted.
- A `SourceException` has a kind and one short sentence for the user. `StoppedException` means that the user stopped the work, so it is shown to nobody.
