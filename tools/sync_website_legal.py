#!/usr/bin/env python3
# Copyright (c) 2026 KodaHosting
#
# This file is part of KodaHosting (KodaNetwork).
# KodaHosting is free software: you can redistribute it and/or modify it under the
# terms of the GNU General Public License as published by the Free Software
# Foundation, version 3 of the License.
#
# KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
# WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
# PARTICULAR PURPOSE. See the GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License along with
# KodaHosting. If not, see <https://www.gnu.org/licenses/>.
#
# SPDX-FileCopyrightText: 2026 KodaHosting
# SPDX-License-Identifier: GPL-3.0-only
#
# publishes the app's licence texts and legal documents to the KodaHosting website:
#   * every licence text in app/src/main/assets/licenses    -> website/public/licenses/
#   * tos/privacy/impressum (EN + DE)                       -> website/public/legal/
#   * website/public/licenses/manifest.json                 -> the list for the dashboard
#   * website/src/generated/legal.json                      -> rendered HTML for the
#     React legal pages and the dashboard Legal tab (both languages)
# the legal texts inside the app are the source of truth - this script only copies
# them outwards, never the other way round.
# usage: python3 tools/sync_website_legal.py [path-to-website]
import json
import re
import shutil
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
APP_LICENSES = REPO / "app" / "src" / "main" / "assets" / "licenses"
WEBSITE = Path(sys.argv[1] if len(sys.argv) > 1 else REPO.parent / "website")

# these belong to the "Legal" tab, not to the licence list
LEGAL_FILES = ["tos.txt", "tos_de.txt", "privacy.txt", "privacy_de.txt", "impressum.txt", "impressum_de.txt"]

TITLES = {
    "libarchive": "libarchive 3.8.11 (RAR and RAR5)",
    "openjdk_notices": "OpenJDK 25 module notices",
    "termux_notices": "Termux library inventory and notices",
    "libcrypt": "Termux libcrypt (BSD-2-Clause)",
    "bundled_components": "Bundled components and notices",
    "runtime_dependencies": "Android runtime dependencies",
    "runtime_notices": "Runtime notices and Google Play Core terms",
    "agpl_v3": "GNU Affero General Public License v3",
    "apache_2": "Apache License 2.0",
    "cc0": "Creative Commons CC0 1.0",
    "cc_by_4": "Creative Commons Attribution 4.0",
    "cc_by_sa_4": "Creative Commons Attribution-ShareAlike 4.0",
    "cedict": "CC-CEDICT dictionary",
    "chat_background": "Chat background photo",
    "codicons": "VS Code Codicons",
    "fabric_api": "Fabric API",
    "gpl_2": "GNU General Public License v2",
    "lgpl_2_1": "GNU Lesser General Public License v2.1",
    "lgpl_3": "GNU Lesser General Public License v3",
    "mpl_2": "Mozilla Public License 2.0",
    "monaco": "Monaco Editor",
    "jbcrypt": "jBCrypt",
    "lucide": "Lucide Icons",
    "simple_icons": "Simple Icons",
    "fonts_ofl": "Bundled fonts (OFL)",
    "libdatachannel": "libdatachannel",
    "androidx": "AndroidX (Android Jetpack)",
    "blurview": "BlurView",
    "changa_one": "Changa One (Font)",
    "commons_compress": "Apache Commons Compress",
    "coroutines": "Kotlin Coroutines",
    "fabric_loader": "Fabric Loader",
    "floodgate": "Floodgate",
    "forge": "Minecraft Forge",
    "frp": "Fast Reverse Proxy (FRP)",
    "gemma_ai": "AI Crash Analysis (OpenRouter)",
    "geyser": "Geyser",
    "glide": "Glide",
    "golos_text": "Golos Text (Font)",
    "gpl_v3": "GNU General Public License v3",
    "gson": "Gson",
    "jetbrains_mono": "JetBrains Mono (Font)",
    "kotlin": "Kotlin",
    "llvm_libcxx": "LLVM libc++",
    "lottie": "Lottie",
    "luckperms": "LuckPerms",
    "mariadb": "MariaDB Database",
    "mojang_eula": "Minecraft EULA",
    "ncurses": "ncurses",
    "noto_sans": "Noto Sans (Font)",
    "okhttp": "OkHttp",
    "okio": "Okio",
    "openjdk": "OpenJDK (Java Runtime)",
    "openssl": "OpenSSL",
    "orgjson": "org.json",
    "papermc": "PaperMC",
    "pcre2": "PCRE2",
    "placeholderapi": "PlaceholderAPI",
    "play_services": "Google Play Services",
    "pojav": "PojavLauncher",
    "press_start_2p": "Press Start 2P (Font)",
    "proot": "PRoot",
    "protocollib": "ProtocolLib",
    "pumpkin": "Pumpkin",
    "purpur": "Purpur",
    "redis": "Redis In-Memory Data Store",
    "retrofit": "Retrofit",
    "rootbeer": "RootBeer",
    "space_grotesk": "Space Grotesk (Font)",
    "tab": "TAB 6.1.0 (Paper and Forge)",
    "termux": "Termux",
    "voicechat": "Simple Voice Chat",
    "xz_java": "XZ for Java",
    "zlib": "zlib",
}
PDF_TITLES = {
    "libarchive": "libarchive 3.8.11 (RAR and RAR5)",
    "openjdk_notices": "OpenJDK 25 module notices",
    "termux_notices": "Termux library inventory and notices",
    "libcrypt": "Termux libcrypt (BSD-2-Clause)",
    "commercial_license": "Commercial License (PDF)",
    "commercial_license_info": "Commercial License Information (PDF)",
    "lopl_preview": "Libre Open Project License v1.0 PREVIEW (PDF)",
}

