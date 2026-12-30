#!/usr/bin/env python3
"""Stage selected, verified Xiyu 0.0.2 components without importing private assets or DEX files."""

import argparse
import hashlib
from pathlib import Path
import re
import shutil
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
APK_SHA256 = "ab8a9ff8ec2e5cb583d409cc64d0766be10d55bcb552190c2828b0ef080c9b15"
LIB = "lib/arm64-v8a/"


def files(names):
    """Map the pinned release's voice, language model and user dictionary files to Gradle inputs."""
    result = {
        "assets/mozc/user_dictionary.db": "ja-userdict/assets/mozc/user_dictionary.db",
        "assets/voice/silero_vad.onnx": "voice-prebuilt/assets/voice/silero_vad.onnx",
    }
    for name in names:
        if not name.startswith(LIB):
            continue
        filename = name[len(LIB):]
        if filename in ("libonnxruntime.so", "libsherpa-onnx-jni.so"):
            runtime = "voice"
        elif re.fullmatch(r"lib(?:kotomo-llm|llama|ggml[-a-z0-9_.]*)\.so", filename):
            runtime = "llm"
        else:
            continue
        result[name] = f"{runtime}-prebuilt/jniLibs/arm64-v8a/{filename}"
    return result


def digest(path):
    """Read large inputs in chunks and verify the release before opening the archive."""
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    """Only stage missing runtime files. Never replace a different local build."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, help="xiyu-0.0.2-arm64-v8a.apk")
    parser.add_argument("--with-mozc", action="store_true",
                        help="also restore the phone's Mozc library and data for local builds without Bazel")
    args = parser.parse_args()
    if digest(args.apk) != APK_SHA256:
        parser.error("Expected the original Xiyu v0.0.2 arm64-v8a release APK")
    with ZipFile(args.apk) as archive:
        paths = files(archive.namelist())
        if args.with_mozc:
            paths[LIB + "libkotomo_mozc.so"] = "mozc-prebuilt/jniLibs/arm64-v8a/libkotomo_mozc.so"
            paths["assets/mozc.data"] = "mozc-prebuilt/assets/mozc.data"
        for name, relative in paths.items():
            target = ROOT / "build" / relative
            if target.exists() and digest(target) != hashlib.sha256(archive.read(name)).hexdigest():
                parser.error(f"{relative} differs from v0.0.2. Keep your local build or use a fresh directory.")
        for name, relative in paths.items():
            target = ROOT / "build" / relative
            if not target.exists():
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.open(name) as src, target.open("xb") as dest:
                    shutil.copyfileobj(src, dest)
    print(f"Verified Xiyu v0.0.2 and prepared {len(paths)} files for arm64-v8a")


if __name__ == "__main__":
    main()
