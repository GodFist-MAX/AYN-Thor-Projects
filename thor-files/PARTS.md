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

- `TEST_AT=/storage/1234-ABCD ./test.sh --device DeviceSource` runs them on an SD card. Cards and USB drives have FAT32 or exFAT, which keep no exact times and no upper and lower case apart. FAT32 takes no file of 4 GB or more.

A test is a method with `@Test` in a class whose name ends with `Test`. Each one gets a new object and 60 seconds (`@Test(seconds = 300)` for more). `Check` has `that`, `same` and `fails`, `Check.folder()` gives a new empty folder that is deleted afterwards, and `Check.sample("archive/split.z01")` a file from `test/files/`.

`SourceContract` checks what every `FileSource` has to keep to: `writing(source, folder)` and `reading(source, files)`. Call them from a test of your own source.

Android 13 lacks some of what Java 17 and Android 15 have, and code that uses it compiles all the same. So before `build.sh` signs the app, `tools/android13.sh` names each such class, method and field in it and in its libraries, and the build fails. What may stay has a line with the reason in `tools/android13.txt`. What the code looks up by name doesn't show there.

## Joining in

A part has one class that says what it adds: `dev.thorfiles.<package>.<Name>Part`, named in the list `PARTS` in `app/Registry.java`. It is found by that name, so a build without the part still works. `dev/java/dev/thorfiles/gallery/` is a complete small part with one of everything. `DEV=1 ./build.sh` puts it into the app, as the tool "Gallery".

```java
public final class ArchivePart implements Part {
    @Override
    public void register(Registry r) {
        r.sources("zip", ZipSource::new);
        r.folderFile(new Archives());
        r.action(Action.onItems("archive.pack", "Pack", Icons.PACK).group(Action.Group.MAKE).run(Packing::ask));
        r.settings(new ArchiveSettings());
    }
}
```

`register` runs when the process starts, also when only a service or a receiver of yours runs, without any activity. It opens nothing and asks nothing. Everything below works from then on.

| Call on `Registry` | Adds |
|---|---|
| `action(Action)` | An entry in the menus and the tool bar, with a button and a key if it has one. The first one of the group `MAKE` that fits is also the button of an empty folder |
| `places(PlaceGroup)` | A group in the list of places, such as servers, with its own "Add…" |
| `sources(prefix, maker)` | The sources whose ids start with `prefix:` or `prefix-` |
| `opener(Opener)` | A way to open files, for a tap and for "Open as…" |
| `folderFile(FolderFile)` | Files that open like a folder |
| `thumbs(ThumbMaker)` | Small pictures of files. The core keeps them |
| `tool(Tool)` | A screen that belongs to no file, listed below the places |
| `settings(SettingsPage)` | A page in the settings |
| `solver(prefix, Solver)` | The question that helps when a source is `LOCKED` or wants `SIGN_IN` |
| `dress(prefix, Dress)` | Other icons and second lines for the source's own folders |
| `life(Life)` | News when the app shows, doesn't show any more, and when the displays go dark |
| `jobs(Jobs)`, `sizes(Sizes)` | The queue for everything that changes files, and the sizes of folders |
| `gate(Gate)` | The lock of the whole app |
| `remover(Remover)` | The last step of a move into a private place |
| `helper(Helper)` | A way into folders that Android keeps closed |

Ids (`"archive.pack"`, `"view.image"`) never change, because settings and tool bars keep them. Nothing outside a part uses its classes. What others need from it goes through the registry, through `Deck`, or through `Events`.

## Threads

- Views, screens, overlays, `Deck` and the registry belong to the main thread. Where a comment says "from any thread", it means it.
- `Work.run(stop -> …, result -> …, error -> …)` does something in the background and comes back to the main thread. It returns a switch that stops it. `Say::failed` is a good third argument: it shows the sentence of a `SourceException` and nothing for `StoppedException`.
- `Deck.ask(source, () -> source.list(…), stop)` in the background makes a call to a source and, if the source is locked or signed out, asks the user and makes it again.
- An `Opener` gets a file that can be read: for a file in an archive that needs a password, the app has asked for it before `open` is called, and also before another app gets the file. Neighbours in `Opening.around` can still be locked when an archive has more than one password.

## Storage

