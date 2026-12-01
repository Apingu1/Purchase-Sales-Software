# Compatibility release

The existing Android package is `com.apingu.purchasesales`. Historical Android APK run 41826911105 built version code 257 using certificate SHA-256 9f66f2fceeabc2a37b5327ea45b73e1c6262196de53de2772cb8034d86f1923d.

The compatibility release intentionally retains that certificate so the existing install can be updated without uninstalling. The old signing key was publicly exposed: this is not a secure rotation. It is not safe to describe it as resolving signing-key security. A future key rotation requires a privately controlled new key, a tested signing lineage on supported Android versions, and an independent verified export/recovery route. Live cross-account testing was deferred by the owner.

The release workflow rebuilds the historical commit with its original certificate, seeds synthetic purchase/sales/expense records, installs the exact non-debuggable release APK with `adb install -r` (without deleting app data), verifies records and business separation, and uploads that exact APK only if the test succeeds. It uses a distinct version code series (10000 + compatibility workflow run number); future releases must use a higher code. Existing regular Android APK CI outputs are development-only and have lower version codes.

Before installing on a real phone: preserve a separate copy of business records and invoices; confirm the installed version was signed with the historical certificate; install as an update, never uninstall to resolve a signature mismatch. A real first cloud enrolment requires an approved verified Firebase user with an empty cloud account; do not reuse the synthetic test account.
