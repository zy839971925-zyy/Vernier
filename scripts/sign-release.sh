#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

: "${ANDROID_HOME:=${ANDROID_SDK_ROOT:-}}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
: "${VERNIER_KEYSTORE:?Set the path to your signing keystore}"
: "${VERNIER_KEY_ALIAS:?Set the signing key alias}"
: "${VERNIER_STORE_PASS:?Set the keystore password}"
export VERNIER_STORE_PASS
export VERNIER_KEY_PASS="${VERNIER_KEY_PASS:-$VERNIER_STORE_PASS}"

tools="$ANDROID_HOME/build-tools/35.0.0"
out=app/build/outputs/apk/release
input="$out/app-release-unsigned.apk"
test -f "$input" || { echo "Run ./gradlew :app:assembleRelease first." >&2; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

"$tools/zipalign" -P 16 -f 4 "$input" "$tmp/aligned.apk"
"$tools/apksigner" sign --ks "$VERNIER_KEYSTORE" --ks-key-alias "$VERNIER_KEY_ALIAS" \
  --ks-pass env:VERNIER_STORE_PASS --key-pass env:VERNIER_KEY_PASS \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out "$tmp/app-release-signed.apk" "$tmp/aligned.apk"
"$tools/zipalign" -c -P 16 4 "$tmp/app-release-signed.apk"
"$tools/apksigner" verify -v --print-certs "$tmp/app-release-signed.apk"
cp "$tmp/app-release-signed.apk" "$out/"
(cd "$out" && sha256sum app-release-signed.apk > app-release-signed.apk.sha256)
