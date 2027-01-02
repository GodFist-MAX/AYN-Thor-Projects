#!/usr/bin/env python3
"""Writes a readable copy of a vault into a new folder, on a computer and without the app.

    pip install --upgrade cryptography
    python3 vault_reader.py "My vault" "Readable copy"

It was written from VAULT.md alone and shares no code with the app. It changes nothing in the vault. What is damaged is
named and left out.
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
LABEL = 4096
CONTENTS = 2 * LABEL
HEADER = 40
PIECE = 65536
FILE, FOLDER = 1, 2
ITEM = re.compile("[a-z2-7]{32}")

# The count comes first, so that the newer one of two labels is the greater one.
Label = namedtuple("Label", "count kind modified item folder name")


class Damaged(Exception):
    pass


def base32(data):
    return base64.b32encode(data).decode("ascii").rstrip("=").lower()


def hkdf(key, salt, info, length):
    return HKDF(algorithm=SHA256(), length=length, salt=salt, info=info).derive(key)


# The key file


def read_key_file(path):
    """Its bytes, or None if it isn't there or is damaged."""
    try:
        with open(path, "rb") as f:
            raw = f.read(KEY_FILE + 1)
    except OSError:
        return None
    whole = len(raw) == KEY_FILE and raw[:7] == b"TFVAULT" and hashlib.sha256(raw[:136]).digest() == raw[136:]
    return raw if whole else None


def password_bytes(text):
    plain = "".join(" " if unicodedata.category(c) == "Zs" else c for c in text)
    return unicodedata.normalize("NFC", plain).encode("utf-8")


def open_key_file(raw, password):
    """The master key, or None if this isn't the password."""
    function, memory, passes, lanes = struct.unpack(">4I", raw[28:44])
    if raw[7] != 1 or function != 1:
        sys.exit("This vault has a newer format than this program knows.")
    if not 8192 <= memory <= 1 << 20 or not 1 <= passes <= 100 or not 1 <= lanes <= 16:
        sys.exit("The key file asks for a password function that no vault of the app uses.")
    key = Argon2id(salt=raw[44:76], length=32, iterations=passes, lanes=lanes, memory_cost=memory).derive(password)
    try:
        return AESGCM(key).decrypt(raw[76:88], raw[88:136], raw[:76])
    except InvalidTag:
        return None


def open_vault(folder, password):
    files = [read_key_file(os.path.join(folder, name)) for name in ("vault.key", "vault-copy.key")]
    files = [raw for raw in files if raw]
    if not files:
        sys.exit("There is no vault in this folder, or both of its key files are damaged.")
    for raw in dict.fromkeys(files):
        master = open_key_file(raw, password)
        if master:
            return Vault(folder, raw[8:24], master)
    sys.exit("This is not the password of this vault.")


# What is in the vault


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
        """What is in it, or None if it is damaged."""
        if raw[:8] != b"TFLABEL\x01":
            return None
        try:
            record = self.labels.decrypt(raw[8:20], raw[20:], raw[:8])
        except InvalidTag:
            return None
        kind, count, modified, item, folder, length = struct.unpack(">BQq16s16sH", record[:51])
        return Label(count, kind, modified, item, folder, record[51:51 + length])

    def item(self, folder_id, file_name):
        """The label that counts for a file in this folder."""
        with open(os.path.join(self.place(folder_id), file_name), "rb") as f:
            raw = f.read(2 * LABEL)
        good = [label for label in (self.label(raw[:LABEL]), self.label(raw[LABEL:])) if label]
        fits = [x for x in good if x.folder == folder_id and self.file_name(folder_id, x.name) == file_name]
        if not good:
            raise Damaged("has lost its name")
        if not fits:
            raise Damaged("is in a wrong place")
        return max(fits)

    def pieces(self, folder_id, file_name, item_id):
        """What is in the file, piece by piece. Each one was checked before it comes out."""
        with open(os.path.join(self.place(folder_id), file_name), "rb") as f:
            size = os.fstat(f.fileno()).st_size
            f.seek(CONTENTS)
            header = f.read(HEADER)
            if len(header) < HEADER or header[0] != HEADER:
                raise Damaged("is damaged or was changed")
            key = AESGCM(hkdf(self.contents, header[1:33], item_id, 32))
            at, number = CONTENTS + HEADER, 0
            while True:
                end = min(PIECE * (number + 1), size)
                nonce = header[33:] + struct.pack(">IB", number, end == size)
                try:
                    yield key.decrypt(nonce, f.read(end - at), None)
                except InvalidTag:
                    raise Damaged("is damaged or was changed") from None
                if end == size:
                    return
                at, number = end, number + 1


# The readable copy


def count(n, one):
    return "%d %s%s" % (n, one, "" if n == 1 else "s")


def cut(text, most):
    """Its beginning, as long as a name on a disk can be."""
    while len(text.encode("utf-8")) > most:
        text = text[:-1]
    return text


def free_path(folder, name):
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
        rest = ending if number == 1 else " (%d)%s" % (number, ending)
        path = os.path.join(folder, cut(stem, 255 - len(rest.encode("utf-8"))) + rest)
        if not os.path.lexists(path):
            return path
        number += 1


def set_time(path, ms):
    try:
        os.utime(path, ns=(ms * 10**6, ms * 10**6))
    except (OSError, OverflowError):
        pass  # A date that this computer can't keep.


def write_file(vault, folder_id, file_name, item_id, path):
    with open(path, "xb") as out:
        try:
            for piece in vault.pieces(folder_id, file_name, item_id):
                out.write(piece)
        except Damaged:
            out.close()
            os.remove(path)
            raise


def copy(vault, out):
    files, problems, times = 0, [], []
    seen = {vault.first_folder}
    todo = [(vault.first_folder, out, "")]
    while todo:
        folder_id, here, shown = todo.pop()
        try:
            names = sorted(n for n in os.listdir(vault.place(folder_id)) if ITEM.fullmatch(n))
        except FileNotFoundError:
            problems.append("%s: what was in this folder is gone" % (shown or "The vault"))
            continue
        for file_name in names:
            what = "%sdata/%s/%s" % (shown and shown + ": ", base32(folder_id), file_name)
            try:
                label = vault.item(folder_id, file_name)
                name = label.name.decode("utf-8", "replace")
                what = shown + "/" + name if shown else name
                path = free_path(here, name)
                if label.kind == FILE:
                    write_file(vault, folder_id, file_name, label.item, path)
                    set_time(path, label.modified)
                    files += 1
                elif label.kind == FOLDER and label.item not in seen:
                    seen.add(label.item)
                    os.mkdir(path)
                    times.append((path, label.modified))
                    todo.append((label.item, path, what))
                else:
                    raise Damaged("is in a wrong place")
            except Damaged as e:
                problems.append("%s: %s" % (what, e))
    for path, ms in reversed(times):
        set_time(path, ms)
    return files, len(seen) - 1, problems


def main():
    args = argparse.ArgumentParser(description="Writes a readable copy of a vault into a new folder.")
    args.add_argument("vault", help="the vault's folder, the one with vault.key in it")
    args.add_argument("copy", help="a new folder for the readable copy")
    args = args.parse_args()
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
        print("Left out: " + p, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
