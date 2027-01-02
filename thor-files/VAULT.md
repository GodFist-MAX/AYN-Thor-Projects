# The vault

A vault is a folder in which everything is encrypted: what is in the files, what they are called, and which folder they are in. This page says what that protects against, what it doesn't, and how each byte is laid out. It has enough detail to write another program that opens a vault, and `dev/vault_reader.py` is such a program.

Version 1, January 2027.

- [What it protects against](#what-it-protects-against)
- [What it doesn't protect against](#what-it-doesnt-protect-against)
- [What can be seen without the password](#what-can-be-seen-without-the-password)
- [The building blocks](#the-building-blocks)
- [The password and the keys](#the-password-and-the-keys)
- [The folder on the storage](#the-folder-on-the-storage)
- [The key files](#the-key-files)
- [An item](#an-item)
- [What is checked, and when](#what-is-checked-and-when)
- [Bad spots on a card](#bad-spots-on-a-card)
- [Why a crash can't break it](#why-a-crash-cant-break-it)
- [Later versions](#later-versions)
- [When the folder itself goes somewhere else](#when-the-folder-itself-goes-somewhere-else)
- [Backups, and two vaults in one folder](#backups-and-two-vaults-in-one-folder)
- [The fingerprint](#the-fingerprint)
- [Moving files in, and what stays behind](#moving-files-in-and-what-stays-behind)
- [The lock for the app](#the-lock-for-the-app)
- [Limits](#limits)
- [Opening a vault elsewhere](#opening-a-vault-elsewhere)
- [How it is tested](#how-it-is-tested)

## What it protects against

- **Somebody has the folder but not the password.** That can be a lost SD card, a copy in a cloud, a thief with the device, or another app that may read the storage. They can't read the files, their names, the names of folders, or which file is in which folder.
- **Somebody changes the folder.** The app refuses a file when any of these happened to it, and never shows wrong data in its place:
  - a byte of its contents was changed
  - a piece was swapped with another piece, of the same file, an older version of it, or another file
  - some of its contents were cut off
  - two whole files, or two whole folders, were put in each other's place
  - a file came from another vault, also from one with the same password
- **Somebody guesses passwords.** Each guess needs 64 MB of memory and about a second on the device that made the vault. That slows down special hardware too, because memory is what it has the least of.

## What it doesn't protect against

- **A weak password.** About a second for each guess doesn't save `12345678`. Four or more words picked at random do well.
- **A forgotten password.** There is no second way in, no reset and no master key with anybody. The app says so before it makes a vault, and it has to be confirmed.
- **Somebody who uses the device while the vault is open.** The same goes for an app with root, and for a keyboard app that records what is typed. While a vault is open, its keys and the names that were shown are in the app's memory, also while the app is in the background. When the vault is locked, the app overwrites the master key and the keys for labels and names. The key for the contents stays inside the library that uses it until Java clears it away.
- **Old copies put back.** Somebody who saved the folder last week can put back a single file from then, or the whole vault, and the app can't tell. **Whoever has an older copy of the folder can also take back a rename or a move:** the file shows its old name or its old folder again. Its contents are always genuine.
- **Deleting.** The app can't tell that a file was deleted from outside.
- **What was there before.** Copies that a file left behind before it was moved in are outside the vault. See [Moving files in](#moving-files-in-and-what-stays-behind).
- **Hiding that there is a vault.** Anybody can see that the folder is one.

Changing the password doesn't encrypt the files again. Somebody who has an old copy of a key file and knows the old password can still open the vault with both. If a password got out, make a new vault, move the files over and delete the old one.

## What can be seen without the password

- that it is a vault, how slow the password function was set, and how often the password was changed
- how many files and folders it has, and how many entries each folder has, but not which folder is inside which
- the size of each file, to the byte: its contents end where the zeros behind them begin
- when each file was last written here, but not the date that the file itself carries
- with two copies from different days: which entries are new, gone or changed, which file only got another name or folder (because its contents stayed the same), and that an item with the same name came back to the same folder

## The building blocks

All of them are published, widely used and not our own. The app only decides what goes into them.

| For | What | From |
| --- | --- | --- |
| Password to key | Argon2id, version 1.3 ([RFC 9106](https://www.rfc-editor.org/rfc/rfc9106)) | [Bouncy Castle](https://www.bouncycastle.org) |
| Encrypting with a check | AES-256-GCM ([NIST SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final)) | Android's own library |
| Files in pieces | AES256-GCM-HKDF streaming ([description](https://developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming), [analysis](https://eprint.iacr.org/2020/1019)) | [Google Tink](https://github.com/tink-crypto/tink-java) |
| One key to several | HKDF with SHA-256 ([RFC 5869](https://www.rfc-editor.org/rfc/rfc5869)) | Google Tink |
| Names on the storage | HMAC with SHA-256 ([RFC 2104](https://www.rfc-editor.org/rfc/rfc2104)) | Android's own library |

Random numbers come from the system's `SecureRandom`.

In this page, `a | b` means a followed by b. All numbers are stored with the highest byte first. Base32 means the alphabet `abcdefghijklmnopqrstuvwxyz234567` without padding, so that names survive storage that doesn't tell `A` from `a`. Text in quotes is ASCII.

## The password and the keys

```
password ── Argon2id ──> password key ── opens a key file ───> master key
                                                                   │
fingerprint ── Android Keystore ── opens the device's copy ────────┤
                                                                   │ HKDF
                            ┌──────────────┬──────────────┬────────┴─────┐
                        label key      names key      content key    first folder's id
```

**Password.** As in [RFC 8265](https://www.rfc-editor.org/rfc/rfc8265), section 4.2: every kind of space becomes a plain space, the text is brought into Unicode's form NFC, and then encoded as UTF-8. So an `é` gives the same key from every keyboard.

**Password key.** 32 bytes from Argon2id. A new vault gets 65,536 KiB of memory and 4 lanes, which RFC 9106 recommends with 3 passes. The app measures 3 passes on the device and then takes as many as need about a second, from 3 to 10. The numbers and a random salt are in the key file. A reader refuses more than 1 GiB of memory, 100 passes or 16 lanes, and less than 8 MiB.

**Master key.** 32 random bytes, made once for each vault. It never changes, and it never gets to the storage without being encrypted.

**The other keys** are HKDF-SHA-256 of the master key, with the vault's id as salt and one of these texts as info:

| Key | Info | Bytes |
| --- | --- | --- |
| Label key | `thor-files vault 1 labels` | 32 |
| Names key | `thor-files vault 1 names` | 32 |
| Content key | `thor-files vault 1 contents` | 32 |
| First folder's id | `thor-files vault 1 first folder` | 16 |

## The folder on the storage

```
My vault/
├── READ ME.txt           what this is, for somebody who finds it
├── vault.key             the key file
├── vault-7qk3mzra.key    the same again, with the start of the vault's id in its name
├── .nomedia              keeps gallery apps and Android's media list out
├── data/
│   ├── 7qk3…(26)/        one folder for each folder of the vault
│   │   ├── a5fj…(32)     one file for each item in it
│   │   └── …
│   └── …
└── new/                  files that are being written
```

- Each folder of the vault has a random id of 16 bytes. What is in it lies in `data/<base32 of the id>/`. All of these lie next to each other, so the storage doesn't show which is inside which.
- Each item, file or folder, is one file in the folder that it belongs to. That file is called

  ```
  base32( first 20 bytes of HMAC-SHA-256( names key, id of the folder | name in UTF-8 ) )
  ```

  So an item is found by its name with one look, two items in a folder can't have the same name, and all names on the storage have 32 letters, however long the real one is.
- Names are kept byte for byte. `a.txt` and `A.txt` are two items. A name has 1 to 1,024 bytes, no `/` and no zero byte, and isn't `.` or `..`.
- `.nomedia` is empty when the app makes it. Android may write the folder's own path into it.

## The key files

168 bytes, twice: `vault.key` and `vault-<8 letters>.key`. The letters are the base32 of the first 5 bytes of the vault's id. No other vault has that name, so at least this file survives when somebody copies another vault over this one.

| From | Bytes | What |
| ---: | ---: | --- |
| 0 | 8 | `TFVAULT` and the version, `0x01` |
| 8 | 16 | the vault's id, random |
| 24 | 4 | how often the password was changed |
| 28 | 4 | which password function: 1 for Argon2id version 1.3 |
| 32 | 4 | its memory in KiB |
| 36 | 4 | its passes |
| 40 | 4 | its lanes |
| 44 | 32 | its salt, random |
| 76 | 12 | nonce, random |
| 88 | 48 | the master key, encrypted with AES-256-GCM under the password key, with the 16 bytes of its tag. Bytes 0 to 75 are authenticated with it. |
| 136 | 32 | SHA-256 of bytes 0 to 135 |

The SHA-256 tells a damaged file from a wrong password before anybody types one. It is no protection, because everybody can calculate it. The tag is.

A key file with a higher version, or with a password function that isn't in this table, is a later version's. See [Later versions](#later-versions).

**Which one counts.** Every file in the folder whose name starts with `vault` and ends with `.key` counts as a key file, in capitals or not, up to 16 of them. Programs that copy folders make names such as `vault (2).key`. A reader tries the password on each one that is whole, `vault.key` first, and the first one that opens counts. Then the app writes it to both places and deletes the same vault's other key files. Those of another vault stay as they are.

**The app has a third copy** in its own storage, as it was when the password opened the vault last. It is as useless without the password as the other two, and it isn't in backups. It only goes when the user takes the vault off the list. The app tries it after those in the folder, and then there are three cases:

- The key file in the folder is older than the app's own. Somebody has put back a backup, so the vault opens.
- There is no key file in the folder any more, or a part of the vault is missing. The app says so and asks before it opens the vault, because somebody may just be moving or copying the folder.
- The key file in the folder is as new as the app's own or newer, and this password doesn't open it. Either the password was changed on another device, or somebody who can write to the storage has put a false key file there to lock the owner out. The app explains both and lets the user decide.

## An item

A folder is one file with two labels, 8,192 bytes. A file has its contents between them, and after those it has zeros up to the next multiple of 4,096. So the shortest one has 12,288 bytes:

```
0         4,096                 65,536            131,072                                    end
┌─────────┬─────────────────────┬─────────────────┬── ─ ─ ──┬────────────┬───────┬─────────┐
│ label 1 │       piece 0       │     piece 1     │    …    │ last piece │ zeros │ label 2 │
└─────────┴─────────────────────┴─────────────────┴── ─ ─ ──┴────────────┴───────┴─────────┘
```

Label 2 is always the last 4,096 bytes. Where that is also follows from label 1.

Storage writes whole blocks. If the power goes away in the middle of one, all of it can be gone, also bytes in it that didn't change. That is why label 2 starts at a multiple of 4,096: another name writes the labels again, and no block of theirs has a part of the contents in it. Nobody checks the zeros.

### Labels

A label says what the item is, what it is called and where it belongs, and it has what it takes to read the contents. There are two for two reasons: one is always whole while the other is being written, and a bad spot on the card doesn't take both. Each has 4,096 bytes:

| From | Bytes | What |
| ---: | ---: | --- |
| 0 | 8 | `TFLABEL` and the version, `0x01` |
| 8 | 12 | nonce, random |
| 20 | 4,076 | the record below, encrypted with AES-256-GCM under the label key, with the 16 bytes of its tag at the end. Bytes 0 to 7 are authenticated with it. |

The record has 4,060 bytes:

| From | Bytes | What |
| ---: | ---: | --- |
| 0 | 1 | 1 for a file, 2 for a folder |
| 1 | 8 | count: the higher one of two labels is the newer one |
| 9 | 8 | the item's own date, in milliseconds since 1970 |
| 17 | 16 | the item's id, random. For a folder it is also the name of its place in `data/`. |
| 33 | 16 | the id of the folder that the item is in |
| 49 | 8 | the size of the contents. Zero for a folder. |
| 57 | 40 | the header of the contents, see below. Zeros for a folder. |
| 97 | 2 | length of the name |
| 99 | 1,024 | the name in UTF-8, then zeros |
| 1,123 | 2,937 | zeros. A later version may have something here. Readers ignore it, and whoever writes the label again keeps it as it is. |

Every label has the same length, so it doesn't show how long the name is.

**Which label counts.** A label is good if its tag is right. It fits if the file's place on the storage is the one that follows from the label: the folder's id and the 32 letters. Of the good labels that fit, the one with the higher count is used. Normally both say the same. If one is good but none fits, the file is in a wrong place and isn't opened. If none is good, there are two cases:

- One of the two places starts with `TFLABEL`, also with another version behind it. Then the file can be another vault's, or a later version's. The app says so, leaves it as it is and never offers to delete it.
- None does. Then it is so damaged that nobody can read again what it was.

A random nonce under one key is safe for 2^32 labels. A vault with a million items, each renamed a hundred times, uses 2% of that.

### Contents

The contents are one ciphertext of Tink's AES256-GCM-HKDF streaming with these parameters. Only its header isn't in front of the first piece, but in both labels.

| | |
| --- | --- |
| Input key | content key |
| Hash for HKDF | SHA-256 |
| Key for each file | 32 bytes |
| Piece | 65,536 bytes, with the 16 bytes of its tag |
| First piece starts after | 4,096 bytes for the label |
| Associated data | the item's id |

Written out, so that it can be read without Tink:

- The header has 40 bytes: the byte `0x28`, a random salt of 32 bytes, and a random nonce start of 7 bytes.
- The file's own key is HKDF-SHA-256 of the content key, with this salt and with the item's id as info. So every file has its own key, and gets a new one whenever it is written.
- Piece 0 starts at 4,096, every other one at 65,536 × i. Piece `i` ends at 65,536 × (i + 1), or where the contents end. So piece 0 has up to 61,424 bytes of the file, and every other one up to 65,520.
- The contents end at 4,096 + the size + 16 for each piece. The size in the label says how many pieces there are.
- Each piece is encrypted with AES-256-GCM under the file's key. The nonce is the nonce start, `i` in 4 bytes, and one byte that is `0x01` for the last piece and `0x00` for all others.
- There is always a last piece. In an empty file it is only a tag.

The number in the nonce fixes the order of the pieces, the last byte fixes the end, and the key fixes the file.

## What is checked, and when

- **In a list,** the label of each item is checked, and with it the name, the date, the size and the place. The contents aren't.
- **When a file is opened,** the label says where its contents end. If the file on the storage is shorter than that, it isn't opened. The zeros are never read, nor is anything that somebody has put behind the end.
- **While it is read,** each piece is checked before a single byte of it is handed out.

So a change in the middle of a long video shows when playback gets there. What came before is genuine, and nothing wrong is ever shown. "Check the vault" on the vault's page reads and checks everything at once.

## Bad spots on a card

Cards get old, and then some places can't be read any more. What that costs here:

- **In the contents,** the pieces that it hits, 64 KB each. Reading the file fails there, and so does copying it, because nobody should take a damaged copy for a good one. "Check the vault" names such a file, and a tap on it offers "Copy what can be read". That copy has zeros in the lost places and "(damaged)" in its name.
- **In one of the two labels,** nothing. The app uses the other one, and a check writes the damaged one again. A file that only lost its last label still opens.
- **In one of the two key files,** nothing. The next opening writes it again.
- **In the list of files that the card keeps,** whole files can be missing. Folders that nothing leads to any more come back with "Check the vault", as "Recovered folder".

The app only offers to delete an item when both of its labels are damaged for good, down to the letters that they start with. Otherwise it could be another vault's. Something that the card can't read at the moment isn't offered either.

## Why a crash can't break it

Each step is done so that it can end at any point, also when the battery falls out. After each of these points the vault is either as before or as after.

| Change | Steps, in this order |
| --- | --- |
| A new vault | 1. Make `new/`, `data/` and the place of the first folder, and wait until the storage has them. 2. Write `.nomedia`, `READ ME.txt` and the second key file. 3. Write `vault.key`. If this ends earlier, nothing was in the vault yet. |
| A new file, or a new version | 1. Write it to `new/` under a random name, encrypted from the first byte, with both labels, and wait until the storage has all of it. 2. If it replaces something, also wait until the storage has the list of names in `new/`. 3. Give it its place in one step, which also replaces an old version. 4. Wait until the storage has the folder. Only then does the app count it as saved. |
| A new folder | 1. Make its place in `data/`, and wait. 2. Then the same steps as for a file. |
| Another name or another folder | 1. Write the new label into one of the two places, and wait. Until now the old one in the other place fits. 2. Move the file on the storage in one step. From now on the new one fits. 3. Wait until the storage has both folders. 4. Write the new label into the other place too, and wait. |
| Another date | 1. Write one label with a higher count, and wait. 2. Write the other one. |
| Deleting a file | One step. Nobody waits for it, so a battery that falls out right after it can bring the file back. |
| Deleting a folder | 1. Delete its item, and wait. 2. Delete its empty place. |
| Another password | 1. Write the new key file to `new/`, and wait. 2. Put it in the place of the second one. 3. The same for `vault.key`. In between, both passwords work, and the next opening makes both files the same. |

If only one of the two labels is good and fits, the other one is written first, so there always is one that fits. If both say the same, it is label 1, because a list only reads that one as long as it fits. If a change ends before its last label, a check writes that one.

When a vault is opened after a crash, `new/` can hold files that were never finished. One that isn't complete is deleted. One that is complete and checks out was lost in the very last step, so it gets its place. If something else has that place, it goes next to it as `name (recovered)`, and if its folder is gone, to the first folder. One that can't be read at the moment stays for another time. Nothing complete is thrown away.

FAT and exFAT, which SD cards and USB drives have, keep no record of half-done changes. If a card is pulled out in the wrong moment, it can lose entries of its own list of files, and no app can prevent that. It can also leave a moved folder in both places, the old one and the new one. Whoever then deletes what looks like a second copy would delete the only one. So:

- The place that an older label names counts as empty if the newer label of the same file names another one and the same folder is there.
- After each opening, and before anything is deleted, the app looks for folders that more than one item leads to. The item with the higher count stays, unless some folder could only be reached through an older one.

## Later versions

A version of the app stays on somebody's device as it is, while another device already has a newer one. So some things are the same in every version, and each later one has to keep to them:

- Key files have names that start with `vault` and end with `.key`. They have 168 bytes, and the first 24 are as in [the table](#the-key-files): `TFVAULT`, the version, and the vault's id.
- Each item is one file that starts and ends with a label of 4,096 bytes, and each label starts with `TFLABEL` and its version.
- Whoever changes anything else, or adds a new kind of item, first gives the key files a higher version. Only after that may something be in the vault that version 1 doesn't know.
- What only adds something to an item can go into the room behind the name in its labels, and needs no higher version.

**What version 1 does with a vault of a later one:** it only reads. While there is a key file of this vault with a higher version in the folder, it opens the vault with a key file that it knows, if one is left, and says why nothing can be changed. It doesn't change, move or delete anything then, and a check repairs nothing. Key files and items of a later version always stay as they are, also in `new/`, and also if they belong to another vault in the same folder.

A damaged byte in the place of the version looks like a later version too. The app doesn't try to tell them apart, because being wrong about that could destroy something. If a vault can only be read although nobody ever used a later version with it, take that `vault….key` out of the folder. The next opening writes it again.

## When the folder itself goes somewhere else

An open vault works in its folder all the time. So before each change, and when it lists a folder, the app looks whether the key files there are still the ones that it knows. If they are gone, or if they are another vault's, the vault locks itself and nothing is written. That covers what other apps and computers do to the folder.

The app's own changes are safer still. Before the folder of an open vault, or one above it, gets another name or another place in the app, the vault is locked. It waits for copies that are still running, and it stays locked until the folder has arrived. The list of vaults goes along. This also counts for changes through root or Shizuku.

Two limits:

- Another app that moves the folder file by file to another storage, with the key files last, can't be noticed until they go. Lock the vault before you do that.
- What another app with root replaces directly on the disk can't be noticed either, because Android's shared storage doesn't see it itself.

A vault can't be moved into itself. The app refuses to delete the originals then.

## Backups, and two vaults in one folder

A copy of the whole folder is a backup. It opens with the same password, on every device with this app. Copies with a program that compares size and date work too, because each piece that changes gets a new date.

**For the next backup, replace the old copy or keep both. Never merge the two folders.** Merging mixes old pieces with new ones. If it happens anyway, this is what the app makes of it:

- **The same vault, older and newer.** Files come back that were deleted or renamed since, and of a changed file the version stays that was copied last. Folders that got another name are there twice at first. The app keeps the newer way to each of them.
- **Two different vaults.** Both still open, each with its own password, and each gets its own entry in the list. Neither shows or deletes the other one's files.
- **"Keep both" for single pieces,** which gives names such as `a5fj… (1)`. A check finds them by their labels. What is in the vault already goes, and everything else gets its place back, or lies next to it as `name (recovered)`.
- **Some of the pieces stayed behind in the old folder,** for example because a card was full: copy that folder over the vault's folder. They find their place again.

Some programs leave out empty folders when they copy. A check makes them again. It can't tell whether there was something in them, so it names them.

## The fingerprint

The fingerprint is a second way to the same master key, on one device. The password always works as well, and a device without a fingerprint reader misses nothing.

- It can only be turned on while the vault is open, and only after the password was typed again. Right after making a vault, that isn't needed.
- Android makes an AES-256 key in its Keystore, in the device's security hardware. The app never sees it. Android only uses it right after a fingerprint was recognized, and only for that one time. It needs a "strong" reader in Android's terms.
- With it, the app encrypts the master key with AES-256-GCM, with the id of the vault's entry in the list authenticated along with it, and keeps the result in its own storage. It isn't in the vault's folder and not in backups, and it is useless on any other device.
- When a fingerprint is added to the device, Android destroys that key for good. The vault then asks for the password, and the fingerprint can be turned on again.
- Changing the password in the app leaves the fingerprint on, because the master key stays the same. If a key file in the folder isn't the one that the app knows, the vault asks for the password once. After that the fingerprint works again.

## Moving files in, and what stays behind

Moving a file in does this:

1. The file is encrypted while it is read. No readable copy is written anywhere, not even for a moment.
2. The new file in the vault is read again from start to end and compared with the original.
3. Only then is the original deleted, for good and not to the trash. On an SD card or a USB drive, it first gets a meaningless name, and the app writes over it once. If the battery falls out in the middle of that, the app does the rest at its next start, or when the card is back.
4. The app forgets the file: its thumbnail, its place in recent files, search and undo, and where a video was stopped.
5. Android takes the file off its own list of files and deletes the small picture that it had made of it. The line of a folder would stay there until Android looks at that place again, so the app has it look. This was tried with Android 13.

If a step fails, the original stays where it is.

**What nobody can promise on flash storage.** Flash memory never writes over old data directly. It puts new data somewhere else, and deletes the old cells when it gets around to it. So for a while, parts of a deleted file can still be in the memory chips, even after they were "overwritten". What that means in practice:

- **On the built-in storage,** Android encrypts everything with keys that only exist while the device is set up and unlocked with your PIN. Leftovers there are protected by that, if the device has a screen lock. While the device runs, only something with root can look for them. That also goes for old names in the files of Android's own list.
- **SD cards and USB drives** are usually not encrypted. Writing over the file once stops the usual programs that bring back deleted files. It doesn't stop a laboratory that reads the chips themselves. The name of a deleted file can stay in the card's list of files until something else takes that line.
- To be sure, encrypt first and store later: keep a file in the vault from the start, or take the photo with a camera app whose folder you empty right away. For a card with old secrets, the only sure way is to destroy it.

**What the app can't reach:** copies that other apps made. That can be the photo in a cloud that was already uploaded, a gallery's own thumbnails, a messenger's copy, or a backup on a computer. An older version of the file that you deleted earlier can still be in the trash.

The same care applies to files that are already in the vault. They are shown from memory and never unpacked to the storage. Inside the vault, the trash is an encrypted folder like any other. If a file is opened in another app or shared with it, that app can keep a copy, so the app asks first.

## The lock for the app

The lock for the app is something else. It asks for a password or the fingerprint when the app is opened, and covers both screens until then. It encrypts nothing. Files outside the vault stay readable for other apps, and the settings say so.

Its password goes through the same slow function, and is checked with a key file like the vault's, in the app's own storage. After five wrong tries, each further one has to wait, from 30 seconds to 15 minutes. Wrong passwords in the settings of the lock count as well.

## Limits

- On the storage, a file takes at least 12 KB and a folder 8 KB.
- A card with FAT32 has three limits. Cards with more than 32 GB usually have exFAT, which has none of them.
  - A file can have up to 4 GB. The app says so before it starts to copy a larger one.
  - A folder can have up to 16,383 items. FAT32 has room for 65,536 lines in a folder, and a name of 32 letters takes four of them.
  - A vault can have up to 21,844 folders, its first one included. They all lie next to each other in `data/`, and a name of 26 letters takes three lines.

  At the last two, such a card says that it is full, however much room there is. The app looks at the room that is left and says what it really is.
- A vault has to lie on the device, on a card or on a USB drive. To open one that lies on a server, copy its folder here first.

## Opening a vault elsewhere

Everything that is needed is in the folder, apart from the password. Copy the whole folder to another device, and choose "Add a vault" and "Open one that is there already" in this app there. On a computer, this writes a readable copy of everything into a folder of its own:

```sh
pip install --upgrade cryptography
python3 dev/vault_reader.py "My vault" "Readable copy"
```

It needs version 44 or newer of that library. It changes nothing in the vault. A file that is damaged in some places is copied with zeros there and with "(damaged)" in its name. What can't be read at all is left out, and the program names all of it at the end.

`dev/vault_reader.py` was written from this page alone and shares no code with the app.

## How it is tested

`./test.sh vault` runs all of this on a computer, without a device. `./test.sh --device vault` runs the same inside Android, on its shared storage or on a card.

- **Known answers.** Argon2id against RFC 9106 and the original implementation, HKDF against RFC 5869, HMAC against RFC 4231, AES-256-GCM against its specification, and base32 against RFC 4648. Keys, names and contents against numbers that were calculated by hand from this page.
- **A vault from the past.** A small vault made with version 1 is part of the tests (`test/files/vault/version1.zip`). Each later version has to open it. Where Python and its library are at hand, `dev/vault_reader.py` has to read it too, and some whole and damaged vaults that the tests make for it.
- **A vault from the future.** Key files and labels with a higher version, with a password function and a kind of item that don't exist yet, in this vault and in another one in the same folder. Whatever the app is asked to do, not a byte of them may change.
- **Changes.** Every single byte of a small vault is changed, one after the other. The app has to refuse what it belongs to, or show the right contents. Pieces, labels, whole files and folders are swapped, cut, doubled and lengthened.
- **Passwords.** Wrong ones, ones that differ only in a space or an accent, empty ones, very long ones.
- **Crashes.** Each kind of change is stopped after every single access to the storage, and so is the repair that follows. Then the vault has to open, and everything that was saved has to be there. The same with a storage that loses or mixes up everything that it wasn't asked to wait for, and destroys a whole block that it was writing, and with a card that forgets half of a move. Hundreds of random rounds do this with changes in any order, and pull the card out in between. With `JAVA_TOOL_OPTIONS=-Dvault.runs=10000` there are more of them.
- **Bad spots.** In each label, in each piece and in the key files, for a moment and for good.
- **Folders that move.** The folder of an open vault is renamed, moved, replaced, deleted and brought back, by this app and by others. Nothing may get lost, and nothing may be written to the old place.
- **Merged folders.** Two states of one vault, and two different vaults, copied over each other in both directions.
- **Cards.** The same on exFAT, which doesn't tell `A` from `a`.
