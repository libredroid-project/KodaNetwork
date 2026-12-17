#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Linux x86_64. Needs NDK 27, cmake, ninja, gcc, zlib headers, JDK 21 and Python 3.
# Use a clean build directory. Place the pinned upstream tarball there to build offline.
set -euo pipefail
export LC_ALL=C SOURCE_DATE_EPOCH=1797510832
root=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "${1:?Pass a build directory}"
dir=$(cd "$1" && pwd)
cd "$dir"
source_tree=libarchive-3.8.11
archive=$source_tree.tar.xz
if [[ ! -f $archive ]]; then
    curl -fsSL --retry 3 "https://github.com/libarchive/libarchive/releases/download/v3.8.11/$archive" -o "$archive"
fi
echo "a3dc0872b1b39da34dc18ef1b944f0f11ffd37425d70ae04be679279f1cf43d2  $archive" | sha256sum -c -
if [[ -e "$source_tree" ]]; then echo "Use a clean build directory" >&2; exit 1; fi
tar xf "$archive"
python3 "$root/tools/rar5_stored_checksum.py" "$source_tree"
ndk=${ANDROID_NDK_ROOT:-$HOME/Android/Sdk/ndk/27.0.12077973}
native="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
for arch in android host; do
    args=()
    for option in OPENSSL MD LIBB2 LZ4 LZO LZMA ZSTD BZip2 LIBXML2 BSDXML EXPAT PCREPOSIX PCRE2POSIX TAR CPIO CAT UNZIP XATTR ACL ICONV TEST INSTALL; do
        args+=("-DENABLE_$option=OFF")
    done
    if [[ $arch == android ]]; then
        args+=("-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON)
        cc=("$native/aarch64-linux-android26-clang" -Wl,-z,max-page-size=16384)
    else
        cc=(gcc "-I$JAVA_HOME/include" "-I$JAVA_HOME/include/linux")
    fi
    cmake -S "$source_tree" -B "$arch" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
        -DBUILD_SHARED_LIBS=OFF -DENABLE_ZLIB=ON "-DCMAKE_C_FLAGS=-ffile-prefix-map=$PWD=. -fvisibility=hidden -ffunction-sections -fdata-sections" "${args[@]}"
    cmake --build "$arch" --target archive_static --parallel 5
    "${cc[@]}" -Wall -Wextra -Werror -fPIC -O2 -shared -fvisibility=hidden -DLIBARCHIVE_STATIC "-I$source_tree/libarchive" \
        "$root/app/src/main/cpp/KodaRar.c" "$arch/libarchive/libarchive.a" -lz \
        -Wl,--exclude-libs,ALL -Wl,-z,defs,-z,now,-z,relro,--gc-sections,--build-id=none \
        -Wl,-Map,"$arch/rar.map" -Wl,-soname,libkoda_rar.so -o "$arch/libkoda_rar.so"
    "$native/llvm-strip" --strip-unneeded "$arch/libkoda_rar.so"
done
"$native/llvm-readelf" -lW android/libkoda_rar.so | awk '$1=="LOAD" {n++; if ($NF!="0x4000" && $NF!="0x10000") bad=1} END {exit (!n || bad)}'
python3 "$root/tools/rar_reader_notices.py" "$source_tree" android/rar.map > libarchive.txt
python3 "$root/tools/test_rar_reader.py" "$dir"
sha256sum android/libkoda_rar.so libarchive.txt
