#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "${1:?Pass a directory for the source archives}"
cd "$1"
while read -r hash file url; do
    if [[ ! -e "$file" ]]; then
        temp=$(mktemp .download.XXXXXXXX)
        trap 'rm -f -- "$temp"' EXIT
        curl --fail --location --silent --show-error --retry 2 --proto '=https' --proto-redir '=https' "$url" -o "$temp"
        printf '%s  %s\n' "$hash" "$temp" | sha256sum --check --quiet
        mv -n -- "$temp" "$file"
        rm -f -- "$temp"
        trap - EXIT
    fi
    printf '%s  %s\n' "$hash" "$file" | sha256sum --check
done < "$here/sources.tsv"
