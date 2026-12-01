#!/usr/bin/env bash
set -euo pipefail
# Deliberate compatibility release: legacy signing key is already public.
# Do not print key contents or pass this build off as a secure key rotation.
pkg=com.apingu.purchasesales
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
fixture="$pkg.cloud.LegacyUpgradeFixtureTest"
regression="$pkg.cloud.UpgradeBusinessRegressionTest"
legacy=legacy-ci
testdir=app/src/androidTest/java/com/apingu/purchasesales/cloud
expected=9f66f2fceeabc2a37b5327ea45b73e1c6262196de53de2772cb8034d86f1923d
signer="$ANDROID_HOME/build-tools/35.0.0/apksigner"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt"
stage(){ printf '\n=== %s ===\n' "$*"; }
bounded(){ local seconds="$1"; shift; timeout --kill-after=10s "${seconds}s" "$@"; }
verify_signer(){
  local apk="$1" cert
  cert="$("$signer" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
  [[ "$cert" == "$expected" ]] || { echo "::error::Unexpected APK signer"; exit 1; }
  printf 'Verified existing signing certificate for %s\n' "$apk"
}
instrument(){
  stage "Run $1"
  local output
  output="$(mktemp)"
  bounded 240 adb shell am instrument -w -r -e class "$1" "$runner" | tee "$output"
  grep -Eq 'OK \(1 test\)' "$output"
  rm -f "$output"
}
stage "Prepare original signing certificate and verify the historical APK configuration"
keydir="$(mktemp -d)"
trap 'rm -rf "$keydir"' EXIT
chmod 700 "$keydir"
base64 --decode "$legacy/ci-signing/purchase-sales-update.keystore.b64" > "$keydir/update.keystore"
chmod 600 "$keydir/update.keystore"
export PURCHASE_SALES_KEYSTORE_PATH="$keydir/update.keystore"
# Historical build uses the same defaults for key alias and passwords.
stage "Prepare legacy instrumentation harness"
mkdir -p "$legacy/$testdir"
cp "$testdir/LegacyUpgradeFixtureTest.kt" "$legacy/$testdir/"
cat >> "$legacy/app/build.gradle.kts" <<'GRADLE'

dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
}
GRADLE
stage "Build previous APK at the historical version code 257"
(cd "$legacy" && GITHUB_RUN_NUMBER=257 bounded 900 gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest)
old="$legacy/app/build/outputs/apk/debug/app-debug.apk"
oldtest="$legacy/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
verify_signer "$old"
verify_signer "$oldtest"
stage "Build non-debuggable cloud-enabled compatibility release and run unit tests"
release_code=$((10000 + GITHUB_RUN_NUMBER))
GITHUB_RUN_NUMBER="$release_code" PURCHASE_SALES_CLOUD_DEV=true PURCHASE_SALES_COMPAT_RELEASE=true bounded 900 gradle --no-daemon :app:testReleaseUnitTest :app:assembleRelease :app:assembleReleaseAndroidTest
candidate=app/build/outputs/apk/release/app-release.apk
candidate_test=app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
verify_signer "$candidate"
verify_signer "$candidate_test"
old_badging="$("$aapt" dump badging "$old")"
new_badging="$("$aapt" dump badging "$candidate")"
grep -F "package: name='$pkg' versionCode='257'" <<<"$old_badging"
grep -F "package: name='$pkg' versionCode='$release_code'" <<<"$new_badging"
if grep -q '^application-debuggable' <<<"$new_badging"; then
  echo "::error::Compatibility release must not be debuggable"
  exit 1
fi
stage "Install original signed APK and create synthetic records"
bounded 120 adb install --no-streaming "$old"
bounded 120 adb install --no-streaming "$oldtest"
instrument "$fixture#seedLegacy"
stage "Remove only old instrumentation package"
bounded 45 adb uninstall "$pkg.test"
stage "Install the exact signed release APK as an in-place update"
bounded 120 adb install --no-streaming -r "$candidate"
bounded 120 adb install --no-streaming "$candidate_test"
instrument "$fixture#verifyInstalledRecords"
instrument "$regression#existingBusinessAndNewBusinessRemainSeparate"
stage "Export only the exact tested release APK"
mkdir -p release-artifact
cp "$candidate" release-artifact/Purchase-Sales-Software.apk
sha256sum release-artifact/Purchase-Sales-Software.apk | tee release-artifact/SHA256SUMS.txt
printf 'Package: %s\nVersion code: %s\nSigning certificate SHA-256: %s\nLegacy APK version: 257\nIn-place signed upgrade and record verification: PASS\nWarning: legacy signer was previously publicly exposed; this compatibility build is not a secure signing-key rotation.\n' "$pkg" "$release_code" "$expected" > release-artifact/BUILD-VERIFICATION.txt
stage "Compatibility release signed upgrade passed"
