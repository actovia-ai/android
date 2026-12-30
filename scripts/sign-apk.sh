#!/usr/bin/env bash
set -euo pipefail
umask 077
: "${ANDROID_SIGNING_P12:?Missing keystore}" "${ANDROID_SIGNING_PASSWORD:?Missing password}" "${ANDROID_SIGNER_SHA256:?Missing fingerprint}"
tools="${ANDROID_HOME:?}/build-tools/36.0.0"
temp=$(mktemp -d)
trap 'rm -f "$temp/key.p12" "$temp/aligned.apk"; rmdir "$temp"' EXIT
printf '%s' "$ANDROID_SIGNING_P12" | base64 --decode > "$temp/key.p12"
unset ANDROID_SIGNING_P12
"$tools/zipalign" -P 16 -f 4 "$1" "$temp/aligned.apk"
"$tools/apksigner" sign --ks "$temp/key.p12" --ks-type PKCS12 --ks-key-alias actovia \
    --ks-pass env:ANDROID_SIGNING_PASSWORD --key-pass env:ANDROID_SIGNING_PASSWORD \
    --v4-signing-enabled false --out Actovia.apk "$temp/aligned.apk"
unset ANDROID_SIGNING_PASSWORD
"$tools/zipalign" -c -P 16 4 Actovia.apk
cert=$("$tools/apksigner" verify --verbose --print-certs Actovia.apk)
actual=$(printf '%s\n' "$cert" | awk '/^Signer #1 certificate SHA-256 digest:/ {print $NF}')
[[ "$actual" =~ ^[a-f0-9]{64}$ && "$actual" == "$ANDROID_SIGNER_SHA256" ]] || { echo "Signing certificate mismatch" >&2; exit 1; }
printf '%s\n' "$actual" > certificate.sha256
sha256sum Actovia.apk > Actovia.apk.sha256
sha256sum -c Actovia.apk.sha256
