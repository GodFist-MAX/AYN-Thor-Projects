#!/usr/bin/env python3
"""Writes a readable copy of a vault into a new folder, on a computer and without the app.

    pip install --upgrade cryptography
    python3 vault_reader.py "My vault" "Readable copy"

It was written from VAULT.md alone and shares no code with the app. It changes nothing in the vault. A file that is
damaged in some places is copied with zeros there, and its name says so. What can't be read at all is left out. The
program names both.
"""
import argparse
import base64
import getpass
import hashlib
import hmac
import os
import re
import struct
import sys
import unicodedata
from collections import namedtuple

try:
    from cryptography.exceptions import InvalidTag
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    from cryptography.hazmat.primitives.hashes import SHA256
    from cryptography.hazmat.primitives.kdf.argon2 import Argon2id
    from cryptography.hazmat.primitives.kdf.hkdf import HKDF
except ImportError:
    sys.exit('This needs "cryptography" 44 or newer: pip install --upgrade cryptography')

KEY_FILE = 168
LABEL, HEADER, PIECE, TAG = 4096, 40, 65536, 16
FILE, FOLDER = 1, 2
ITEM = re.compile("[a-z2-7]{32}")

# The count comes first, so that the newer one of two labels is the greater one.
Label = namedtuple("Label", "count kind modified item folder size header name")


class Damaged(Exception):
    pass


def base32(data):
    return base64.b32encode(data).decode("ascii").rstrip("=").lower()


def hkdf(key, salt, info, length):
    return HKDF(algorithm=SHA256(), length=length, salt=salt, info=info).derive(key)


def read(f, at, length):
    """What can be read there. On a bad spot of the storage, that is nothing."""
    try:
        f.seek(at)
        return f.read(length)
    except OSError:
        return b""


# The key files


def read_key_file(path):
    """Its bytes, or None if it is damaged. What is in one of a later version, only that version knows."""
    try:
        with open(path, "rb") as f:
            raw = f.read(KEY_FILE + 1)
    except OSError:
        return None
    if len(raw) != KEY_FILE or raw[:7] != b"TFVAULT":
        return None
    return raw if raw[7] > 1 or hashlib.sha256(raw[:136]).digest() == raw[136:] else None


def key_files(folder):
    """All that are whole, the main one first."""
    names = [n for n in os.listdir(folder) if n.lower().startswith("vault") and n.lower().endswith(".key")]
    names.sort(key=lambda n: (n.lower() != "vault.key", n))
    files = [read_key_file(os.path.join(folder, n)) for n in names[:16]]
    return list(dict.fromkeys(raw for raw in files if raw))


def password_bytes(text):
    plain = "".join(" " if unicodedata.category(c) == "Zs" else c for c in text)
    return unicodedata.normalize("NFC", plain).encode("utf-8")


def trouble(raw):
    """Why this key file can't be used, or None. Somebody else may have made it, so it doesn't decide how much memory it gets."""
    function, memory, passes, lanes = struct.unpack(">4I", raw[28:44])
    if raw[7] != 1 or function != 1:
        return "This vault has a newer format than this program knows."
    if not 8192 <= memory <= 1 << 20 or not 1 <= passes <= 100 or not 1 <= lanes <= 16:
        return "The key file asks for a password function that no vault of the app uses."
    return None


def open_key_file(raw, password):
    """The master key, or None if this isn't the password."""
    memory, passes, lanes = struct.unpack(">3I", raw[32:44])
    key = Argon2id(salt=raw[44:76], length=32, iterations=passes, lanes=lanes, memory_cost=memory).derive(password)
    try:
        return AESGCM(key).decrypt(raw[76:88], raw[88:136], raw[:76])
    except InvalidTag:
        return None


def open_vault(folder, password):
    files = key_files(folder)
    if not files:
        sys.exit("There is no vault in this folder, or its key files are damaged.")
    good = [raw for raw in files if not trouble(raw)]
    if not good:
        sys.exit(trouble(files[0]))
    without_files = None
    for raw in good:
        master = open_key_file(raw, password)
        vault = master and Vault(folder, raw[8:24], master)
        if vault and os.path.isdir(vault.place(vault.first_folder)):
            return vault
        without_files = without_files or vault
    if without_files:
        return without_files
    sys.exit("This is not the password of this vault.")


# What is in the vault


def pieces(size):
    """How many pieces contents of this size have. Empty ones have a piece too."""
    first, other = PIECE - LABEL - TAG, PIECE - TAG
    return 1 if size <= first else 1 + (size - first + other - 1) // other


