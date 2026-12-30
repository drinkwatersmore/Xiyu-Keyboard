#!/usr/bin/env bash
# Builds the writing assistant's on-device model runtime into build/llm-prebuilt (read by
# app/build.gradle.kts): llama.cpp (ggml-org/llama.cpp, MIT) and Kotomo's small wrapper
# (app/src/main/cpp/llm), with the NDK. The model itself, Qwen3-4B-Instruct-2507 (Q4_K_M GGUF,
# about 2.5 GB, Apache-2.0), is downloaded by the app when the person asks (WritingModel).
#   scripts/build-llm.sh [abi...]     default: arm64-v8a x86_64
# ggml's CPU code is built once per instruction-set level and the fastest one the phone supports
# is picked when the app starts (GGML_CPU_ALL_VARIANTS).
set -euo pipefail
cd "$(dirname "$0")/.."
TAG=b12816
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME to the Android SDK}}
NDK=$SDK/ndk/30.0.16248370
OUT=build/llm-prebuilt
WORK=build/llm-work
SRC=$WORK/llama.cpp
if [ ! -d "$SRC" ]; then
  git clone --quiet --depth 1 --branch "$TAG" https://github.com/ggml-org/llama.cpp.git "$SRC"
fi
ABIS=("$@")
[ ${#ABIS[@]} -eq 0 ] && ABIS=(arm64-v8a x86_64)
STRIP=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -1)
for a in "${ABIS[@]}"; do
  cmake -S app/src/main/cpp/llm -B "$WORK/$a" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$a" -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release \
    -DLLAMA_SRC="$PWD/$SRC" -DBUILD_SHARED_LIBS=ON \
    -DGGML_NATIVE=OFF -DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON -DGGML_LLAMAFILE=OFF -DGGML_OPENMP=OFF
  cmake --build "$WORK/$a" -j"$(nproc)"
  mkdir -p "$OUT/jniLibs/$a"
  rm -f "$OUT/jniLibs/$a"/*.so
  find "$WORK/$a" -name 'lib*.so' -exec cp {} "$OUT/jniLibs/$a/" \;
  "$STRIP" --strip-unneeded "$OUT/jniLibs/$a"/*.so
done
echo "llm: $OUT ready"
