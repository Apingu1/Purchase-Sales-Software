# Live cloud recovery test

This test connects a disposable Android emulator to the deployed Worker using a dedicated verified Firebase email/password account, approved in D1. GitHub secrets: FIREBASE_TEST_EMAIL and FIREBASE_TEST_PASSWORD. Never use an existing business account or real records.

The live test creates two synthetic businesses, shared customer, expenses, attachments and IMEI/invoice preferences, checks first backup, commits another change through the application mutation gate and waits for WorkManager to upload it. It clears only the disposable emulator app data and restores through the actual Firebase/Cloudflare client. It checks backup integrity, business separation, shared customers, credential exclusion and stale-device/revision rejection.

An existing cloud backup is accepted for repeat runs only if it contains the two known synthetic fixture attachment hashes. Otherwise the test stops before changing device ownership or records. Test backups are intentionally retained in the dedicated test account; do not reuse that account for production.

If Firebase email is unverified, the test attempts to send a verification email and fails explicitly. Verify the link then rerun. No account password, ID token or Cloudflare API token is printed or stored in an artifact. Credentials are transferred through stdin to an ephemeral emulator file and removed after reading.

Limitations: this is not a full upgrade from the legacy release, not a network-disconnection test, and not a two-account live isolation test. Shared mailbox metadata and purchase/sale/VAT workflows need further test coverage. Historical in-place recovery and signing-key transition remain release gates.

## Timeout diagnostics

The runner now prints explicit install, reset, and instrumentation stages and streams instrumentation progress without exposing credentials. Each ADB command is bounded; each instrumentation is capped at 12 minutes, with shorter Kotlin phase limits for Firebase and backup/recovery. A timeout is a test failure, not a successful restore. Non-streaming APK installation avoids reliance on ADB streaming. The precise cause of the previous silent post-build stall is not yet established.
