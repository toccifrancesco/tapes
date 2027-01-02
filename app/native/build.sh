#!/bin/bash
# Makes the native library in ../src/main/jniLibs, which is committed: the app builds without any of this.
# Needs the Android NDK (r28 or later). Sources are downloaded, checked, and built in $WORK, outside the project.
#   native/build.sh asr
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
WORK=${WORK:-${XDG_CACHE_HOME:-$HOME/.cache}/tapes-native}
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/* | sort -V | tail -1)}
bin=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
CC=$bin/aarch64-linux-android29-clang
out=$here/../src/main/jniLibs/arm64-v8a
mkdir -p "$WORK" "$out"

asr() { # TinyASR, Apache 2.0. Needs Rust with the aarch64-linux-android target (rustup).
    local commit=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
    cd "$WORK"
    if [ ! -d tinyasr ]; then git init -q tinyasr; git -C tinyasr remote add origin https://github.com/dkaraush/tinyasr; fi
    cd tinyasr
    # Without the models: hundreds of MB that the app downloads by itself.
    [ "$(git rev-parse -q --verify HEAD || true)" = $commit ] || { git fetch -q --depth 1 --filter=blob:none origin $commit; git sparse-checkout set src include; git checkout -q $commit; }
    PATH=$HOME/.cargo/bin:$PATH CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$CC cargo build -q --release --features c-api --target aarch64-linux-android
    $CC -O3 -shared -fPIC -fvisibility=hidden -Iinclude "$here/asr.c" target/aarch64-linux-android/release/libtinyasr.a -lm -ldl -s -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--gc-sections -o "$out/libtapesasr.so"
    ls -l "$out/libtapesasr.so"
}

for part in "$@"; do $part; done
