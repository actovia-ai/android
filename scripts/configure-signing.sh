#!/usr/bin/env bash
# Generate once, back up outside git, then provision the release environment with gh.
set -euo pipefail
umask 077
mode=${1:-}
dir=${2:-}
[[ -n "$dir" && "$dir" == /* ]] || { echo "Supply an absolute signing directory outside the checkout" >&2; exit 1; }
repo_root=$(cd "$(dirname "$0")/.." && pwd -P)
mkdir -p "$dir"
dir=$(cd "$dir" && pwd -P)
[[ "$dir/" != "$repo_root/"* ]] || { echo "Keep the key outside the repository" >&2; exit 1; }
store="$dir/actovia.p12"
password="$dir/password"
fingerprint() {
    openssl pkcs12 -in "$store" -passin "file:$password" -clcerts -nokeys |
        openssl x509 -outform DER | openssl dgst -sha256 | awk '{print $NF}'
}

case "$mode" in
    generate)
        [[ ! -e "$store" && ! -e "$password" ]] || { echo "Refusing to replace an existing signing identity" >&2; exit 1; }
        openssl rand -hex 32 > "$password"
        temp=$(mktemp -d "$dir/.work-XXXXXXXX")
        trap 'rm -f "$temp/key.pem" "$temp/cert.pem"; rmdir "$temp"' EXIT
        openssl req -new -x509 -newkey rsa:4096 -sha256 -days 12000 -subj '/CN=Actovia Android' \
            -passout "file:$password" -keyout "$temp/key.pem" -out "$temp/cert.pem"
        P12_PASSWORD="$(cat "$password")" openssl pkcs12 -export -name actovia -inkey "$temp/key.pem" -in "$temp/cert.pem" \
            -passin "file:$password" -passout env:P12_PASSWORD -out "$store"
        echo "Keep an encrypted offline backup of both files before provisioning."
        fingerprint
        ;;
    provision)
        repo=${3:?Supply the owner/repository}
        [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || exit 1
        sha=$(fingerprint)
        [[ "$sha" =~ ^[a-f0-9]{64}$ ]] || exit 1
        if ! gh api "repos/$repo/environments/release" --silent 2>/dev/null; then
            gh api --method PUT "repos/$repo/environments/release" --silent
        fi
        existing=$(gh variable list --env release --repo "$repo" --json name,value \
            --jq '.[] | select(.name == "ANDROID_SIGNER_SHA256") | .value')
        [[ -z "$existing" || "$existing" == "$sha" ]] || { echo "Signing certificate mismatch" >&2; exit 1; }
        gh variable set ANDROID_SIGNER_SHA256 --env release --repo "$repo" --body "$sha"
        base64 < "$store" | tr -d '\r\n' | gh secret set ANDROID_SIGNING_P12 --env release --repo "$repo"
        gh secret set ANDROID_SIGNING_PASSWORD --env release --repo "$repo" < "$password"
        ;;
    *) echo "Usage: $0 generate /path | provision /path owner/repo" >&2; exit 1 ;;
esac
