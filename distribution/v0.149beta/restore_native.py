#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Restore only the release inputs that are absent from a clean source checkout."""
import hashlib
from pathlib import Path
import shutil
import sys
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
URL = ("https://github.com/termux/termux-packages/releases/download/"
       "bootstrap-2026.04.19-r1%2Bapt.android-7/bootstrap-aarch64.zip")
DIGEST = "eb2910f6086b15f5039f185285e3f430cb9d97034e552304400b736fd392af99"


def restore(archive):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != DIGEST:
        raise SystemExit("Incorrect bootstrap archive")
    expected = {}
    for line in (HERE / "additional-build-inputs.sha256").read_text().splitlines():
        digest, name = line.split("  ", 1)
        if not (name == "bundle_libs/libcrypt.so" or name.startswith("bootstrap_ext/lib/")) or ".." in Path(name).parts:
            raise SystemExit("Invalid native input path")
        expected[name] = digest
    with zipfile.ZipFile(archive) as source:
        paths = {name: name.split("/", 1)[1] for name in expected if name.startswith("bootstrap_ext/")}
        # Metadata used by tools/native_notices.py. No programs or symbolic links are installed.
        for name in source.namelist():
            if name.endswith("/") or Path(name).is_absolute() or ".." in Path(name).parts:
                continue
            if (name in ("SYMLINKS.txt", "var/lib/dpkg/status") or name.startswith(("share/LICENSES/", "share/doc/"))
                    or (name.startswith("var/lib/dpkg/info/") and name.endswith(".list"))):
                paths["bootstrap_ext/" + name] = name
        paths["bundle_libs/libcrypt.so"] = None
        for path, entry in paths.items():
            dest = ROOT / path
            if dest.is_symlink() or any(p.is_symlink() for p in dest.parents):
                raise SystemExit(f"Refusing a symbolic link at {path}")
            data = source.read(entry) if entry else (HERE / "libcrypt.so").read_bytes()
            if path in expected and hashlib.sha256(data).hexdigest() != expected[path]:
                raise SystemExit(f"Incorrect input for {path}")
            if dest.exists():
                if dest.read_bytes() != data:
                    raise SystemExit(f"Existing file differs at {path}. Use a clean checkout.")
                continue
            dest.parent.mkdir(parents=True, exist_ok=True)
            with dest.open("xb") as target:
                target.write(data)
    print(f"Verified {len(expected)} native inputs and restored the Termux package metadata.")


if __name__ == "__main__":
    if len(sys.argv) == 2:
        restore(Path(sys.argv[1]))
    elif len(sys.argv) == 1:
        with tempfile.TemporaryDirectory() as work:
            downloaded = Path(work) / "bootstrap.zip"
            with urllib.request.urlopen(URL, timeout=90) as response, downloaded.open("wb") as target:
                shutil.copyfileobj(response, target)
            restore(downloaded)
    else:
        raise SystemExit("Usage: python restore_native.py [bootstrap-aarch64.zip]")
