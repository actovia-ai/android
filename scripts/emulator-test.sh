#!/usr/bin/env bash
set -euo pipefail
image='system-images;android-35;google_apis;x86_64'
sdkmanager --install emulator "$image"
echo no | avdmanager create avd --force --name actovia --package "$image" --device pixel_6
"$ANDROID_HOME/emulator/emulator" -avd actovia -no-window -no-audio -no-boot-anim \
    -no-snapshot -gpu swiftshader_indirect -no-metrics &
emulator_pid=$!
trap 'kill "$emulator_pid" || true' EXIT
timeout 180 adb wait-for-device
for i in {1..150}; do
    if [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then
        adb shell input keyevent 82
        ./gradlew --no-daemon connectedDebugAndroidTest
        exit 0
    fi
    sleep 2
done
echo "Emulator boot timed out" >&2
exit 1
