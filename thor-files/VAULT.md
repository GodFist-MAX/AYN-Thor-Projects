# The vault

A vault is a folder in which everything is encrypted: what is in the files, what they are called, and which folder they are in. This page says what that protects against, what it doesn't, and how each byte is laid out. It has enough detail to write another program that opens a vault, and `dev/vault_reader.py` is such a program.

Version 1, January 2027.

- [What it protects against](#what-it-protects-against)
- [What it doesn't protect against](#what-it-doesnt-protect-against)
- [What can be seen without the password](#what-can-be-seen-without-the-password)
- [The building blocks](#the-building-blocks)
- [The password and the keys](#the-password-and-the-keys)
- [The folder on the storage](#the-folder-on-the-storage)
- [The key file](#the-key-file)
- [An item](#an-item)
- [What is checked, and when](#what-is-checked-and-when)
- [Why a crash can't break it](#why-a-crash-cant-break-it)
- [The fingerprint](#the-fingerprint)
- [Moving files in, and what stays behind](#moving-files-in-and-what-stays-behind)
- [The lock for the app](#the-lock-for-the-app)
- [Opening a vault elsewhere](#opening-a-vault-elsewhere)
- [How it is tested](#how-it-is-tested)

## What it protects against

- **Somebody has the folder but not the password.** That can be a lost SD card, a copy in a cloud, a thief with the device, or another app that may read the storage. They can't read the files, their names, the names of folders, or which file is in which folder.
- **Somebody changes the folder.** The app refuses a file when any of these happened to it, and never shows wrong data in its place:
  - a byte was changed
  - a piece was swapped with another piece, of the same file, an older version of it, or another file
  - the end was cut off, or something was added to it
  - two whole files, or two whole folders, were put in each other's place
  - a file came from another vault, also from one with the same password
- **Somebody guesses passwords.** Each guess needs 64 MB of memory and about a second on the device that made the vault. That slows down special hardware too, because memory is what it has the least of.

## What it doesn't protect against

- **A weak password.** About a second for each guess doesn't save `12345678`. Four or more words picked at random do well.
- **A forgotten password.** There is no second way in, no reset and no master key with anybody. The app says so before it makes a vault, and it has to be confirmed.
- **Somebody who uses the device while the vault is open.** The same goes for an app with root, and for a keyboard app that records what is typed. While a vault is open, its keys and the names that were shown are in the app's memory. When it is locked, the app overwrites the keys there as far as Java allows, and drops the rest.
- **Old copies put back.** Somebody who saved the folder last week can put back a single file from then, or the whole vault, and the app can't tell. It also can't tell that a file was deleted from outside.
- **What was there before.** Copies that a file left behind before it was moved in are outside the vault. See [Moving files in](#moving-files-in-and-what-stays-behind).
- **Hiding that there is a vault.** Anybody can see that the folder is one.

Changing the password doesn't encrypt the files again. Somebody who has an old copy of the key file and knows the old password can still open the vault with both. If a password got out, make a new vault, move the files over and delete the old one.

## What can be seen without the password

- that it is a vault, and how slow the password function was set
- how many files and folders it has, and how many entries each folder has, but not which folder is inside which
- the size of each file, to the byte
- when each file was last written here, but not the date that the file itself carries
- with two copies from different days: which entries are new, gone or changed, and that an item with the same name came back to the same folder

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
password ── Argon2id ──> password key ── opens the key file ──> master key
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
├── vault-copy.key        the same again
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

## The key file

168 bytes, twice: `vault.key` and `vault-copy.key`.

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

A reader takes `vault.key`, and if its SHA-256 is wrong or the file isn't there, `vault-copy.key`. If the password doesn't open the first and the two differ, it tries the second. Afterwards it writes the one that opened over the other.

## An item

```
0        4,096     8,192                 65,536            131,072
┌─────────┬─────────┬─────────────────────┬─────────────────┬── ─ ─
│ label A │ label B │ header │  piece 0   │     piece 1     │  …
└─────────┴─────────┴─────────────────────┴─────────────────┴── ─ ─
```

A folder has only the two labels. A file has its contents after them.

### Labels

A label says what the item is, what it is called and where it belongs. There are two, so that one is always whole while the other is being written. Each has 4,096 bytes:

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
| 49 | 2 | length of the name |
| 51 | | the name in UTF-8, then zeros |

Every label has the same length, so it doesn't show how long the name is.

**Which label counts.** A label is good if its tag is right. It fits if the file's place on the storage is the one that follows from the label: the folder's id and the 32 letters. Of two good labels that fit, the one with the higher count is used. If one is good but none fits, the file is in a wrong place and isn't opened. If none is good, it is damaged.

A random nonce under one key is safe for 2^32 labels. A vault with a million items, each renamed a hundred times, uses 2% of that.

### Contents

The contents are one ciphertext of Tink's AES256-GCM-HKDF streaming with these parameters:

| | |
| --- | --- |
| Input key | content key |
| Hash for HKDF | SHA-256 |
| Key for each file | 32 bytes |
| Piece | 65,536 bytes, with the 16 bytes of its tag |
| First piece starts after | 8,192 bytes for the labels |
| Associated data | the item's id |

Written out, so that it can be read without Tink:

- At 8,192 is a header of 40 bytes: the byte `0x28`, a random salt of 32 bytes, and a random nonce start of 7 bytes.
- The file's own key is HKDF-SHA-256 of the content key, with this salt and with the item's id as info. So every file has its own key, and gets a new one whenever it is written.
- Piece `i` ends at 65,536 × (i + 1), or at the end of the file. Piece 0 starts at 8,232, every other one at 65,536 × i. Each is encrypted with AES-256-GCM under the file's key. The nonce is the nonce start, `i` in 4 bytes, and one byte that is `0x01` for the last piece and `0x00` for all others.
- There is always a last piece. In an empty file it is only a tag.

The number in the nonce fixes the order of the pieces, the last byte fixes the end, and the key fixes the file.

## What is checked, and when

- **In a list,** the label of each item is checked, and with it the name, the date and the place. The size comes from the length of the file on the storage. Until the file is opened, nobody has checked it.
- **When a file is opened,** its label and its last piece are checked before anything else happens. That shows a file that was cut, or that got longer.
- **While it is read,** each piece is checked before a single byte of it is handed out.

So a change in the middle of a long video shows when playback gets there. What came before is genuine, and nothing wrong is ever shown. "Check this vault" in the vault's settings reads and checks everything at once.

## Why a crash can't break it

Each step is done so that it can end at any point, also when the battery falls out. After each of these points the vault is either as before or as after.

| Change | Steps, in this order |
| --- | --- |
| A new file, or a new version | 1. Write it to `new/` under a random name, encrypted from the first byte. 2. Wait until the storage has all of it. 3. Give it its place and its name in one step, which also replaces an old version. 4. Wait until the storage has the folder. Only then does the app count it as saved. |
| A new folder | 1. Make its place in `data/`, and wait. 2. Then the same steps as for a file. |
| Another name or another folder | 1. Write the new label into the one of the two that isn't in use, and wait. Until now the old one fits. 2. Move the file on the storage in one step. From now on the new one fits. 3. Wait until the storage has both folders. |
| Another date | 1. Write the label that isn't in use, with a higher count, and wait. 2. Write the other one. |
| Deleting a folder | 1. Delete its item, and wait. 2. Delete its empty place. |
| Another password | 1. Write the new key file to `new/`, and wait. 2. Put it in the place of `vault-copy.key`. 3. The same for `vault.key`. In between, both passwords work. |

When a vault is opened after a crash, `new/` can hold files that were never finished. One that isn't complete is deleted. One that is complete and checks out was lost in the very last step, so it gets its place. If something else has that place, it goes next to it as `name (recovered)`. Nothing complete is thrown away.

FAT and exFAT, which SD cards and USB drives have, keep no record of half-done changes. If a card is pulled out in the wrong moment, it can lose entries of its own list of files, and no app can prevent that. "Check this vault" then says what is missing and puts back what it finds.

**The two key files are the one thing that everything depends on.** That is why there are two, and why the app keeps a third one in its own storage. It is as useless without the password as the other two. If both in the folder are damaged, the app writes them again from it.

## The fingerprint

The fingerprint is a second way to the same master key, on one device. The password always works as well, and a device without a fingerprint reader misses nothing.

- It can only be turned on while the vault is open.
- Android makes an AES-256 key in its Keystore, in the device's security hardware. The app never sees it. Android only uses it right after a fingerprint was recognized, and only for that one time. It needs a "strong" reader in Android's terms.
- With it, the app encrypts the master key with AES-256-GCM, with the vault's id authenticated along with it, and keeps the result in its own storage. It isn't in the vault's folder and not in backups, and it is useless on any other device.
- When a fingerprint is added to the device, Android destroys that key for good. The vault then asks for the password, and the fingerprint can be turned on again.
- Changing the password leaves the fingerprint on, because the master key stays the same.

## Moving files in, and what stays behind

Moving a file in does this:

1. The file is encrypted while it is read. No readable copy is written anywhere, not even for a moment.
2. The new file in the vault is read again from start to end and compared with the original.
3. Only then is the original deleted, for good and not to the trash. On an SD card or a USB drive, the app first writes over it once.
4. The app forgets the file: its thumbnail, its place in recent files, search and undo, and where a video was stopped. Android's own list of media and its thumbnail for the file go as well.

If a step fails, the original stays where it is.

**What nobody can promise on flash storage.** Flash memory never writes over old data directly. It puts new data somewhere else, and deletes the old cells when it gets around to it. So for a while, parts of a deleted file can still be in the memory chips, even after they were "overwritten". What that means in practice:

- **On the built-in storage,** Android encrypts everything with keys that only exist while the device is set up and unlocked with your PIN. Leftovers there are protected by that, if the device has a screen lock.
- **SD cards and USB drives** are usually not encrypted. Writing over the file once stops the usual programs that bring back deleted files. It doesn't stop a laboratory that reads the chips themselves.
- To be sure, encrypt first and store later: keep a file in the vault from the start, or take the photo with a camera app whose folder you empty right away. For a card with old secrets, the only sure way is to destroy it.

**What the app can't reach:** copies that other apps made. That can be the photo in a cloud that was already uploaded, a gallery's own thumbnails, a messenger's copy, or a backup on a computer.

The same care applies to files that are already in the vault. They are shown from memory and never unpacked to the storage. If a file is opened in another app or shared with it, that app can keep a copy, so the app asks first.

## The lock for the app

The lock for the app is something else. It asks for a password or the fingerprint when the app is opened, and covers both screens until then. It encrypts nothing. Files outside the vault stay readable for other apps, and the settings say so.

Its password goes through the same slow function, and is checked with a key file like the vault's, in the app's own storage. After five wrong tries, each further one has to wait, from 30 seconds to 15 minutes.

## Opening a vault elsewhere

Everything that is needed is in the folder, apart from the password. Copy the whole folder to another device, and choose "Open a vault" there. On a computer, this writes a readable copy of everything into a folder of its own:

```sh
pip install cryptography
python3 dev/vault_reader.py "My vault" "Readable copy"
```

`dev/vault_reader.py` was written from this page alone and shares no code with the app.

## How it is tested

`./test.sh` runs all of this on a computer, without a device:

- **Known answers.** Argon2id, HKDF, HMAC and AES-256-GCM against the numbers in their standards. The streaming encryption against a second implementation that follows this page.
- **A vault from the past.** A small vault made with version 1 is part of the tests. Each later version has to open it.
- **Changes.** Every single byte of a small vault is changed, one after the other. The app has to refuse what it belongs to. Pieces, labels, whole files and folders are swapped, cut, doubled and lengthened.
- **Passwords.** Wrong ones, ones that differ only in a space or an accent, empty ones, very long ones.
- **Crashes.** A list of changes is run again and again, and stopped after each single access to the storage. Then the vault has to open, and everything that was saved has to be there. The same with a storage that loses or mixes up everything that it wasn't asked to wait for.
