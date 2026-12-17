#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check or refresh packaged notices using the actual release classpath, without a device."""
import argparse
import io
import json
from pathlib import Path
import re
import zipfile
from native_notices import bootstrap_notices, java_notices

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
TEXTS = APP / "src/main/assets/licenses"
REPORT = APP / "build/reports/license-artifacts.tsv"
SOURCE = APP / "src/main/java/eu/kodanetwork/mchost/ui/LicensesActivity.java"


def reference(module):
    for group, notice in (
        ("com.google.android.gms:", "play_services"), ("com.google.android.play:", "play_services"),
        ("com.github.bumptech.glide:", "glide"),
        ("org.slf4j:", "runtime_notices"), ("org.json:", "orgjson"), ("org.tukaani:", "xz_java"),
        ("com.github.Dimezis:", "blurview"), ("com.airbnb.android:", "lottie"),
        ("com.scottyab:", "rootbeer"), ("androidx.", "androidx"),
        ("org.jetbrains.kotlinx:", "coroutines"), ("org.jetbrains.kotlin:", "kotlin"),
        ("com.squareup.retrofit2:", "retrofit"), ("com.squareup.okhttp3:", "okhttp"),
        ("com.squareup.okio:", "okio"), ("com.google.code.gson:", "gson"),
        ("org.apache.commons:", "apache_2"), ("commons-codec:", "apache_2"),
        ("commons-io:", "apache_2"), ("com.google.android.material:", "apache_2"),
        ("com.google.zxing:", "apache_2"),
        ("com.google.crypto.tink:", "apache_2"), ("com.google.guava:", "apache_2"),
        ("com.google.errorprone:", "apache_2"), ("org.jetbrains:annotations:", "apache_2"),
    ):
        if module.startswith(group):
            return notice + ".txt"
    raise SystemExit(f"Review license of {module} before adding it to reference()")


def collect():
    if not REPORT.is_file():
        raise SystemExit("Run ./gradlew :app:reportLicenseArtifacts first")
    dependencies = {}
    notices = {}

    def add(title, data):
        body = data.decode("utf-8-sig").replace("\r\n", "\n").strip()
        if body:
            notices.setdefault(body, set()).add(title)

    for line in REPORT.read_text().splitlines():
        module, file = line.split("\t", 1)
        dependencies[module] = reference(module)
        with zipfile.ZipFile(file) as archive:
            names = archive.namelist()
            if "third_party_licenses.json" in names:
                index = json.loads(archive.read("third_party_licenses.json"))
                raw = archive.read("third_party_licenses.txt")
                for title, span in index.items():
                    start = span["start"]
                    add(title, raw[start:start + span["length"]])
            for name in names:
                if re.fullmatch(r"(.*/)?(LICENSE|NOTICE|COPYING)([.-][^/]*)?", name, re.I):
                    if name == "LICENSE" and "third_party_licenses.json" in names and archive.read(name) == raw:
                        continue  # The identical indexed notices were already extracted above.
                    add(module + " / " + name, archive.read(name))
            if "classes.jar" in names:
                with zipfile.ZipFile(io.BytesIO(archive.read("classes.jar"))) as classes:
                    for name in classes.namelist():
                        if re.fullmatch(r"(.*/)?(LICENSE|NOTICE|COPYING)([.-][^/]*)?", name, re.I):
                            add(module + " / " + name, classes.read(name))

    inventory = ["Android release runtime dependencies", "",
                 "The release classpath includes the following components before shrinking.",
                 "See the named entries and Runtime notices for applicable terms and credits.", ""]
    for module, filename in sorted(dependencies.items()):
        inventory.append(f"{module}  →  {filename}")
    text = ["Notices supplied with the Android release dependencies"]
    for body, titles in sorted(notices.items(), key=lambda entry: sorted(entry[1])):
        text.extend(["\n".join(sorted(titles)), body])
    print(f"{len(dependencies)} resolved components, {len(notices)} distinct embedded notices")
    return {"runtime_dependencies.txt": "\n".join(inventory), "runtime_notices.txt": "\n\n".join(text)}


