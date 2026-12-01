#!/usr/bin/env bash
set -euo pipefail
# Do not enable shell tracing; credentials are ephemeral.
pkg=com.apingu.purchasesales
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
klass="$pkg.cloud.LiveCloudRecoveryTest"
: "${FIREBASE_TEST_EMAIL:?Missing FIREBASE_TEST_EMAIL secret}"
: "${FIREBASE_TEST_PASSWORD:?Missing FIREBASE_TEST_PASSWORD secret}"
export PURCHASE_SALES_CLOUD_DEV=true
gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
meta="$(mktemp)"
chmod 600 "$meta"
trap 'rm -f "$meta"; adb shell pm clear "$pkg" >/dev/null 2>&1 || true' EXIT
credentials() {
  python3 -c 'import os,json; print(json.dumps({"email":os.environ["FIREBASE_TEST_EMAIL"],"password":os.environ["FIREBASE_TEST_PASSWORD"]}))' |
    adb shell -T "run-as $pkg sh -c 'mkdir -p files && cat > files/cloud-test-credentials.json'"
}
instrument() {
  local output
  output="$(adb shell am instrument -w -r -e class "$klass#$1" "$runner")"
  printf '%s\n' "$output"
  grep -Eq 'OK \(1 test\)' <<<"$output"
}
# The first and second instrumentations run in clean, independent app installations.
adb shell pm clear "$pkg" >/dev/null
credentials
instrument uploadAndAutomaticBackup
adb exec-out run-as "$pkg" cat files/cloud-test-device.json > "$meta"
test -s "$meta"
adb shell pm clear "$pkg" >/dev/null
credentials
adb shell -T "run-as $pkg sh -c 'cat > files/cloud-test-device.json'" < "$meta"
instrument restoreAfterDeviceResetAndRejectStaleDevice
echo "Live Android backup, queued update, replacement restore and stale-device rejection passed."