DANGER_HEADINGS = {"strict prohibitions", "strenge verbote"}


def prettify(stem: str) -> str:
    if stem in TITLES:
        return TITLES[stem]
    return " ".join(part.capitalize() for part in re.split(r"[_\-]+", stem))


def linkify(text: str) -> str:
    text = re.sub(r"(https?://[^\s<)]+)", r'<a href="\1" target="_blank" rel="noopener">\1</a>', text)
    text = re.sub(r"([\w.+-]+@[\w-]+\.[\w.]+)", r'<a href="mailto:\1">\1</a>', text)
    return text


def render_document(raw: str) -> str:
    """turns one of the plain-text legal documents into the site's HTML structure."""
    lines = [line.rstrip() for line in raw.splitlines()]
    title = lines[0].strip() if lines else ""
    html: list[str] = []
    in_list = False
    in_danger = False
    updated = ""

    def close_list():
        nonlocal in_list
        if in_list:
            html.append("</ul>")
            in_list = False

    for line in lines[1:]:
        text = line.strip()
        if not text:
            continue

        lowered = text.lower()
        if lowered.startswith(("last updated", "letzte aktualisierung", "zuletzt aktualisiert", "stand:")):
            updated = text
            continue

        is_heading = bool(re.match(r"^\d+\.\s\S", text)) or (
            3 < len(text) < 62 and not text.endswith((".", ":", ";", ",")) and not text.startswith("- ")
        )
        if is_heading and text.lower() in DANGER_HEADINGS:
            close_list()
            html.append('<div class="danger-rule">')
            html.append(f"<h2 class=\"danger-title\">{text}</h2>")
            in_danger = True
            continue
        if in_danger and re.match(r"^\d+\.\s\S", text):
            close_list()
            html.append("</div>")
            in_danger = False

        if text.startswith("- "):
            if not in_list:
                html.append("<ul>")
                in_list = True
            item = text[2:]
            if ": " in item:
                key, rest = item.split(": ", 1)
                if len(key) < 60:
                    item = f"<strong>{key}:</strong> {linkify(rest)}"
                else:
                    item = linkify(item)
            else:
                item = linkify(item)
            html.append(f"<li>{item}</li>")
            continue

        close_list()
        if is_heading:
            html.append(f"<h2>{text}</h2>")
        else:
            html.append(f"<p>{linkify(text)}</p>")

    close_list()
    if in_danger:
        html.append("</div>")

    head = f'<p class="updated">{updated}</p>\n<h1>{title}</h1>' if updated else f"<h1>{title}</h1>"
    return head + "\n" + "\n".join(html)


LEGAL_PAGES = [
    ("tos", "tos.txt", "tos_de.txt", "Terms of Service", "Nutzungsbedingungen"),
    ("privacy", "privacy.txt", "privacy_de.txt", "Privacy Policy", "Datenschutzerklärung"),
    ("impressum", "impressum.txt", "impressum_de.txt", "Imprint", "Impressum"),
]


def extract_updated(html: str) -> str:
    match = re.search(r'<p class="updated">(.*?)</p>', html)
    return match.group(1) if match else ""


def build_legal_json():
    """writes the rendered documents for the React legal pages and the dashboard tab."""
    documents = {}
    for key, en_file, de_file, en_title, de_title in LEGAL_PAGES:
        english = render_document((APP_LICENSES / en_file).read_text(encoding="utf-8"))
        german = render_document((APP_LICENSES / de_file).read_text(encoding="utf-8"))
        documents[key] = {
            "title": {"en": en_title, "de": de_title},
            "updated": {"en": extract_updated(english), "de": extract_updated(german)},
            "html": {"en": english, "de": german},
        }

    target = WEBSITE / "src" / "generated" / "legal.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(documents, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"==> legal.json -> {target}")


def main():
    if not APP_LICENSES.is_dir():
        sys.exit(f"app licences not found: {APP_LICENSES}")
    if not WEBSITE.is_dir():
        sys.exit(f"website not found: {WEBSITE}")

    lic_dir = WEBSITE / "public" / "licenses"
    lic_dir.mkdir(parents=True, exist_ok=True)

    # 1) licence texts and PDFs
    manifest = []
    copied = 0
    for source in sorted(APP_LICENSES.iterdir()):
        if source.name in LEGAL_FILES:
            continue
        if source.suffix.lower() not in (".txt", ".pdf"):
            continue
        shutil.copy2(source, lic_dir / source.name)
        copied += 1
        stem = source.stem
        title = PDF_TITLES.get(stem) if source.suffix.lower() == ".pdf" else prettify(stem)
        manifest.append({"file": source.name, "title": title, "type": source.suffix.lstrip(".")})
    # Keep credits for the website's own model discoverable when the app list is rebuilt.
    model_notice = "xiaomi_17_pro_max_3d_model.txt"
    if (lic_dir / model_notice).is_file() and not (APP_LICENSES / model_notice).is_file():
        manifest.append({"file": model_notice, "title": "Xiaomi 17 Pro Max 3D model (website)", "type": "txt"})
    (lic_dir / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"==> {copied} licence files + manifest.json -> {lic_dir}")

    # 2) legal documents
    legal_dir = WEBSITE / "public" / "legal"
    legal_dir.mkdir(parents=True, exist_ok=True)
    for name in LEGAL_FILES:
        shutil.copy2(APP_LICENSES / name, legal_dir / name)
    print(f"==> {len(LEGAL_FILES)} legal documents -> {legal_dir}")

    # 3) rendered documents for the React legal pages and the dashboard tab
    print("==> rendering legal documents")
    build_legal_json()
    print("done")


if __name__ == "__main__":
    main()
