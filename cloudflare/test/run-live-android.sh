#!/usr/bin/env bash
set -euo pipefail
# Do not enable shell tracing; credentials are ephemeral.
pkg=com.apingu.purchasesales
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
klass="$pkg.cloud.LiveCloudRecoveryTest"
: "${FIREBASE_TEST_EMAIL:?Missing FIREBASE_TEST_EMAIL secret}"
: "${FIREBASE_TEST_PASSWORD:?Missing FIREBASE_TEST_PASSWORD secret}"
export PURCHASE_SALES_CLOUD_DEV=true
step(){ printf '\n=== %s ===\n' "$*"; }
bounded(){
  local seconds="$1"; shift
  local rc=0
  timeout --kill-after=10s "${seconds}s" "$@" || rc=$?
  if [[ "$rc" -eq 124 || "$rc" -eq 137 ]]; then
    echo "::error::Stage exceeded its individual deadline (exit $rc). See preceding stage name."
  fi
  return "$rc"
}
step "Build app and instrumentation APKs"
bounded 720 gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
step "Check ADB device"
bounded 30 adb get-state
step "Install application APK"
bounded 120 adb install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
step "Install instrumentation APK"
bounded 120 adb install --no-streaming -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
meta="$(mktemp)"
output="$(mktemp)"
chmod 600 "$meta" "$output"
cleanup(){
  rm -f "$meta" "$output"
  timeout --kill-after=5s 30s adb shell pm clear "$pkg" >/dev/null 2>&1 || true
}
trap cleanup EXIT
credentials() {
  step "Transfer ephemeral test credentials (values suppressed)"
  python3 -c 'import os,json; print(json.dumps({"email":os.environ["FIREBASE_TEST_EMAIL"],"password":os.environ["FIREBASE_TEST_PASSWORD"]}))' |
    bounded 30 adb shell -T "run-as $pkg sh -c 'mkdir -p files && cat > files/cloud-test-credentials.json'"
}
instrument() {
  step "Run instrumentation: $1"
  # Stream the output as it arrives. pipefail catches a timed-out adb command.
  bounded 720 adb shell am instrument -w -r -e class "$klass#$1" "$runner" | tee "$output"
  grep -Eq 'OK \(1 test\)' "$output"
}
step "Clear disposable emulator application data"
bounded 45 adb shell pm clear "$pkg"
credentials
if [[ "${1:-}" == "offline" ]]; then
  instrument offlineChangeAutomaticallyBacksUpOnReconnect
else
  instrument uploadAndAutomaticBackup
fi
step "Capture synthetic device metadata"
bounded 30 adb exec-out run-as "$pkg" cat files/cloud-test-device.json > "$meta"
test -s "$meta"
step "Reset application to simulate a replacement phone"
bounded 45 adb shell pm clear "$pkg"
credentials
step "Transfer previous synthetic device metadata"
bounded 30 adb shell -T "run-as $pkg sh -c 'cat > files/cloud-test-device.json'" < "$meta"
instrument restoreAfterDeviceResetAndRejectStaleDevice
step "Live Android backup, queued update, replacement restore and stale-device rejection passed"