class Vault:
    def __init__(self, folder, vault_id, master):
        def key(use, length):
            return hkdf(master, vault_id, b"thor-files vault 1 " + use, length)

        self.data = os.path.join(folder, "data")
        self.labels = AESGCM(key(b"labels", 32))
        self.names = key(b"names", 32)
        self.contents = key(b"contents", 32)
        self.first_folder = key(b"first folder", 16)

    def place(self, folder_id):
        return os.path.join(self.data, base32(folder_id))

    def file_name(self, folder_id, name):
        return base32(hmac.new(self.names, folder_id + name, hashlib.sha256).digest()[:20])

    def label(self, raw):
        """What is in it, or None if it is damaged or not of this vault and version."""
        if raw[:8] != b"TFLABEL\x01":
            return None
        try:
            record = self.labels.decrypt(raw[8:20], raw[20:], raw[:8])
        except InvalidTag:
            return None
        kind, count, modified, item, folder, size, header, length = struct.unpack(">BQq16s16sQ40sH", record[:99])
        return Label(count, kind, modified, item, folder, size, header, record[99:99 + length])

    def item(self, folder_id, file_name):
        """The label that counts for a file in this folder."""
        with open(os.path.join(self.place(folder_id), file_name), "rb") as f:
            raw = read(f, 0, LABEL)
            first = self.label(raw)
            last = read(f, self.second(first) if first else os.fstat(f.fileno()).st_size - LABEL, LABEL)
        good = [label for label in (first, self.label(last)) if label]
        fits = [x for x in good if x.folder == folder_id and self.file_name(folder_id, x.name) == file_name]
        if not good:
            versions = [x[7] for x in (raw, last) if x[:7] == b"TFLABEL"]
            if versions and max(versions) > 1:
                raise Damaged("was made by a newer version of the app")
            raise Damaged("belongs to another vault" if versions else "has lost its name")
        if not fits:
            raise Damaged("is in a wrong place")
        label = max(fits)
        if label.kind not in (FILE, FOLDER):
            raise Damaged("is something that only a newer version of the app knows")
        return label

    @staticmethod
    def end(label):
        """Where the contents of a file end."""
        return LABEL + label.size + TAG * pieces(label.size)

    @staticmethod
    def second(label):
        """Where the second label of a file starts."""
        return LABEL if label.kind == FOLDER else (Vault.end(label) + LABEL - 1) // LABEL * LABEL

    def read(self, folder_id, file_name, label):
        """What is in the file, piece by piece: how long each one is, and its contents, or None if they are damaged."""
        key = AESGCM(hkdf(self.contents, label.header[1:33], label.item, 32))
        end, number = self.end(label), pieces(label.size)
        with open(os.path.join(self.place(folder_id), file_name), "rb") as f:
            for n in range(number):
                at, to = max(LABEL, PIECE * n), min(PIECE * (n + 1), end)
                nonce = label.header[33:] + struct.pack(">IB", n, n == number - 1)
                try:
                    yield to - at - TAG, key.decrypt(nonce, read(f, at, to - at), None)
                except InvalidTag:
                    yield to - at - TAG, None

    def files(self, folder_id):
        try:
            return sorted(os.listdir(self.place(folder_id)))
        except OSError:
            return []

    def folders(self):
        """
        Which item leads to each folder: its count, the folder that it lies in, and its file there. After somebody has
        copied a newer copy of a vault over an older one, there can be two, and the one with the greater count is right.
        """
        ways, todo = {self.first_folder: [(0, None, None)]}, [self.first_folder]
        while todo:
            folder_id = todo.pop()
            for file_name in self.files(folder_id):
                try:
                    # Nothing else is as short as the item of a folder.
                    if os.path.getsize(os.path.join(self.place(folder_id), file_name)) > 2 * LABEL:
                        continue
                    label = self.item(folder_id, file_name)
                except (Damaged, OSError):
                    continue
                if label.kind != FOLDER:
                    continue
                if label.item not in ways:
                    ways[label.item] = []
                    todo.append(label.item)
                ways[label.item].append((label.count, folder_id, file_name))
        right = {item: max(all_ways) for item, all_ways in ways.items()}
        while True:
            reached = {self.first_folder}
            while True:
                more = {item for item, way in right.items() if way[1] in reached} - reached
                if not more:
                    break
                reached |= more
            # Old copies that somebody put back can make folders that are only inside each other.
            others = [(way, item) for item, all_ways in ways.items() for way in all_ways if item not in reached and way[1] in reached]
            if not others:
                return right
            way, item = max(others)
            right[item] = way


# The readable copy


