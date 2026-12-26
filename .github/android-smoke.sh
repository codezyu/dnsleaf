#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
mkdir -p diagnostics
image='system-images;android-34;default;x86_64'
timeout 200 sdkmanager 'emulator' 'platform-tools' "$image"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd --force -n dnsleaf -k "$image" -d pixel_6
if [[ ! -f "$ANDROID_AVD_HOME/dnsleaf.ini" ]]; then
    ini=$(find "$HOME" "$RUNNER_TEMP" -name dnsleaf.ini -print -quit)
    test -n "$ini"
    export ANDROID_AVD_HOME="$(dirname "$ini")"
fi
emulator -list-avds | grep -Fx dnsleaf
config="$ANDROID_AVD_HOME/dnsleaf.avd/config.ini"
sed -i '/^disk.dataPartition.size/d' "$config"
echo 'disk.dataPartition.size=2048M' >> "$config"
adb start-server
emulator -avd dnsleaf -partition-size 2048 -no-window -no-snapshot -no-audio -no-boot-anim -gpu swiftshader -cores 2 -memory 2048 > diagnostics/emulator.log 2>&1 &
pid=$!
function collect_logs() {
    timeout 10 adb logcat -d -t 800 > diagnostics/logcat.txt || true
    kill "$pid" || true
}
trap collect_logs EXIT
for _ in {1..60}; do
    kill -0 "$pid" || { tail -30 diagnostics/emulator.log; exit 1; }
    if adb devices | grep -q '^emulator-'; then break; fi
    sleep 2
done
timeout 180 bash -c 'until adb shell getprop sys.boot_completed | grep -q 1; do sleep 3; done'
adb shell input keyevent 82
adb shell wm dismiss-keyguard
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
timeout 45 adb install -r -t Baleen-debug.apk
timeout 45 adb install -r -t app-debug-androidTest.apk
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell input keyevent KEYCODE_BACK
adb shell input keyevent KEYCODE_HOME
adb shell dumpsys window | grep mCurrentFocus > diagnostics/focus.txt || true
adb shell appops set app.dnsleaf ACTIVATE_VPN allow
# A file-backed probe lets the shell finish without waiting for instrumentation's stdin.
echo '(echo EjQBAAABAAAAAAAABHRlc3QHZG5zbGVhZgdpbnZhbGlkAAABAAE= | base64 -d; sleep 1) | timeout 3 nc -u 10.215.173.2 53' > "$RUNNER_TEMP/baleen-probe.sh"
adb push "$RUNNER_TEMP/baleen-probe.sh" /data/local/tmp/baleen-probe.sh
timeout 60 adb shell am instrument -w app.dnsleaf.test/androidx.test.runner.AndroidJUnitRunner | tee diagnostics/test.txt
grep -E '^OK \([1-9][0-9]* tests?\)' diagnostics/test.txt
adb exec-out run-as app.dnsleaf cat files/selection.png > diagnostics/selection.png
adb exec-out run-as app.dnsleaf cat files/repeat.png > diagnostics/repeat.png
for phase in write restore; do
    adb shell am force-stop app.dnsleaf
    timeout 60 adb shell am instrument -w -e promptPhase "$phase" -e class 'app.dnsleaf.PromptTest#editablePrompt' app.dnsleaf.test/androidx.test.runner.AndroidJUnitRunner | tee "diagnostics/prompt-$phase.txt"
    grep -F 'OK (1 test)' "diagnostics/prompt-$phase.txt"
done
adb shell am force-stop app.dnsleaf
adb shell am start -W -n app.dnsleaf/.Main
sleep 2
adb exec-out screencap -p >diagnostics/overview.png
adb shell uiautomator dump /sdcard/start.xml
adb pull /sdcard/start.xml diagnostics/start.xml
python3 .github/check.py
adb shell am force-stop app.dnsleaf
