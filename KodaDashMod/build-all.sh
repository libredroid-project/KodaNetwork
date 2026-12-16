#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Run with --offline when both Maven and Gradle caches are populated.
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/main/assets
export JAVA_HOME="${JAVA21_HOME:-/usr/lib/jvm/java-21-openjdk}"
mvn -f KodaDash/pom.xml "$@" clean package
cp KodaDash/target/KodaDash-1.4.0.jar "$assets/kodadash.jar"
bash KodaDashMod/fabric-1.20.1/gradlew -p KodaDashMod/portable "$@" bundleDashboard
for mod in forge-1.16.5 forge-1.20.1 fabric-1.20.1 neoforge-1.21.1; do
    case "$mod" in
        forge-*) export JAVA_HOME="${JAVA17_HOME:-/usr/lib/jvm/java-17-openjdk}" ;;
        *) export JAVA_HOME="${JAVA21_HOME:-/usr/lib/jvm/java-21-openjdk}" ;;
    esac
    dir=KodaDashMod/$mod
    bash "$dir/gradlew" -p "$dir" "$@" --max-workers=3 build
    cp "$dir"/build/libs/kodadash-"$mod"-1.4.0-*.jar "$assets/kodadash-$mod.jar"
done
