# SPDX-License-Identifier: GPL-3.0-only
"""Notices from the exact Android bootstrap and OpenJDK archive used by the build."""
from collections import defaultdict
from pathlib import Path
import re
import tarfile


def java_notices(assets):
    lines = ["OpenJDK 25 · module notices", "",
             "The main license and Classpath Exception are in the OpenJDK entry.",
             "These are the additional notices bundled in the runtime's legal directory."]
    with tarfile.open(assets / "jre25-android-arm64.tar.xz", "r|xz") as archive:
        for member in archive:
            if member.isfile() and "/legal/" in member.name:
                lines += ["", member.name.split("/legal/", 1)[1], "",
                          archive.extractfile(member).read().decode("utf-8-sig").strip()]
    if len(lines) == 4:
        raise ValueError("Missing Java module notices")
    return "\n".join(lines)


def bootstrap_notices(root):
    # database-wx.gradle copies bootstrap libraries last, removing .so version suffixes.
    base = root / "bootstrap_ext"
    status = (base / "var/lib/dpkg/status").read_text()
    versions = {}
    for stanza in status.split("\n\n"):
        fields = dict(line.split(": ", 1) for line in stanza.splitlines() if ": " in line and not line.startswith(" "))
        if "Package" in fields:
            versions[fields["Package"]] = fields["Version"]
    names = {p.name for p in (base / "lib").glob("*.so*") if p.is_file()}
    owners = {}
    for listing in (base / "var/lib/dpkg/info").glob("*.list"):
        for row in listing.read_text().splitlines():
            name = row.rsplit("/", 1)[-1]
            if "/usr/lib/" in row and name in names:
                owners[name] = listing.stem
    if not names or set(owners) != names:
        raise ValueError(f"Check bootstrap libraries {names - owners.keys()}")
    extra = {f.name for f in (root / "bundle_libs").glob("*.so*") if f.is_file()}
    if extra - {n.split(".so", 1)[0] + ".so" for n in names} != {"libcrypt.so"}:
        raise ValueError("Check additional native libraries")
    links = (base / "SYMLINKS.txt").read_text().splitlines()
    notices = defaultdict(list)
    lines = ["Termux · Android runtime library inventory", "",
             "Package versions and notices from the distribution used to build this app.",
             "The original package filenames are listed before Android packaging.",
             "https://github.com/termux/termux-packages/tree/master/packages", "",
             "libcrypt.so is packaged separately. See the libcrypt entry.",
             "See also the PCRE2, OpenSSL, zlib, ncurses and LLVM entries.", ""]
    for package in sorted(set(owners.values())):
        files = sorted(n for n, owner in owners.items() if owner == package)
        docs = base / "share/doc" / package
        terms = sorted(p for p in docs.rglob("*") if p.is_file() and
                       (re.match("copying|copyright|license|notice", p.name, re.I) or "licenses" in p.parts))
        for link in links:
            if f"←./share/doc/{package}/copyright" in link:
                terms.append(base / "share/LICENSES" / Path(link.split("←")[0]).name)
        if package == "libsmartcols":
            terms.append(base / "share/LICENSES/LGPL-2.1.txt")
            lines.append("libsmartcols · LGPL-2.1-or-later · https://github.com/util-linux/util-linux/blob/v2.41.3/libsmartcols/COPYING")
        if not terms:
            raise ValueError(f"Missing package notice for {package}")
        lines.append(f"{package} {versions[package]}  →  " + ", ".join(files))
        for path in terms:
            text = path.read_text(encoding="utf-8-sig").strip()
            notices[text].append(f"{package} / {path.name}")
    for text, credits in notices.items():
        lines.extend(["", *credits, "", text])
    print(f"{len(owners)} bootstrap libraries from {len(set(owners.values()))} packages")
    return "\n".join(lines)
