# Releasing Actovia Android

The release workflow uses GitHub Actions and GitHub Releases. It does not call an app store. Keep the application ID `app.yancey.actovia` and the same signing key for the lifetime of the app. Losing the key prevents ordinary in-place updates.

## One-time signing setup

On a trusted Mac or Linux machine with OpenSSL and an authenticated GitHub CLI, choose a private directory outside the checkout. Check the destination repository first. Use the existing production identity for an app already released.

```sh
key_dir="$HOME/.actovia-android-signing"
scripts/configure-signing.sh generate "$key_dir"
```

Keep an encrypted, offline backup of both `actovia.p12` and `password` before provisioning. The script refuses to replace existing files. Record the public certificate SHA-256 separately. Never share the two files, paste their contents into a chat, or commit them.

```sh
scripts/configure-signing.sh provision "$key_dir" actovia-ai/android
```

Provisioning sends two secrets named `ANDROID_SIGNING_P12` and `ANDROID_SIGNING_PASSWORD` and a public variable named `ANDROID_SIGNER_SHA256` to the GitHub environment named `release`. Protect that environment so only trusted version tags can access it. Restrict creation and modification of release tags to maintainers. Review changes to workflows and signing scripts before merging.

## Firebase for Android notifications

Set the repository secret `ANDROID_GOOGLE_SERVICES_JSON` to the Android client configuration for project `actovia-ai` and package `app.yancey.actovia`. The build job reads it only for pushed version tags. A missing configuration produces an APK with local alerts only. Keep service account credentials exclusively on the relay.

Before testing remote notifications, check that the release build processed the Google services resources and that the relay reports `fcmReady`. On a device with Google Play services, pair the app, enable notifications on both ends and use **Send test** on the computer. Check the actual notification on the phone.

## Publish

1. Increment VERSION on main using three decimal components. Major ranges from 0 to 2099, minor and patch from 0 to 999. The Android version code is major × 1,000,000 + minor × 1,000 + patch.
2. Confirm the main checks pass and that installation, pairing, chat, cancellation, app lock and upgrade from the previous signed release work on a test device. Run the commands below only when ready to publish.

```sh
tag="v$(cat VERSION)"
scripts/check-version.sh "$tag"
git tag -a "$tag" -m "Actovia Android $tag"
git push origin "refs/tags/$tag"
```

3. Confirm the release includes `Actovia.apk`, `Actovia.apk.sha256` and `certificate.sha256`. The job summary provides the stable download URL. A public repository is needed for anonymous downloads.
4. Verify the checksum with `shasum -a 256 -c Actovia.apk.sha256` and the certificate using `apksigner verify --print-certs Actovia.apk`. Compare against the separately recorded signing fingerprint. Retain the mapping artifact for crash decoding.

A missing signing secret, wrong certificate, stale version, failing check or tag outside main prevents publication. Fix the cause before re-running. Never rotate the signing key to clear a release error.
