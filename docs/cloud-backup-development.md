# Cloud backup & multiple businesses — development branch
Baseline feature/purchase-imei-scanner-integrated (574bf7c28aa2f8e44379b5267bb40c68c548b233). Do not distribute to production phones yet.

## Implementation
- Original package and signing identity retained for upgrade compatibility. The existing Room file is the first business and the shared customer/mailbox library. New businesses have independent Room files, invoice document directories, IMEI assignments, invoice numbering preferences, Dropbox settings and deletion queues. Business switching, creation and archive/unarchive are implemented.
- Firebase email/password, registration, verification, reset and cached same-account sign-in. Explicit administrator-approved UID in D1. One account covers every business. Device ownership prevents other accounts from unlocking the existing local records.
- Transaction-based SQLite copies with approved attachments, account catalog, IMEI and numbering settings. Exclude Dropbox tokens and email credentials; restored mailbox metadata is disconnected until re-authorized. GZIP SQLite copies and hashed chunks; upload only missing chunks. Worker authenticates Firebase tokens and scopes all access to UID.
- Persistent queued backups after mutations with periodic fallback. No internet means local entry continues after initial setup. First migration uploads existing records before unlocking; clean-phone recovery validates hashes and rebases document paths before installing; conflicts block rather than overwrite. One active writing device with explicit takeover and revision check.
- Backup history, manual backup export, status, last successful backup and manual backup now. Last ten snapshots plus most recent snapshot per day for 30 UTC days; orphan objects reclaimed after two days. Hard reservation cap 2 GB/account, max 2,000 files / 3,000 chunks per snapshot. Monitor storage as documents accumulate.
- Cloud feature compile flag PURCHASE_SALES_CLOUD_DEV=true on feature-branch CI. The branch produces a clearly named development-only APK artifact for disposable test phones. It must not be installed on existing business phones. The synthetic emulator round-trip workflow is separate from the JVM build.

## Required validation and release gates
A successful JVM build is not an end-to-end recovery test. Validate on disposable test phones/emulators before using actual records: existing v10 upgrade, same-signature installation, multiple businesses, shared email/customers, invoice and IMEI accuracy, offline mutations, cloud upload, full fresh-device recovery, corruption and interruption, two accounts cannot read each other's data, stale device cannot publish. Verify backup and restore against a real test Cloudflare environment. Manual in-place restore of historical versions or a single business is not implemented; no automatic overwrite of live records. Manual export ZIP is a recovery artifact, not an import feature yet.
Signing key currently exists in public repository; treat it as exposed and plan approved signing-key transition before production cloud use. Never uninstall existing app or change signing identity until data is independently preserved and migration tested.

## Cloudflare deployment — not performed by this branch
The configuration points to the supplied Worker, D1 database and private R2 bucket. Confirm bucket public access disabled and Firebase email/password enabled. Use an isolated test environment before production data; D1 schema is initial and must not replace unrelated tables.
Using Wrangler from cloudflare/ with a scoped account token (Workers Scripts Edit, D1 Edit for remote migrations; additional binding permissions only if required):
```sh
npx wrangler d1 migrations apply purchase-sales-accounts --remote
npx wrangler deploy
```
Store deployment token only in GitHub Actions Secrets or local secure environment, never in GitHub code or chat. No R2 API key needed. Verify /health and API integration after deployment.
Create Firebase email/password users, verify email, then approve exact UID in D1:
```sql
INSERT INTO cloud_accounts(uid) VALUES ('FIREBASE_UID_HERE');
```
Disable accounts with enabled=0. No open automatic provisioning. Firebase public configuration is embedded in Android; it is not a private service account key. Restrict and monitor Firebase project as appropriate.
