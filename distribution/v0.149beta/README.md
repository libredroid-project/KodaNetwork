# KodaHosting v0.149beta · build 8535

The Android app, KodaDash, KodaDashMod, KodaLobbyPlugin and KodaTransfer projects are in the [source tree](../../). Use a checkout of this snapshot to build them. The [licence directory](../../app/src/main/assets/licenses/) contains the app's GPLv3 terms, third-party notices and credits. Third-party components retain their own licences. The [adapted dictionary](../../app/src/main/assets/chinese_dict.json) is provided under [CC BY-SA 4.0](../../app/src/main/assets/licenses/cedict.txt).

## Building

Use JDK 21, the Android SDK and NDK 27.0.12077973. From the repository root, run the following in a fresh checkout. The restore script downloads the official Termux bootstrap or accepts the ZIP as an optional argument. It checks the ZIP before reading it and refuses to replace differing files.

```bash
(cd distribution/v0.149beta && sha256sum --check SHA256SUMS)
python3 distribution/v0.149beta/restore_native.py
sha256sum --check distribution/v0.149beta/additional-build-inputs.sha256
cp -n app/src/main/cpp/secrets_local.h.example app/src/main/cpp/secrets_local.h
bash gradlew :app:assembleDebug
```

A self-hosted instance needs its own backend configuration. The public snapshot omits production credentials and clears the lobby plugin's instance key. Use your own signing keys.

## Downloadable sources

- [RAR source archive](KodaHosting-RAR-v0.149beta-sources.tar.gz) contains libarchive 3.8.11, the stored-entry checksum correction, Java and JNI sources, test runner and [build instructions](../../tools/RAR-READER.md).
- [NetherNet source archive](NetherNet-v0.149beta-sources.tar.gz) contains the binding, JNI headers, libdatachannel, its dependencies, the OpenSSL source and Android build script. See the [version and copyright notices](../../app/src/main/assets/licenses/libdatachannel.txt).
- [Additional source downloads](sources.tsv) lists SHA-256 digests, filenames and upstream HTTPS URLs. Run `bash distribution/v0.149beta/fetch_sources.sh /path/to/downloads` to fetch and verify all ten. The script also verifies previously downloaded copies.

## Component versions and evidence

- The 64 bootstrap libraries and the package database match [the Termux bootstrap of 19 April 2026](https://github.com/termux/termux-packages/releases/tag/bootstrap-2026.04.19-r1%2Bapt.android-7). The [inventory](../../app/src/main/assets/licenses/termux_notices.txt) lists all 44 package versions. The Termux source snapshot contains packaging recipes and patches. Its [libcrypt 0.2-6 source](https://github.com/termux/termux-packages/tree/60edd359d7ae20c47f899ea6c585d99b48b93e61/packages/libcrypt) accompanies the extra [BSD-licensed library](../../app/src/main/assets/licenses/libcrypt.txt). Only the final inputs used by the build are listed. Duplicate files overwritten by the bootstrap are unnecessary.
- The PRoot binary matches the [upstream v5.3.0 arm64 static release](https://github.com/proot-me/proot/releases/tag/v5.3.0). The FRP client records unmodified revision `5a6d9f60c27acd10e438d7f724ad929703dccdc7` and Go 1.22.1.
- The MariaDB 12.3.2 and Redis 8.8.0 source digests match the pinned [Termux recipes and patches](https://github.com/termux/termux-packages/tree/f645a24c701cbfe73057f893059b9427a0624c92/packages). The build uses [database-wx.gradle](../../app/database-wx.gradle). The precise packaging commit of the two supplied binaries has not been independently established.
- The OpenJDK 25.0.3 runtime records `fe57c1c22de5+`. The manifest identifies the [base revision](https://github.com/openjdk/jdk25u/commit/fe57c1c22de5cad453d507558fafe224874fb212). The plus sign indicates local modifications. The exact Android changes and build environment remain unverified.
- The manifest includes sources for PlaceholderAPI 2.12.3, TAB 6.1.0 and Fabric API 0.92.2 for Minecraft 1.20.1. See also [LuckPerms 5.5.45](../../app/src/main/assets/licenses/luckperms.txt) and the [Android dependency list](../../app/src/main/assets/licenses/runtime_dependencies.txt).

For help obtaining source material, contact support@kodaserv.eu with the build number and component name. See [distribution review](../../LEGAL.md) for the remaining checks.
