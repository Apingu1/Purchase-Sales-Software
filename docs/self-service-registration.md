# Self-service registration

Verified Firebase email/password users are automatically provisioned on their first authenticated GET /v1/account. The backend derives the UID from the verified token, creates the account only when absent, and retains all existing device and revision information. No manual Firebase or D1 approval is required. An existing disabled account is not silently re-enabled. No schema migration is required.

The Android app keeps its existing setup rules: no remote backup means capture existing local data or initialise a blank business if no local database exists. A remote backup on a clean phone requires explicit replacement-device confirmation if another device is active. If both copies exist, automatic overwrite is blocked. Email verification and sign-in remain necessary, and no real account should use the synthetic CI credentials.

Registration is now open to verified email/password accounts, so aggregate Cloudflare free-tier usage can grow beyond the original three users. Existing per-account quotas remain; global registration abuse controls and live cross-account isolation testing remain outstanding. Production signing still uses the previously exposed compatibility certificate.