Everything that holds files is a `FileSource`. Its comments say exactly what each call does. In short:

- `Sources.hold(id)` finds a source by its id, also after a restart, and keeps it open until you call `Sources.release(source)`. Everything that reads or writes holds its source, and works with the one that `hold` returns. `Sources.get(id)` is only for a short look, such as at its name: the inside of an archive is closed when its last holder lets go.
- `Sources.maker("smb", id -> …)` says which ids a part makes. Making a source opens no connection. A source inside another one, such as an archive in an archive, holds the outer one in its maker and releases it in its `close()`.
- A `Spot` is a source and a path in it. `save()` and `Spot.parse()` turn it into text and back, `hold()` and `release()` do the same as for its source.
- `Volumes.all()` are the device's own volumes, each a source of its own, so a file never moves between volumes inside one source. `Volumes.spot(file)` finds the source and path of a real file, `source.file(path)` the real file of a path.
- A card or a drive that is pulled out is gone from `Volumes.all()`, and the screens with a file of it close.
- A source that shows the inside of a file says so with `inside()`, and has the file in its id: `"archive:" + file.save()`. `spot.isIn(source id)` is true for everything in a source, also in an archive that lies there.
- `commit()` returns when the file is on the storage for good: written, its size checked, renamed, and the folder's list written too. Until then it has a name for which `FileSink.isPart(name)` is true. After a crash, such files can be deleted.
- A `SourceException` has a kind and one short sentence for the user. `StoppedException` means that the user stopped the work, so it is shown to nobody.
- An archive hands on what the source around it throws. When the vault around it is locked, that is the vault's `LOCKED`, and the app then asks for the vault's password and not for the archive's.

### Files that get another path

`Events.moved(source, from, toSource, to)` comes after a file or folder was renamed or moved in the app. `Spot.moved(saved, …)` with the same four gives the new text for a `save()` from before, also for a file in the folder and for what is in an archive there. So whoever remembers a place keeps it:

```java
@Override
public void moved(String source, String from, String toSource, String to) {
    last = Spot.moved(last, source, from, toSource, to);
}
```

A place that lies in a private source now must not be written down any more.

### A source with its own folder on the device

A vault keeps its encrypted files in a folder that the user can see, rename and move like any other. `keptIn()` names that folder, and `Sources.keptIn(folder)` finds the open sources that have theirs in a folder or anywhere below it. What is changed in an open vault while its folder is on the way would be lost. So the queue does this, with each source that it finds:

1. Before the folder, or one above it, is renamed, moved, put into the trash or brought back, it calls `lock(stop)`. That waits for work that holds `busy()`, and then nobody can unlock the source again.
2. It does its work, and tells `Events.moved`.
3. It closes what `lock` returned. The source stays locked until the user unlocks it, now from its new place.

It never copies or moves such a folder into the source that keeps its files there.

## Panes

`Deck.front()` is the pane in use and `Deck.other()` the one across. A `Pane` says where it is, what is in it and what is marked, and can `go` somewhere. `Deck.show(folder)` and `Deck.showItem(file)` close all screens and go there.

The pane in use is the one that was touched last or that has the ring. Everything around the panes, such as the tool bar, menus and boxes, acts on it and never changes it, whichever display they are on. An action therefore works with its `Pick` and not with the display that was touched. While a screen lies over the pane in use, the tools are for the other one.

A pane never asks for a password by itself. After a start, and after a lock, it says "Locked" with a button, and the question comes when the user presses it or goes there.

An `Action` gets a `Pick`: the source, the folder, the chosen items, and with `other` the folder of the pane across. Without marks, the chosen item is the one with the ring. After a touch nobody can see which one that is, so the pick has none until the ring shows again. `when` decides whether it shows, from what is in the pick alone, because it is asked all the time.

Whatever changes files goes through `Registry.get().jobs()`. It asks about conflicts, shows its progress, can undo, and tells the panes. Only what a file means to your part alone, such as saving a text, is written directly. Call `Events.changed(source id, folder)` after that.

