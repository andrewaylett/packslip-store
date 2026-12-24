#!/usr/bin/env bash
# Builds the app as we release it, except for its key and version, and checks that it opens on the
# device that adb is connected to.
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

adb logcat -b crash -d | tee "$work/crashes"
if grep -q "Process: $package" "$work/crashes" || ! adb shell pidof "$package"; then
  echo "::error::The app that we would release does not stay open."
  exit 1
fi
