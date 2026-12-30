#!/bin/bash
# Makes the native libraries in ../src/main/jniLibs, which are committed: the app builds without any of this.
# Needs the Android NDK (r28 or later). Sources are downloaded, checked, and built in $WORK, outside the project.
#   native/build.sh mp3 asr
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
WORK=${WORK:-${XDG_CACHE_HOME:-$HOME/.cache}/tapes-native}
NDK=${ANDROID_NDK_HOME:-$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/* | sort -V | tail -1)}
bin=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
CC=$bin/aarch64-linux-android29-clang
out=$here/../src/main/jniLibs/arm64-v8a
mkdir -p "$WORK" "$out"

mp3() { # LAME 3.100, LGPL: a library of its own, that can be replaced.
    local v=lame-3.100 sum=ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e
    cd "$WORK"
    [ -f $v.tar.gz ] || curl -sSfL -o $v.tar.gz https://downloads.sourceforge.net/project/lame/lame/3.100/$v.tar.gz
    echo "$sum  $v.tar.gz" | sha256sum -c --quiet
    rm -rf $v && tar xzf $v.tar.gz && cd $v
    CC=$CC AR=$bin/llvm-ar RANLIB=$bin/llvm-ranlib CFLAGS="-O3 -ffast-math -fPIC -fvisibility=hidden -Wno-error" \
        ./configure --host=aarch64-linux-android --disable-shared --enable-static --disable-frontend --disable-decoder >configure.txt 2>&1
    make -j"$(nproc)" >make.txt 2>&1
    $CC -O3 -shared -fPIC -Iinclude "$here/mp3.c" libmp3lame/.libs/libmp3lame.a -lm -s -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -o "$out/libtapesmp3.so"
    ls -l "$out/libtapesmp3.so"
}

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
