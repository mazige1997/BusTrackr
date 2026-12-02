#!/bin/bash
# 本地构建 JNI 库：需要 Android NDK 27 + cargo-ndk
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_HOME}/ndk/27.2.12479018}"
cd "$HERE/rust"
# cargo-ndk >= 4 通过 ANDROID_NDK_HOME 定位 NDK
cargo ndk \
  -t arm64-v8a -t armeabi-v7a -t x86_64 \
  -o ../app/src/main/jniLibs build --release
echo "RUST BUILD OK -> $HERE/app/src/main/jniLibs"
