#!/bin/bash
# Makes the native library in ../src/main/jniLibs, which is committed: the app builds without any of this.
# Needs the Android NDK (r28 or later). Sources are downloaded, checked, and built in $WORK, outside the project.
#   native/build.sh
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
    $CC -O3 -shared -fPIC -Iinclude "$here/mp3.c" libmp3lame/.libs/libmp3lame.a -lm -s -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -o "$out/libclaudiomp3.so"
    ls -l "$out/libclaudiomp3.so"
}

mp3
