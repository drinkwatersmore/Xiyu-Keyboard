#!/usr/bin/env bash
# Fetches utuhiro78's mozcdic-ut word lists (GitHub) and builds the bundled Japanese word list
# build/ja-userdict/assets/mozc/user_dictionary.db (scripts/build-ja-userdict.py), which the app
# build packs and the keyboard installs as Mozc's user dictionary.
# Licenses: jawiki CC BY-SA 4.0 (Wikipedia titles), NEologd and SudachiDict and personal-names
# Apache-2.0, place-names public domain (Japan Post).
set -euo pipefail
cd "$(dirname "$0")/.."
src=.deps/mozcdic-ut
mkdir -p "$src"
for name in jawiki neologd sudachidict personal-names place-names; do
  repo="mozcdic-ut-$name"
  if [[ -d "$src/$repo/.git" ]]; then git -C "$src/$repo" pull -q --ff-only; else git clone -q --depth 1 "https://github.com/utuhiro78/$repo" "$src/$repo"; fi
done
python3 scripts/build-ja-userdict.py "$src" build/ja-userdict/assets/mozc/user_dictionary.db
