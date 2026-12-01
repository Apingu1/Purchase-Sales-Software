#!/usr/bin/env bash
set -euo pipefail
pkg=com.apingu.purchasesales
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
fixture="$pkg.cloud.LegacyUpgradeFixtureTest"
regression="$pkg.cloud.UpgradeBusinessRegressionTest"
legacy=legacy-ci
testdir=app/src/androidTest/java/com/apingu/purchasesales/cloud
stage(){ printf '\n=== %s ===\n' "$*"; }
bounded(){ local seconds="$1"; shift; timeout --kill-after=10s "${seconds}s" "$@"; }
instrument(){
  stage "Run $1"
  local output
  output="$(mktemp)"
  bounded 240 adb shell am instrument -w -r -e class "$1" "$runner" | tee "$output"
  grep -Eq 'OK \(1 test\)' "$output"
  rm -f "$output"
}
stage "Prepare legacy test harness (temporary checkout only)"
mkdir -p "$legacy/$testdir"
cp "$testdir/LegacyUpgradeFixtureTest.kt" "$legacy/$testdir/"
cat >> "$legacy/app/build.gradle.kts" <<'GRADLE'

dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
}
GRADLE
stage "Build previous application from pinned legacy source"
(cd "$legacy" && GITHUB_RUN_NUMBER=100 bounded 900 gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest)
stage "Build candidate application with greater version code and same disposable debug signature"
GITHUB_RUN_NUMBER=101 PURCHASE_SALES_CLOUD_DEV=true bounded 900 gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
stage "Install previous APK on disposable emulator"
bounded 120 adb install --no-streaming "$legacy/app/build/outputs/apk/debug/app-debug.apk"
bounded 120 adb install --no-streaming "$legacy/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
instrument "$fixture#seedLegacy"
stage "Remove previous instrumentation package only"
bounded 45 adb uninstall "$pkg.test"
stage "Upgrade application in place without clearing its data"
bounded 120 adb install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
bounded 120 adb install --no-streaming app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
instrument "$fixture#verifyInstalledRecords"
instrument "$regression#existingBusinessAndNewBusinessRemainSeparate"
stage "Legacy upgrade and separate business regression passed"