- Ask the registry for it each time, also inside the part that made it. A copy that starts there shows how the files move from one pane to the other.
- A job that leaves a file out and goes on says so with `Progress.problem(spot, why)`.
- After a job of a part that ended well, the queue says nothing. The part knows best what came out of it, and says it.
- When `list` hands over items and then throws `DAMAGED`, the pane keeps what it got, and the folder counts as shown. What is wrong belongs into `notes`.
- `Thumbs.get(source, item, pixels, then)` is the small picture of a file, or null until `then` runs. Those of private files stay in memory. For files on servers there are some only if the user wants them.

- For a folder that Android keeps closed, the pane asks the `Helper`. With a source from `forPath` it goes on there, and without one it shows `advice`.

The tool bar holds the actions that the user picked, by their ids. `brief("Move")` is the word under the icon. The button at its left end says for which pane the tools are, and the icons have the color of that pane.

## Screens

A `Screen` covers the panes. `Deck.open(screen)` shows it, an `Opener` or a `Tool` makes it.

- `attach(top, bottom)` builds the views. `bottom` is null in one-screen mode, and `top` can then be either display. It runs again when a display comes or goes, and when the colors or the text size change. So the screen's state lives in its fields, not in its views.
- `both()` returning false leaves the other display as it is. `seen(first, second)` tells a screen which of its own two parts such a screen covers.
- `press(Press)` gets the buttons of both displays first. `hints()` says what they do, for the line at the bottom.
- `back()` is asked before it closes. Return false to ask about unsaved work, and call `close()` after the answer.
- `save()` gives a short text with which it comes back after Android has ended the app.
- `spot()` is the file it shows. When that source is locked, the screen closes by itself.
- `fullScreen`, `keepOn`, `again` and `changed` are for the screen to call, and `isFront()` says whether it is the one on top. After `again` the focus is back in the same place, as long as the same views stand there.
- `stick(dx, dy)` gets the right stick before the lists do. `repeats(key)` says which buttons go on while they are held, besides the directions. `hintsPlace()` is a place of your own for the line about the buttons.

An `Opening` has the file, its source (held for as long as the screen is open) and `around`, the files of the folder in the order of the pane.

Other things that `Deck` shows: `openFile`, `editFile`, `openAs`, `openElsewhere`, `share`, `menu(pick)` with the same menu that a pane has, `chooseFolder`, `saveAs`, `settings(page)`, `openTool(id)`, `permission`, `start(intent, done)`.

A `Sign` is the line that stays visible while something runs. It stands at the edge where the two displays meet.

## Kit

Everything that shows is built with a `Kit`, and looks right in every skin, text size and on both displays because of that:

```java
Kit k = Kit.of(top);              // for the bottom display: Kit.of(bottom).pane(true)
Kit.fill(top, k.scroll(k.pad(k.column(
        k.head("Server"),
        k.field("Address", address).mono().onChange(s -> address = s),
        k.gap(10),
        k.toggle("Connect by itself", null, auto, b -> auto = b),
        k.flow(k.mainButton(Icons.CHECK, "Connect", this::connect), k.button("Cancel", this::close))), 14, 10)));
```

**Each display needs a kit of its own:** `Kit.of(top)` for everything on the top one, `Kit.of(bottom).pane(true)` for everything on the bottom one. `pane(true)` is the color of the lower pane. The displays can have different densities, and a view has the sizes of the kit that made it. With the wrong kit, a tap into a text field even ends the app, because Android puts the field's handles on the other display. Builds with `DEV=1` say so when a view stands on the wrong display.

Count on little room: the Thor's top display has 832 × 468 dp, the bottom one 538 × 468 dp. In one-screen mode a screen gets either of them, and the user can choose larger text.

| For | Use |
|---|---|
| Text | `text(Type, s)`, `head(s)`. `Type` has `TITLE`, `BODY`, `NOTE`, `MONO` and some more |
| Buttons | `button`, `mainButton` (one per screen), `dangerButton`, `flatButton`, `iconButton`, `toolButton` |
| Lines | `row`, `link`, `toggle`, `choice`, `slide`, `clock`, `days`, `amount` |
| Typing | `field`, `password`. With `error("…")` a field says what is wrong |
| Choosing | `chips(several, changed)` |
| Progress | `bar(part)`, or `bar(-1)` while nobody knows |
| Order | `column`, `line`, `flow`, `card`, `scroll`, `pad`, `gap`, `grow`, `growDown`, `rule`, `fold` |
| Nothing there | `empty(icon, title, text, button)`: what is going on, and what to do next |
| Long lists and grids | `Lines` with an `Adapter`, and `Row` or `Tile` as its views. 100,000 rows are fine |
| Words | `Texts.size`, `count`, `when`, `length`, `about` |
| Icons | `Icons`. Add what is missing there, drawn in a 24 by 24 field with a line of 1.8 |

