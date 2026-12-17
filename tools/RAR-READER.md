# KodaHosting RAR reader

This is the archive reader shipped with KodaHosting v0.149beta. It is an app component, with no standalone executable. The Java writer, JNI bridge and build and test scripts are GPL-3.0-only. The upstream libarchive release retains its own notices in the supplied archive. The app reproduces the applicable notices in `libarchive.txt`.

## Build and verify

Use Linux x86_64 with JDK 21, the Android NDK 27.0.12077973, Python 3, CMake, Ninja, GCC, zlib development headers and curl. Set JAVA_HOME and ANDROID_NDK_ROOT. In the unpacked source directory, run the following with a fresh build directory.

```sh
work=$(mktemp -d)
cp libarchive-3.8.11.tar.xz "$work/"
bash tools/build_rar_reader.sh "$work"
cmp "$work/libarchive.txt" app/src/main/assets/licenses/libarchive.txt
```

A checkout without the source tarball can skip the copy. The script downloads the pinned release and checks the SHA-256 digest before extraction. It writes the Android library to `android/libkoda_rar.so` in the build directory. It also builds the same decoder for the host and tests it using fixtures from the upstream archive. The Android build targets arm64-v8a with API level 26 and 16 KB ELF alignment. Update the library and its notices together after retesting.

## Implementation and limits

Only the RAR and RAR5 readers are registered. For stored RAR5 entries, KodaHosting adjusts the final checksum check to use the number of uncompressed bytes consumed. The original source archive stays unchanged. The change is applied in the build directory by `rar5_stored_checksum.py`.

Call the reader with an empty private staging folder. The caller must delete that folder on failure or cancellation. The app previews the extracted files and checks destination conflicts before it writes to a server. File permissions from archives are ignored. Paths escaping the staging folder, symbolic and hard links, encrypted entries and incomplete volumes are rejected. Only single-volume archives are supported. Some older RAR compression variants and filename encodings may be unsupported. Keep the original backup.
