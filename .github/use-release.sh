#!/usr/bin/env bash
# Builds the app as we release it, except for its key and version, and checks on the device that adb
# is connected to that it opens, that it can find and verify our own latest release, that it
# refreshes Sigstore's keys, and that it can read the releases of a project that is not on GitHub.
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

# The app works without fresh keys, so it would not show that it cannot fetch any. It saves them only
# once it has checked them. Only root can see that, which these emulators allow.
check_keys() {
  adb root
  adb wait-for-device
  for _ in {1..3}; do
    if adb shell "test -s /data/data/$package/files/sigstore-keys/targets/trusted_root.json"; then
      echo "The app refreshed Sigstore's keys."
      return
    fi
    # The network may not have been ready. The app tries again when it is opened.
    adb shell am force-stop "$package"
    adb shell am start -W -n "$package/.MainActivity"
    sleep 30
  done
  adb logcat -d -s SigstoreKeys
  echo "::error::The app that we would release cannot refresh Sigstore's keys."
  exit 1
}

# Scrolls towards the end of the list, as uiautomator only sees what is on the screen.
scroll() {
  local x1 y1 x2 y2
  read -r x1 y1 x2 y2 < <(
    screen | grep -m 1 'scrollable="true"' |
      sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/'
  ) || return 0
  # Slowly, so that it does not carry on past what we want to see.
  adb shell input swipe $(((x1 + x2) / 2)) $((y2 - (y2 - y1) / 10)) \
    $(((x1 + x2) / 2)) $((y1 + (y2 - y1) / 10)) 1000
}

add() {
  tap 'class="android.widget.EditText"'
  sleep 2
  adb shell input text "$1"
  sleep 2
  tap 'text="Add"'
}

# Packslip has no app, but ours has to verify its list and its releases to find that out.
check_domain() {
  add packslip.dev
  for _ in {1..30}; do
    sleep 3
    screen > "$work/screen"
    if grep -qE 'text="[^"]*releases? of packslip:packslip.dev has anything' "$work/screen"; then
      echo "The app read and verified Packslip's own releases."
      return
    fi
    if grep -qE 'text="(Failed to connect|Unable to resolve host|https:[^"]* answered with 5)' "$work/screen"; then
      tap 'text="Check again"'
    fi
    # Its row is below ours, so what it says may not be on the screen yet.
    scroll
  done
  cat "$work/screen"
  check_open
  echo "::error::The app that we would release cannot read the releases of a project on a domain."
  exit 1
}

add aylett/packslip-store

for _ in {1..20}; do
  sleep 3
  screen > "$work/screen"
  if grep -qE 'text="Version [^"]* is available"' "$work/screen"; then
    echo "The app found and verified our latest release."
    check_keys
    check_domain
    exit 0
  fi
  # GitHub limits anonymous requests by address, and its runners share theirs.
  if grep -q 'text="GitHub will not answer' "$work/screen"; then
    echo "::warning::GitHub is refusing requests, so we could not check that the app finds releases."
    check_keys
    check_domain
    exit 0
  fi
  # The emulator's network is not always ready, and nor is GitHub. A real fault will still be there
  # next time.
  if grep -qE 'text="(Failed to connect|Unable to resolve host|https:[^"]* answered with 5)' "$work/screen"; then
    tap 'text="Check again"'
  fi
done
cat "$work/screen"
check_open
echo "::error::The app that we would release cannot find our own latest release."
exit 1