def bundled():
    """Track non-Gradle distributions and preserve notices in vendor jars."""
    components = {
        "gpl_v3.txt": ["KodaLobbyPlugin.jar", "koda_transfer.jar", "koda_transfer_fabric.jar",
                       "koda_transfer_forge.jar", "koda_transfer_neoforge.jar", "kodadash.jar",
                       "kodadash-bootstrap.jar", "kodadash-portable.jar", "kodadash-fabric-1.20.1.jar",
                       "kodadash-forge-1.16.5.jar", "kodadash-forge-1.20.1.jar", "kodadash-neoforge-1.21.1.jar"],
        "fabric_api.txt": ["fabric-api-1.20.1.jar"],
        "tab.txt": ["tab_forge.jar", "tab_paper.jar"],
        "placeholderapi.txt": ["papi.jar"],
        "luckperms.txt": ["luckperms.jar"],
        "openjdk.txt": ["jre25-android-arm64.tar.xz"],
        "mariadb.txt": ["mariadb-android-arm64.tar.xz"],
        "redis.txt": ["redis-android-arm64.tar.xz"],
        "llvm_libcxx.txt": ["libc++_shared.so"],
        "libdatachannel.txt": ["nethernet/arm64-v8a/libdatachannel-java.so"],
        "cedict.txt": ["chinese_dict.json"],
        "libarchive.txt": ["jniLibs/arm64-v8a/libkoda_rar.so"],
        "frp.txt": ["jniLibs/arm64-v8a/libfrpc.so"],
        "proot.txt": ["res/raw/proot_bin"],
    }
    directory = TEXTS.parent
    actual = {f.relative_to(directory).as_posix() for f in directory.rglob("*")
              if f.is_file() and f.name.endswith((".jar", ".tar.xz", ".so"))}
    main_dir = directory.parent
    actual.update(f.relative_to(main_dir).as_posix() for f in (main_dir / "jniLibs").rglob("*.so"))
    actual.add("res/raw/proot_bin")
    mapping = {name: notice for notice, files in components.items() for name in files}
    listed = set(mapping) - {"chinese_dict.json"}
    if actual != listed:
        raise SystemExit(f"Review changes to packaged binaries {actual ^ listed}")
    lines = ["Components bundled with KodaHosting", "",
             "KodaHosting source code, build information and source archives",
             "https://github.com/libredroid-project/KodaNetwork/tree/main/distribution/v0.149beta", "",
             "The following packages ship alongside the Android runtime dependencies.",
             "Individual third-party terms in the archives also apply.", ""]
    notices = {}
    for name, notice in sorted(mapping.items()):
        binary = (main_dir if name.startswith(("jniLibs/", "res/")) else directory) / name
        if not (TEXTS / notice).is_file() or not binary.is_file():
            raise SystemExit(f"Check {name} and {notice}")
        lines.append(f"{name}  →  {notice}")
        if notice != "gpl_v3.txt" and name.endswith(".jar"):
            with zipfile.ZipFile(directory / name) as archive:
                for entry in archive.namelist():
                    if not entry.endswith(".class") and re.fullmatch(r"(.*/)?(LICENSE|NOTICE|COPYING)([.-][^/]*)?", entry, re.I):
                        body = archive.read(entry).decode("utf-8-sig").strip()
                        notices.setdefault(body, []).append(name + " / " + entry)
    lines += ["", "The KodaDash web interface includes Monaco and Codicons. The Bukkit plugin",
              "includes jBCrypt. The portable host includes Gson. See the individual entries.",
              "See also the Termux library inventory and libcrypt notices for database support.",
              "OpenJDK module notices are available in the OpenJDK module notices entry."]
    for body, titles in notices.items():
        lines.extend(["", *titles, "", body])
    print(f"{len(actual)} packaged binaries, {len(notices)} distinct vendor jar notices")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--update", action="store_true", help="Regenerate inventory and archive notices")
    args = parser.parse_args()
    reports = {**collect(), "bundled_components.txt": bundled(),
               "openjdk_notices.txt": java_notices(TEXTS.parent),
               "termux_notices.txt": bootstrap_notices(ROOT)}
    for name, content in reports.items():
        file = TEXTS / name
        content = "\n".join(line.rstrip() for line in content.splitlines()).strip() + "\n"
        if args.update:
            file.write_text(content, encoding="utf-8")
        elif not file.exists() or file.read_text(encoding="utf-8") != content:
            raise SystemExit(f"Outdated {name}. Review dependencies, then run with --update")
    assets = {p.name for p in TEXTS.glob("*.txt") if p.stat().st_size}
    linked = set(re.findall(r'"([a-z0-9_]+[.]txt)"', SOURCE.read_text()))
    if assets != linked:
        raise SystemExit(f"Unlisted texts {assets - linked}, missing or empty files {linked - assets}")
    print(f"All {len(assets)} text assets are linked in the app")


if __name__ == "__main__":
    main()
