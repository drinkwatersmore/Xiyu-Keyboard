#!/usr/bin/env python3
"""Check the Xiyu gitlinks, or restore them from a source ZIP without a parent repository."""

import argparse
import configparser
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
ENGINES = ("librime", "leveldb", "marisa-trie", "yaml-cpp", "opencc", "heliboard", "mozc")
DATA = ("rime-luna-pinyin", "rime-prelude", "rime-essay", "rime-stroke")


def git(*args, stdin=None):
    """Run Git only in the project directory. Leave diagnostic output on stderr."""
    return subprocess.run(["git", *args], cwd=ROOT, input=stdin, stdout=subprocess.PIPE,
                          check=True, encoding="utf-8").stdout.strip()


def read_pins():
    """Read commits from the build lock and check the configured paths and URLs before fetching."""
    lock = json.loads((ROOT / "build-lock.json").read_text(encoding="utf-8"))
    config = configparser.ConfigParser(interpolation=None)
    config.read(ROOT / ".gitmodules", encoding="utf-8")
    pins = {}
    for name in ENGINES + DATA:
        path = "third_party/" + name
        module = config[f'submodule "{path}"']
        item = lock["upstreams" if name in ENGINES else "dataSources"][name]
        if module["path"] != path or module["url"] != item["url"]:
            raise ValueError(f"{path}: .gitmodules and build-lock.json disagree")
        if not re.fullmatch("[0-9a-f]{40}", item["commit"]):
            raise ValueError(f"{path}: invalid commit in build-lock.json")
        pins[path] = item["commit"]
    if len(config.sections()) != len(pins):
        raise ValueError("Unexpected .gitmodules section. Check the build lock.")
    return pins


def check_index(pins):
    """Return missing gitlinks. Never replace an indexed file, conflict or different pin."""
    missing = pins.copy()
    for line in git("ls-files", "--stage", "--", *pins).splitlines():
        fields, path = line.split("\t", 1)
        if path not in pins or fields != f"160000 {pins[path]} 0":
            raise ValueError(f"{path}: unexpected index entry. No files were replaced.")
        del missing[path]
    return missing


def check_directories(pins):
    """Refuse paths that would hide existing source or change an edited submodule."""
    for path, commit in pins.items():
        folder = ROOT / path
        if folder.resolve() != folder or (folder.exists() and not folder.is_dir()):
            raise ValueError(f"{path}: expected a directory, not a file or a link")
        if not folder.exists() or not any(folder.iterdir()):
            continue
        if not (folder / ".git").exists():
            raise ValueError(f"{path}: contains source without Git metadata. "
                             "Skip setup for a full source distribution.")
        if git("-C", path, "rev-parse", "HEAD") != commit or git("-C", path, "status", "--porcelain"):
            raise ValueError(f"{path}: different checkout or local changes. Inspect it first.")


def main():
    """Validate the index offline, or initialize only the pinned top-level dependencies."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="validate the Git index offline, without changes")
    args = parser.parse_args()
    if any(key in os.environ for key in ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE")):
        raise ValueError("Unset GIT_DIR, GIT_WORK_TREE and GIT_INDEX_FILE first.")
    pins = read_pins()
    if not args.check:
        check_directories(pins)
    if not (ROOT / ".git").exists():
        if args.check:
            raise ValueError("No local Git index. Run setup without --check in a source ZIP.")
        git("init", "--quiet")
    if Path(git("rev-parse", "--show-toplevel")).resolve() != ROOT:
        raise ValueError("Unexpected repository root")
    missing = check_index(pins)
    if missing and args.check:
        raise ValueError("Missing gitlinks: " + ", ".join(missing))
    if missing:
        lines = "".join(f"160000 {sha}\t{path}\n" for path, sha in missing.items())
        git("update-index", "--add", "--index-info", stdin=lines)
    if not args.check:
        git("submodule", "update", "--init", "--checkout", "--depth", "1", "--jobs", "4", "--", *pins)
        for path, commit in pins.items():
            if git("-C", path, "rev-parse", "HEAD") != commit:
                raise ValueError(f"Checkout does not match {path}")
    print(f"Verified {len(pins)} pinned gitlinks" + ("" if args.check else " and checkouts"))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, configparser.Error, subprocess.CalledProcessError) as error:
        sys.exit(f"setup-submodules: {error}")