Above a screen, for a short time:

- `new Ask("Delete 3 files?").text("…").danger("Delete", …).cancel("Keep them").show()` asks. The focus starts on the safe answer. `view(k -> …)` puts anything into it, `mainIf` keeps it open while something is wrong, and `answer(stop)` waits for the answer on a background thread. With a single field in it, the end of typing presses the main button.
- `new Menu("photo.jpg").add(icon, "Rename", …).danger(…).show()` is a menu.
- `Say.it("3 files in the trash", "Undo", …)` is a short message. `Say.failed(e)` says why something didn't work.

An overlay goes over to the other display when its own goes dark, and waits while the app doesn't show. `make` can therefore run again: what the user has typed or chosen belongs into fields.

A settings page gets a `Form`, whose lines store their values by themselves: `f.toggle(prefs, "checks", true, "Check copies", "Reads each file again", null)`. On a wide display, pages show while the user walks down their list, so `build` has to be quick. Read in the background what takes time, and call `f.update()` when it is there.

`HintList` shows many buttons with their words, in columns. `Deck.name()` is the name of the app, which nothing else spells out.

### Dragging

`Stage.of(view).grab(grip)` hands the rest of a touch to a `Stage.Grip`, and the views below get a cancel. B ends it. What floats under the finger goes into `stage.effects()`, which lies above everything and can't be touched. A finger can't cross from one display to the other, so whatever can be dragged needs a second way there.

`Lines.Adapter` has what a list needs for it: `pull(i)` when a long press starts to move, `letGo(i)` when it doesn't, `holdEmpty()` for the space below the rows, and `holdIcon(i)` when it starts on the icon.

### Colors

Never use a color of your own without asking whether it can be read.

- `k.look` has surfaces (`ground`, `bar`, `card`, `field`, `menu`, `inset`, `press`, `markA`, `markB`) and inks (`text`, `dim`, `a`, `b`, `good`, `warn`, `bad`, `chart(i)`, `kind(k)`). Every ink can be read on every surface, with a contrast of at least 4.5, in every skin and with every wallpaper.
- On a filled button or badge, `look.on(fill)` is the ink. For a soft fill of some color, `look.tint(c)` with `look.onTint(c)`.
- On pictures and video, put `look.plate` behind the text and use `look.onPlate`.
- For any other background, `Colors.readable(wanted, background, 4.5)` finds the closest color that can be read. `look.ink(wanted)` does it for all surfaces.
- What can't be used now stays readable as well: `dim`, not transparent.
- Pane A, on top, is `a`. Pane B is `b`.

`build()` and `attach()` run again when the colors change, so nothing has to listen for it.

### Focus

The ring is the app's own. Every view that can be clicked gets it, and the D-pad moves it to the nearest one. A view that does more with the buttons, such as a canvas or a timeline, implements `PadView`. `Screen.first` says where the focus starts. Without that, it is the first list, or else the first button.

- Up and down stay in a column: they never lead to another view of a `line`. Left and right do.
- When something scrolls, the focus goes along to what can be seen. Nothing is pressed out of sight.
- After a touch the ring is gone, and the first direction or A only brings it back.
- Nothing scrolls while there is no ring, or a finger hits something else than the user saw there. So `PadView.enter` only chooses the place, and `PadView.ringShows` scrolls to it.
- Never take Android's own focus away with `clearFocus()`. Without it a window gets no buttons any more. `Field` knows how to end typing.
- `Stages.use(view)` brings the user to a view, also on the other display.
- `stage.messagesAbove(bar)` keeps short messages off a bar at the bottom of your screen. While a box or a menu is open, a new message stands at the top, and an older one lies behind it.

## Buttons

L2 is a second layer: hold it, or tap it once for the next button. The line at the bottom shows what the buttons do, and the second layer while L2 is held.

