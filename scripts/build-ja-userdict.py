#!/usr/bin/env python3
"""Builds the bundled Japanese word list as a Mozc user dictionary (user_dictionary.db).

Reads utuhiro78's mozcdic-ut dictionaries (GitHub: mozcdic-ut-jawiki, -neologd, -sudachidict,
-personal-names, -place-names; each repository holds one `<name>.txt.bz2` of
`reading<TAB>lid<TAB>rid<TAB>cost<TAB>surface` lines) and keeps the words most likely to be useful
on a phone:

- words written with at least one kanji that all three general sources (Wikipedia titles,
  NEologd, SudachiDict) list with the same reading;
- personal and place names that at least one general source also lists.

Kana-only words (Mozc converts those anyway) and readings shorter than two kana are left out.
The result is a plain serialized `mozc.user_dictionary.UserDictionaryStorage` (Mozc 3.35
`protocol/user_dictionary_storage.proto`), which Mozc reads from its profile directory at start;
Mozc adds a cost penalty that grows with the number of entries, so a large list never outranks
the system dictionary's words.

Usage: build-ja-userdict.py <directory with the mozcdic-ut-* checkouts> <output user_dictionary.db>
"""
import bz2
import re
import sys
from pathlib import Path

GENERAL = ["jawiki", "neologd", "sudachidict"]
NAMES = {"personal-names": 5, "place-names": 9}  # PosType PERSONAL_NAME, PLACE_NAME
NOUN = 1
KANJI = re.compile(r"[㐀-䶿一-鿿豈-﫿々〆ヶ]")
HIRAGANA = re.compile(r"^[ぁ-ゖー]+$")
MAX_LEN = 24


def katakana(s: str) -> str:
    return "".join(chr(ord(c) + 0x60) if "ぁ" <= c <= "ゖ" else c for c in s)


def read(root: Path, name: str) -> set:
    words = set()
    path = root / f"mozcdic-ut-{name}" / f"mozcdic-ut-{name}.txt.bz2"
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) != 5:
                continue
            reading, surface = p[0], p[4]
            if len(reading) < 2 or len(surface) > MAX_LEN or not HIRAGANA.match(reading):
                continue
            if surface in (reading, katakana(reading)) or "\t" in surface:
                continue
            words.add((reading, surface))
    return words


def varint(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def field(number: int, payload: bytes) -> bytes:
    return varint(number << 3 | 2) + varint(len(payload)) + payload


def entry(reading: str, surface: str, pos: int) -> bytes:
    # Entry: key = 1, value = 2, pos = 5 (enum, varint).
    return field(1, reading.encode()) + field(2, surface.encode()) + varint(5 << 3) + varint(pos)


def main() -> None:
    root, out = Path(sys.argv[1]), Path(sys.argv[2])
    general = [read(root, n) for n in GENERAL]
    everywhere = set.intersection(*general)
    anywhere = set.union(*general)
    chosen = {w: NOUN for w in everywhere if KANJI.search(w[1])}
    for name, pos in NAMES.items():
        for w in read(root, name) & anywhere:
            chosen[w] = pos
    body = bytearray()
    body += varint(1 << 3) + varint(0x4B4F544F)  # id = 1 ("KOTO")
    body += field(3, "Kotomo bundled (mozcdic-ut)".encode())
    for (reading, surface), pos in sorted(chosen.items()):
        body += field(4, entry(reading, surface, pos))
    storage = varint(1 << 3) + varint(1) + field(2, bytes(body))  # version = 1, dictionaries = 2
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(storage)
    by_pos = {p: sum(1 for v in chosen.values() if v == p) for p in sorted(set(chosen.values()))}
    print(f"ja userdict: {len(chosen)} words {by_pos}, {len(storage) / 1e6:.1f} MB -> {out}")


if __name__ == "__main__":
    main()
