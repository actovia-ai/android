#!/usr/bin/env bash
set -euo pipefail
image='system-images;android-35;google_apis;x86_64'
sdkmanager --install emulator "$image"
# Newer Android command line tools may default to a different AVD home than the emulator.
export ANDROID_AVD_HOME="${RUNNER_TEMP:?}/avd"
mkdir -p "$ANDROID_AVD_HOME"
avdmanager create avd --force --name actovia --package "$image" --device pixel_6 \
    --path "$ANDROID_AVD_HOME/actovia.avd" <<< no
test -s "$ANDROID_AVD_HOME/actovia.avd/config.ini"
printf 'avd.ini.encoding=UTF-8\npath=%s/actovia.avd\ntarget=android-35\n' "$ANDROID_AVD_HOME" > "$ANDROID_AVD_HOME/actovia.ini"
"$ANDROID_HOME/emulator/emulator" -list-avds | grep -Fx actovia
"$ANDROID_HOME/emulator/emulator" -avd actovia -no-window -no-audio -no-boot-anim \
    -no-snapshot -gpu swiftshader -no-metrics &
emulator_pid=$!
trap 'kill "$emulator_pid" || true' EXIT
adb start-server
for i in {1..150}; do
    kill -0 "$emulator_pid" || { echo "Emulator exited during startup" >&2; exit 1; }
    if [[ $(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; then
        adb shell input keyevent 82
        ./gradlew --no-daemon connectedDebugAndroidTest
        exit 0
    fi
    sleep 2
done
echo "Emulator boot timed out" >&2
exit 1