| Button | In the panes | With L2 |
|---|---|---|
| D-pad, left stick | Move. At the edge, over to the other display | Up and down: start and end of the list. Left and right: back and forward |
| A | Open | Copy to the other pane |
| B | Take the marks away, then up one folder | Undo |
| X | Mark | Move to the other pane |
| Y | Menu | Delete, into the trash |
| L1, R1 | Tab before, next tab | Close the tab, new tab |
| R2 | The other pane | Swap the panes |
| Start | Places, tools and settings | Settings |
| Select | Search here | One display, or both |
| L3 | Path and tool bar | Free |
| R3 | Quick look on the other display | Sorting and view |
| Right stick | Scroll | |

On a screen of a part:

- A and the directions belong to the views, B goes back, R2 goes to the other display, L2 + Select changes the number of displays. That stays so everywhere.
- L1 and R1 go to the file before and the next one.
- Y opens the menu of what is shown. X does what is done most often there, such as play and pause.
- Everything else is free. Say what you use in `hints()`.

| Key | Does |
|---|---|
| Arrows, Enter, Escape, Space, Menu, Tab | D-pad, A, B, X, Y, R2 |
| F2, F5, F6, F7, Delete | Rename, copy, move, new folder, delete |
| Ctrl + C, X, V, Z, F | Copy, cut, paste, undo, search |
| Ctrl + A, T, W, L, R | Mark all, new tab, close tab, type a path, read again |

An action gets its button with `button(Press.second(Press.Key.A))` and its key with `key(KeyEvent.KEYCODE_F5, false)`.

## Stores

- `Prefs.of("archive")` keeps a part's settings: switches, numbers, texts. Never anything secret.
- `Secrets` keeps passwords, tokens and keys, encrypted with a key that stays in Android's Keystore, and never in a backup. Values have up to 64 KB, and a name starts with the part's own: `"sftp-3f2a/password"`. Names aren't encrypted. Passwords come from `Password.chars()` as `char[]` and get wiped after use.
- `Secrets.writeDraft(name)` and `readDraft(name)` keep longer texts the same way, such as a text that isn't saved yet.
- `NewFile` writes one of the app's own files so that the old one stays until the new one is complete. Use it for lists and logs in `Deck.context().getFilesDir()`.

Passwords, tokens, keys, and names from private sources never get into logs, error messages or notifications.

## Private sources

A source with `Can.PRIVATE`, such as a vault, leaves no traces outside:

- Nothing of it is stored in the clear: no thumbnail, draft, copy or search result, and no name in recent files, history, undo, the queue or a notification. `Secrets` is fine.
- Its trash lies inside it (`Can.TRASH`).
- Before another app gets one of its files, the app asks.
- A move into it ends with `Registry.get().remover()` for the original, if there is one, and then `Events.forget(source id, path)`. Whoever keeps something about files listens to that and deletes it.
- When it is locked, `Events.locked(source id)` comes: rows, pictures, open files and the clipboard with anything of it go away at once. The app closes the screens with `spot()` in it, and the menus and boxes that were opened there.
- Long work holds `source.busy()`, so that the source doesn't lock itself in the middle of it. Who wants to move its folder waits for that too.

The lock of the whole app is a `Gate`. While `isOn()` is true, Android's list of recent apps shows no picture of the app. Call `Deck.gate()` after the user has turned it on or off.

## Files from and for other apps

- An `<activity-alias>` in the part's own manifest file, with `android:targetActivity=".app.MainActivity"`, makes the app show up for a type of file. The core takes the file and opens it with what fits best, as soon as the app isn't locked.
- Such a file is a source with the id `content:` and its addresses, separated by spaces. Its top folder lists the files.
- `Deck.openElsewhere` and `Deck.share` give another app one file to read, with an address that nobody can guess and for as long as Android's permission lasts. Nothing else of the app is open to others.
- Nothing that comes from outside is ever run.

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

`app/manifest/<part>.xml` is a small manifest of its own. `build.sh` puts what stands outside `<application>` in front of the app's, and what stands inside into it. `<application>` and `</application>` each need a line of their own. A permission that several parts name is written once. Each permission has a comment that says what it is for, and a line in `WHY` in `app/AboutPage.java`, where the user reads it.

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
