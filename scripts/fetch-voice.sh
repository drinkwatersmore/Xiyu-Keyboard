#!/usr/bin/env bash
# Fetches the bundled voice typing parts into build/voice-prebuilt (read by app/build.gradle.kts):
# sherpa-onnx's Android libraries (JNI + ONNX Runtime) and the Silero voice-activity detector from
# k2-fsa/sherpa-onnx's GitHub releases (Apache-2.0). The speech model, Fun-ASR-Nano (about 1 GB),
# is downloaded by the app on first use (SpeechModel); BUNDLE_MODEL=1 also packs it into the APK
# (an APK over 1 GB).
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=v1.13.8
BASE=https://github.com/k2-fsa/sherpa-onnx/releases/download
OUT=build/voice-prebuilt
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
rm -rf "$OUT/assets/voice"
mkdir -p "$OUT/jniLibs" "$OUT/assets/voice"
curl -fsSL -o "$TMP/android.tar.bz2" "$BASE/$VERSION/sherpa-onnx-$VERSION-android.tar.bz2"
curl -fsSL -o "$OUT/assets/voice/silero_vad.onnx" "$BASE/asr-models/silero_vad.onnx"
tar -xjf "$TMP/android.tar.bz2" -C "$TMP"
ABIS=("$@")
[ ${#ABIS[@]} -eq 0 ] && ABIS=(arm64-v8a x86_64)
for a in "${ABIS[@]}"; do
  mkdir -p "$OUT/jniLibs/$a"
  cp "$TMP/jniLibs/$a/libsherpa-onnx-jni.so" "$TMP/jniLibs/$a/libonnxruntime.so" "$OUT/jniLibs/$a/"
done
if [[ "${BUNDLE_MODEL:-0}" == 1 ]]; then
  # The same files the app downloads (SpeechModel.FILES), from Hugging Face.
  hub=https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/resolve/main
  mkdir -p "$OUT/assets/voice/funasr-nano/Qwen3-0.6B"
  for f in encoder_adaptor.int8.onnx llm.int8.onnx embedding.int8.onnx Qwen3-0.6B/tokenizer.json Qwen3-0.6B/vocab.json Qwen3-0.6B/merges.txt; do
    curl -fsSL -o "$OUT/assets/voice/funasr-nano/$f" "$hub/$f"
  done
fi
echo "voice: $OUT ready"
