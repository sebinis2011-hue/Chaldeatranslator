#!/usr/bin/env bash
# Fails if proprietary/telemetry libraries appear in the Gradle sources or the merged dependencies.
set -euo pipefail
cd "$(dirname "$0")/.."
pattern='com\.google\.mlkit|com\.google\.firebase|com\.google\.android\.gms|play-services|crashlytics|datatransport|io\.sentry|com\.amplitude|com\.mixpanel'
if grep -RInE "$pattern" --include=*.kts --include=*.gradle --include=*.toml --include=*.kt --include=AndroidManifest.xml app/src app/build.gradle.kts build.gradle.kts settings.gradle.kts 2>/dev/null; then
  echo "ERROR: telemetry/proprietary dependency found" >&2; exit 1
fi
echo "OK: no telemetry/proprietary dependencies in sources"
