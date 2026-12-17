#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Collect copyright statements for the libarchive objects retained by the Android linker."""
from pathlib import Path
import re
import subprocess
import sys

source = Path(sys.argv[1]).resolve()
mapping = Path(sys.argv[2]).resolve()
linked = set(re.findall(r"libarchive[.]a\((\w+[.]c)[.]o\)", mapping.read_text()))
assert {"archive_read_support_format_rar.c", "archive_read_support_format_rar5.c"} <= linked
files = set(linked)
deps = subprocess.check_output(["ninja", "-C", str(mapping.parent), "-t", "deps"], text=True)
included = False
for row in deps.splitlines():
    if not row.startswith(" "):
        included = Path(row.split(".o:")[0]).name in linked
    elif included and row.strip().startswith(str(source / 'libarchive') + '/'):
        files.add(Path(row.strip()).name)

print("libarchive 3.8.11 · RAR and RAR5 readers")
print("https://github.com/libarchive/libarchive/releases/tag/v3.8.11")
print("Source archive SHA-256 a3dc0872b1b39da34dc18ef1b944f0f11ffd37425d70ae04be679279f1cf43d2")
print("KodaHosting change to archive_read_support_format_rar5.c: verify checksums for stored entries.")
print("BLAKE2 uses the CC0 option. See the CC0 entry in this app.")
print("The reader uses Android's system zlib. See the zlib notice.\n")
print((source / "COPYING").read_text().rstrip())
blocks = {}
for name in sorted(files):
    content = (source / "libarchive" / name).read_text(encoding="utf-8")
    comments = re.findall(r'/\*(.*?)\*/', content, re.S)
    statements = [c for c in comments if re.search(r'Copyright\s*(?:\(c\)|©)?\s*\d{4}|public domain', c, re.I)]
    if not statements:
        raise ValueError(f"Check licensing of {name}")
    for c in statements:
        notice = "\n".join(re.sub(r'^\s*\* ?', '', line).rstrip() for line in c.splitlines()).strip("-\n ")
        blocks.setdefault(notice, []).append(name)
for notice, names in blocks.items():
    print("\n" + ", ".join(names) + "\n\n" + notice)
