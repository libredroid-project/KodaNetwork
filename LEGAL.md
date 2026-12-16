# Distribution review

The English and German notices, terms and privacy policy in `app/src/main/assets/licenses` are the source for Android and the website. The website receives generated copies. The following commands run locally from the Android repository. Run the update step only after checking changes in dependencies.

```sh
./gradlew :app:reportLicenseArtifacts
python3 tools/check_licenses.py --update
python3 tools/check_licenses.py
python3 tools/sync_website_legal.py
```

The inventory covers resolved Android release runtime artifacts before shrinking. The packaged binary index also checks asset JARs, native archives and shared libraries, and extracts vendor JAR notices. The notices include the indexed disclosures inside Google SDKs and licence and notice files inside dependency archives. The check compares that output with the packaged text files and the Android licence screen. Classpath metadata alone cannot prove rights to native libraries, downloaded files, data sets, images or fonts.

## Evidence still needed before distribution

- Record the release commit, exact source archives, build scripts, patches and download location for every shipped binary. Include the Android app, KodaDash jars, transfer and lobby components, bundled plugins, OpenJDK, MariaDB, Redis, FRP and other native libraries. Check that recipients can actually obtain the matching source under the terms of each version. Keep copyright and modification notices with redistributed files. Review [GPLv3 section 6](https://www.gnu.org/licenses/gpl-3.0.en.html#section6) and [AGPLv3 section 13](https://www.gnu.org/licenses/agpl-3.0.en.html#section13) for the applicable distribution and network use cases.
- Check the exact revisions and permissions for the adapted React Bits Aurora and Light Tunnel shaders and the Hold Button interaction. Review the [upstream conditions on redistribution of ports](https://github.com/DavidHDev/react-bits/blob/main/LICENSE.md), the UnRAR restriction in the Junrar package and Google SDK terms against the intended GPL distribution. Obtain permission or use compatible alternatives if necessary. A notice alone grants no extra rights.
- Confirm the original dictionary snapshot, modifications and credits. The packaged simplified entries substantially match [CC-CEDICT](https://www.mdbg.net/chinese/dictionary?page=cc-cedict). Retain the attribution and share-alike terms with the adapted dictionary. Verify the origin of remaining entries, translations, images, fonts, sound assets and any privately supplied branding.
- Verify the provider's identity and contact details, legal capacity and any required guardian consent, any additional information applicable under [section 5 DDG](https://www.gesetze-im-internet.de/ddg/__5.html), consumer terms, termination and liability clauses. The [EU ODR repeal](https://eur-lex.europa.eu/eli/reg/2024/3228/oj/eng) is separate from national dispute resolution information.
- Check actual recipients, processing agreements, consent flows, countries, international transfer safeguards, retention jobs, export and deletion behaviour against [GDPR Articles 13, 14, 28 and 44–49](https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng). Review public support attachment URLs, AI configuration uploads, player logs, remote access links, consoles, shared files and optional MCP clients. Confirm the store data safety declaration against the release network paths, including the direct HTTP option. Keep credentials out of support material, screenshots and proxy logs.
- Confirm distribution channels, store requirements, third-party marks and the applicable [Minecraft usage guidelines](https://www.minecraft.net/en-us/usage-guidelines). Record review and approvals with the release. The generated inventory and text checks do not constitute legal clearance.
