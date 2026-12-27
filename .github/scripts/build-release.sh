#!/usr/bin/env bash
# Собирает подписанный APK и кладёт его в build/release под именем с версией и коммитом.
set -euo pipefail
umask 077

.github/scripts/google-services.sh secret

export ANDROID_KEYSTORE_FILE="$RUNNER_TEMP/release.keystore"
trap 'rm -f "$ANDROID_KEYSTORE_FILE"' EXIT
if ! tr -d '[:space:]' <<<"$ANDROID_KEYSTORE_BASE64" | base64 --decode >"$ANDROID_KEYSTORE_FILE" 2>/dev/null; then
  echo "::error::ANDROID_KEYSTORE_BASE64 — не base64"
  exit 1
fi

# Номер запуска растёт с каждым запуском и сохраняется при повторном.
./gradlew :androidApp:assembleRelease \
  -PplannerVersionCode="$GITHUB_RUN_NUMBER" \
  -PplannerServerUrl="$PLANNER_SERVER_URL"

output=androidApp/build/outputs/apk/release
version=$(jq -er '.elements[0].versionName' "$output/output-metadata.json")

"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$output/androidApp-release.apk"

mkdir -p build/release
cp "$output/androidApp-release.apk" \
  "build/release/trip-planner-$version-$GITHUB_RUN_NUMBER-${GITHUB_SHA:0:7}.apk"
