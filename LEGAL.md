# Distribution review

The English and German notices, terms and privacy policy in `app/src/main/assets/licenses` are the source for Android and the website. The website receives generated copies. The following commands run locally from the Android repository. Run the update step only after checking changes in dependencies.

```sh
./gradlew :app:reportLicenseArtifacts
python3 tools/check_licenses.py --update
python3 tools/check_licenses.py
python3 tools/sync_website_legal.py
```

The inventory covers resolved Android release runtime artifacts before shrinking. The packaged binary index also checks asset JARs, native archives and shared libraries, and extracts vendor JAR notices. The notices include the indexed disclosures inside Google SDKs and licence and notice files inside dependency archives. The check compares that output with the packaged text files and the Android licence screen. Classpath metadata alone cannot prove rights to native libraries, downloaded files, data sets, images or fonts.

## Decisions for v0.149beta

- The two GLSL effects in Ultra mode use original shader code. The hold gesture, timing and vibration are implemented with Android APIs. This release no longer includes the React Bits shader ports or Junrar.
- ZIP and RAR are unpacked inside the app. The Android library links the RAR readers of [libarchive 3.8.11](https://github.com/libarchive/libarchive/releases/tag/v3.8.11). The release includes the relevant notices and uses CC0 for the BLAKE2 implementation. The [build notes](tools/RAR-READER.md) document the local checksum correction. Distribute `KodaHosting-RAR-v0.149beta-sources.tar.gz` with the release.
- The licence screen now exposes the OpenJDK module notices and the package notices for the Termux libraries used by the build. The inventory reads the local bootstrap metadata and checks the packaged JNI inputs. A package inventory alone does not supply corresponding source or establish the licence of every transitive component. The matching libcrypt 0.2-6 package had a generic BSD template, so the app includes the [copyright statement in its implementation](https://github.com/termux/termux-packages/blob/master/packages/libcrypt/crypt3.c).
- The source package `NetherNet-v0.149beta-sources.tar.gz` includes the upstream Java bindings, JNI headers, libdatachannel and its dependencies, the OpenSSL source archive and the Android build script. Distribute that package alongside the corresponding release. The exact revisions and licence notices are in `libdatachannel.txt`. The library is pinned to the Geyser ABI in `BedrockBridge.java`.
- Treat the working copy archive, mappings and credentials as private. Prepare a clean public source tree matching the binaries. Do not publish the private build folder.

## Release evidence

The [v0.149beta source index](distribution/v0.149beta/) includes two source packages, a checked manifest of ten upstream downloads and a restoration script for 65 native dependencies. The release was checked against the Termux bootstrap, official PRoot binary, FRP revision and Java runtime metadata. The MariaDB and Redis source hashes match the selected packaging recipes. The precise Android changes indicated by the Java runtime and the database package build history still require confirmation.

The terms preserve software licence rights and statutory liability. They no longer assert consent or joint responsibility on behalf of another person. The privacy policy distinguishes the original support messages and server records from separately retained summaries. It explains the visibility of ordinary attachment links. Review actual deletion and access controls before distribution.

## Evidence still needed before distribution

- Pin the final release commit and verify the source archives, build scripts, patches and download location for every shipped binary. Include the Android app, KodaDash jars, transfer and lobby components, bundled plugins, OpenJDK, MariaDB, Redis, FRP and other native libraries. Check that recipients can actually obtain the matching source under the terms of each version. Keep copyright and modification notices with redistributed files. Review [GPLv3 section 6](https://www.gnu.org/licenses/gpl-3.0.en.html#section6) and [AGPLv3 section 13](https://www.gnu.org/licenses/agpl-3.0.en.html#section13) for the applicable distribution and network use cases.
- Check the Google SDK terms against the intended GPL distribution, including any proprietary binaries present after shrinking.
- Confirm the original dictionary snapshot, modifications and credits. The packaged simplified entries substantially match [CC-CEDICT](https://www.mdbg.net/chinese/dictionary?page=cc-cedict). Retain the attribution and share-alike terms with the adapted dictionary. Verify the origin of remaining entries, translations, images, fonts, sound assets and any privately supplied branding.
- Verify the provider's identity and contact details, legal capacity and any required guardian consent, any additional information applicable under [section 5 DDG](https://www.gesetze-im-internet.de/ddg/__5.html), consumer terms, termination and liability clauses. The [EU ODR repeal](https://eur-lex.europa.eu/eli/reg/2024/3228/oj/eng) is separate from national dispute resolution information.
- Check actual recipients, processing agreements, consent flows, countries, international transfer safeguards, retention jobs, export and deletion behaviour against [GDPR Articles 13, 14, 28 and 44–49](https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng). Review public support attachment URLs, AI configuration uploads, player logs, remote access links, consoles, shared files and optional MCP clients. Confirm the store data safety declaration against the release network paths, including the direct HTTP option. Keep credentials out of support material, screenshots and proxy logs.
- Confirm distribution channels, store requirements, third-party marks and the applicable [Minecraft usage guidelines](https://www.minecraft.net/en-us/usage-guidelines). Record review and approvals with the release. The generated inventory and text checks do not constitute legal clearance.
