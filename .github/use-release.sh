#!/usr/bin/env bash
# Builds the app as we release it, except for its key and version, and checks on the device that adb
# is connected to that it opens, and that it can find and verify our own latest release.
set -euo pipefail

package=uk.aylett.packslip.store
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

./gradlew :app:assembleRelease
keytool -genkeypair -keystore "$work/key.p12" -storetype PKCS12 -storepass throwaway -alias test \
  -keyalg RSA -dname "CN=Test"
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)
"$tools/zipalign" -P 16 4 app/build/outputs/apk/release/app-release-unsigned.apk "$work/app.apk"
"$tools/apksigner" sign --ks "$work/key.p12" --ks-pass pass:throwaway "$work/app.apk"

adb uninstall "$package" || true
adb install "$work/app.apk"
adb logcat -b crash -c
adb shell am start -W -n "$package/.MainActivity"
sleep 10

check_open() {
  adb logcat -b crash -d | tee "$work/crashes"
  if grep -q "Process: $package" "$work/crashes" || ! adb shell pidof "$package"; then
    echo "::error::The app that we would release does not stay open."
    exit 1
  fi
}
check_open

# Everything on the screen, with one element to a line.
screen() {
  # This fails if the screen is still changing.
  adb shell uiautomator dump /sdcard/screen.xml > /dev/null 2>&1 || true
  adb exec-out cat /sdcard/screen.xml | sed 's/></>\n</g'
}

# Taps the middle of the first element to match a pattern.
tap() {
  local x1 y1 x2 y2
  read -r x1 y1 x2 y2 < <(
    screen | grep -m 1 -E "$1" |
      sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/'
  ) || { echo "::error::There is nothing on the screen to match $1"; screen; exit 1; }
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}

tap 'class="android.widget.EditText"'
sleep 2
adb shell input text aylett/packslip-store
sleep 2
tap 'text="Add"'

for _ in {1..20}; do
  sleep 3
  screen > "$work/screen"
  if grep -qE 'text="Version [^"]* is available"' "$work/screen"; then
    echo "The app found and verified our latest release."
    exit 0
  fi
  # GitHub limits anonymous requests by address, and its runners share theirs.
  if grep -q 'text="GitHub will not answer' "$work/screen"; then
    echo "::warning::GitHub is refusing requests, so we could not check that the app finds releases."
    exit 0
  fi
  # The emulator's network is not always ready. A real fault will still be there next time.
  if grep -qE 'text="(Failed to connect|Unable to resolve host)' "$work/screen"; then
    tap 'text="Check again"'
  fi
done
cat "$work/screen"
check_open
echo "::error::The app that we would release cannot find our own latest release."
exit 1