def count(n, one):
    return "%d %s%s" % (n, one, "" if n == 1 else "s")


def cut(text, most):
    """Its beginning, as long as a name on a disk can be."""
    while len(text.encode("utf-8")) > most:
        text = text[:-1]
    return text


def free_path(folder, name, more=""):
    """Where the item can go here. Not every computer takes each name, and some take a.txt and A.txt for the same."""
    bad = '<>:"/\\|?*' if os.name == "nt" else "/"
    name = "".join("_" if c in bad or c < " " else c for c in name)
    if os.name == "nt":
        name = name.rstrip(". ") or "_"
    stem, ending = os.path.splitext(name)
    if len(ending) > 20:
        stem, ending = name, ""
    number = 1
    while True:
        rest = more + ("" if number == 1 else " (%d)" % number) + ending
        path = os.path.join(folder, cut(stem, 255 - len(rest.encode("utf-8"))) + rest)
        if not os.path.lexists(path):
            return path
        number += 1


def set_time(path, ms):
    try:
        os.utime(path, ns=(ms * 10**6, ms * 10**6))
    except (OSError, OverflowError):
        pass  # A date that this computer can't keep.


def write_file(vault, folder_id, file_name, label, folder, name):
    """Returns how many bytes are lost."""
    path, lost = free_path(folder, name), 0
    with open(path, "xb") as out:
        for size, piece in vault.read(folder_id, file_name, label):
            lost += size if piece is None else 0
            out.write(bytes(size) if piece is None else piece)
    if lost and lost == label.size:
        os.remove(path)
        raise Damaged("is damaged everywhere")
    if lost:
        damaged = free_path(folder, name, " (damaged)")
        os.rename(path, damaged)
        path = damaged
    set_time(path, label.modified)
    return lost


def copy(vault, out):
    files, problems, times = 0, [], []
    ways = vault.folders()
    todo = [(vault.first_folder, out, "")]
    while todo:
        folder_id, here, shown = todo.pop()
        if not os.path.isdir(vault.place(folder_id)):
            problems.append("%s: what was in this folder is gone. If it was empty, nothing is missing" % (shown or "The vault"))
        for file_name in vault.files(folder_id):
            what = "%sdata/%s/%s" % (shown and shown + ": ", base32(folder_id), file_name)
            try:
                label = vault.item(folder_id, file_name)
                name = label.name.decode("utf-8", "replace")
                what = shown + "/" + name if shown else name
                if label.kind == FILE:
                    lost = write_file(vault, folder_id, file_name, label, here, name)
                    files += 1
                    if lost:
                        problems.append("%s: is damaged. %s of %d can't be read, and zeros are in their place" % (what, count(lost, "byte"), label.size))
                elif label.item not in ways:
                    raise Damaged("isn't as long as it should be")
                elif ways[label.item][1:] == (folder_id, file_name):
                    path = free_path(here, name)
                    os.mkdir(path)
                    times.append((path, label.modified))
                    todo.append((label.item, path, what))
            except Damaged as e:
                # Other programs put files of their own into every folder.
                if ITEM.fullmatch(file_name) or str(e) == "is in a wrong place":
                    problems.append("%s: %s. It was left out" % (what, e))
            except OSError as e:
                problems.append("%s: %s. It was left out" % (what, e.strerror))
    for path, ms in reversed(times):
        set_time(path, ms)
    return files, len(times), problems


def main():
    args = argparse.ArgumentParser(description="Writes a readable copy of a vault into a new folder.")
    args.add_argument("vault", help="the vault's folder, the one with vault.key in it")
    args.add_argument("copy", help="a new folder for the readable copy")
    args = args.parse_args()
    if not os.path.isdir(args.vault):
        sys.exit("There is no folder %s." % args.vault)
    if os.path.exists(args.copy) and (not os.path.isdir(args.copy) or os.listdir(args.copy)):
        sys.exit("There is something in %s already. Please name a new folder." % args.copy)
    if os.path.realpath(args.copy).startswith(os.path.realpath(args.vault) + os.sep):
        sys.exit("The readable copy can't go into the vault.")
    typed = getpass.getpass("Password: ") if sys.stdin.isatty() else sys.stdin.readline().rstrip("\n")
    vault = open_vault(args.vault, password_bytes(typed))
    os.makedirs(args.copy, exist_ok=True)
    files, folders, problems = copy(vault, args.copy)
    what = count(files, "file") + " in " + count(folders, "folder")
    print("%s, now in %s, where everybody can read them." % (what, args.copy), flush=True)
    for p in problems:
        print("Not whole: " + p + ".", file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
