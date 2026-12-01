#!/usr/bin/env bash
set -euo pipefail
pkg=com.apingu.purchasesales
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
test_class="$pkg.ui.ResponsiveLayoutTest"
stage(){ printf '\n=== %s ===\n' "$*"; }
bounded(){ local seconds="$1"; shift; timeout --kill-after=10s "${seconds}s" "$@"; }
instrument(){
  local test="$1" profile="$2" output
  output="$(mktemp)"
  bounded 180 adb shell am instrument -w -r -e class "$test" -e layoutProfile "$profile" "$runner" | tee "$output"
  grep -Eq 'OK \(1 test\)' "$output"
  rm -f "$output"
}
restore(){
  timeout 15s adb shell wm size reset || true
  timeout 15s adb shell wm density reset || true
  timeout 15s adb shell settings put system font_scale 1.0 || true
  timeout 15s adb shell cmd uimode night no || true
}
collect_screenshots(){
  mkdir -p responsive-ui-screenshots
  timeout 60s adb pull "/sdcard/Android/data/$pkg/files/layout-checks/." responsive-ui-screenshots/ || echo "::warning::Screenshot pull unavailable"
}
cleanup(){
  local rc=$?
  trap - EXIT
  if [[ "$rc" -ne 0 ]]; then
    mkdir -p responsive-ui-screenshots
    timeout 20s adb exec-out screencap -p > responsive-ui-screenshots/failure.png || true
  fi
  collect_screenshots
  restore
  exit "$rc"
}
trap cleanup EXIT
stage "Build offline-only UI test APKs"
export PURCHASE_SALES_CLOUD_DEV=false
bounded 900 gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
bounded 120 adb install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
bounded 120 adb install --no-streaming -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
bounded 45 adb shell pm clear "$pkg"
instrument "$pkg.cloud.LegacyUpgradeFixtureTest#seedLegacy" seed
bounded 20 adb shell wm density 160
bounded 20 adb shell settings put system accelerometer_rotation 0
bounded 20 adb shell settings put system user_rotation 0
profile(){
  local name="$1" size="$2" font="$3" night="$4" nav="$5"
  stage "Layout profile $name ($size at mdpi; font scale $font; night $night)"
  bounded 20 adb shell am force-stop "$pkg"
  bounded 20 adb shell wm size "$size"
  bounded 20 adb shell settings put system font_scale "$font"
  bounded 20 adb shell cmd uimode night "$night"
  if bounded 20 adb shell cmd overlay enable-exclusive --category --user 0 "com.android.internal.systemui.navbar.$nav"; then
    echo "Requested navigation overlay: $nav"
  else
    echo "::warning::Navigation overlay $nav unavailable on this emulator; retaining existing navigation mode"
  fi
  sleep 2
  instrument "$test_class" "$name"
}
profile narrow 320x640 1.0 yes gestural
profile standard 390x844 1.0 yes gestural
profile large 480x900 1.0 no threebutton
profile accessible 390x844 1.3 no threebutton
profile landscape 844x390 1.0 yes gestural
profile tablet 800x1280 1.0 no gestural
stage "All responsive UI profiles passed"
