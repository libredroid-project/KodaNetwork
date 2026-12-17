#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Run in a clean working directory or at the root of the unpacked source archive.
# Requires Linux x86_64, Android NDK 27, Perl, make, CMake, Ninja, unzip and curl.
# Building from Git also requires Git, Gradle's JDK 21 and a JDK 17 toolchain.
# Pass the pinned Geyser-Spigot JAR as $1 to verify the JNI surface offline.
# The resulting .so is left under build/android. Check NATIVE_SHA in BedrockBridge
# if a different build path or toolchain generates a new hash.
set -euo pipefail
export LC_ALL=C
# OpenSSL records the build date and compiler flags in the shared object.
export SOURCE_DATE_EPOCH=1797510832
export ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$HOME/Android/Sdk/ndk/27.0.12077973}"
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
revision=0167dc54ac4ae6437965cef679e1a3d5a6de76f8
if [[ ! -d libdc-java ]]; then
    git clone --filter=blob:none --no-checkout https://github.com/opencollab-incubator/libdatachannel-java.git libdc-java
    git -C libdc-java checkout --detach "$revision"
    git -C libdc-java submodule update --init --depth 1 jni/libdatachannel
    git -C libdc-java/jni/libdatachannel submodule update --init --depth 1 --jobs 4
fi
if [[ -d libdc-java/.git ]]; then
    [[ $(git -C libdc-java rev-parse HEAD) == "$revision" ]]
    (cd libdc-java && bash gradlew --max-workers=3 :compileJava)
fi
test -s libdc-java/jni/generated/tel_schich_libdatachannel_LibDataChannelNative.h
test -s libdc-java/jni/generated/jni-c-to-java.c

geyser="${1:-Geyser-1342.jar}"
if [[ ! -f "$geyser" && $# -eq 0 ]]; then
    curl -fsSL --retry 3 'https://download.geysermc.org/v2/projects/geyser/versions/2.12.2/builds/1342/downloads/spigot' -o "$geyser"
fi
echo "b1344de7ba0e01519e203f0172c4e3550b171a3e1bbf57199532c2394d70f156  $geyser" | sha256sum -c -
if [[ ! -f openssl-3.5.10.tar.gz ]]; then
    curl -fsSL --retry 3 https://github.com/openssl/openssl/releases/download/openssl-3.5.10/openssl-3.5.10.tar.gz -o openssl-3.5.10.tar.gz
fi
echo '809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03  openssl-3.5.10.tar.gz' | sha256sum -c -
(
    mkdir -p build/ssl-new
    prefix="$PWD/build/ssl-new"
    tar -xzf openssl-3.5.10.tar.gz
    cd openssl-3.5.10
    ./Configure android-arm64 -D__ANDROID_API__=26 no-shared no-tests no-apps no-docs no-module no-dso --prefix=/usr/local --openssldir=/system/etc/security --libdir=lib
    make -j6 build_libs
    make install_dev DESTDIR="$prefix"
)
ssl="$PWD/build/ssl-new/usr/local"
export PKG_CONFIG_LIBDIR="$ssl/lib/pkgconfig"
export PKG_CONFIG_PATH="$PKG_CONFIG_LIBDIR"
# The upstream target strips after linking. Omit the linker ID derived from local debug paths.
# The app authenticates the extracted asset with its full SHA-256.
cmake -S libdc-java/jni -B build/android -G Ninja \
 -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
 -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--build-id=none" \
 -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
 -DBUILD_SHARED_LIBS=OFF -DBUILD_SHARED_DEPS_LIBS=OFF -DOPENSSL_USE_STATIC_LIBS=TRUE \
 -DOPENSSL_ROOT_DIR="$ssl" -DOPENSSL_INCLUDE_DIR="$ssl/include" \
 -DOPENSSL_SSL_LIBRARY="$ssl/lib/libssl.a" -DOPENSSL_CRYPTO_LIBRARY="$ssl/lib/libcrypto.a" \
 -DPROJECT_VERSION=0.24.6.0 -DCMAKE_C_FLAGS="-ffile-prefix-map=$PWD=." \
 -DCMAKE_CXX_FLAGS="-ffile-prefix-map=$PWD=."
cmake --build build/android --target datachannel-java -j 5

lib=build/android/libdatachannel-java.so
unzip -p "$geyser" linux-glibc-aarch64/native/libdatachannel-java.so > build/reference.so
jni_exports() { llvm-nm -D "$1" | awk '/ T Java_/ {print $3}' | sort; }
jni_exports build/reference.so > build/reference.api
jni_exports "$lib" > build/android.api
test "$(wc -l < build/android.api)" -eq 80
diff -u build/reference.api build/android.api
if [[ -f libdc-java/build/classes/java/main/tel/schich/libdatachannel/LibDataChannelNative.class ]]; then
    javap -p -s -classpath "$geyser" tel.schich.libdatachannel.LibDataChannelNative > build/reference.jni
    javap -p -s -classpath libdc-java/build/classes/java/main tel.schich.libdatachannel.LibDataChannelNative > build/android.jni
    diff -u build/reference.jni build/android.jni
fi
llvm-readelf -lW "$lib" | awk '$1=="LOAD" {n++; if ($NF!="0x4000" && $NF!="0x10000") bad=1} END {exit (!n || bad)}'
sha256sum "$lib"
