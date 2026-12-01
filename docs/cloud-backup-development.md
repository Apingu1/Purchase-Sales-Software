# Cloud backup development — NOT a release
Baseline feature/purchase-imei-scanner-integrated, commit 574bf7c28aa2f8e44379b5267bb40c68c548b233.

## Agreed design
One Firebase user may own several locally isolated businesses; shared customer and connected mailbox library, separate business details, accounting periods, transactions, invoice numbering, documents, Dropbox settings. One account-level versioned manifest covers all businesses and shared data. R2 objects are content-addressed and scoped by Firebase UID. No Cloudflare secrets in APK.
Existing databases must upgrade in place with preserved signing identity and no destructive migration. Both local and remote populated requires explicit conflict handling. New devices restore before claiming write authority. Offline writes remain pending until confirmed.
Exclude Dropbox access/refresh credentials, mailbox tokens and passwords from backup. Preserve invoice-number tombstones. Safe relative paths, restore path rebasing, file hash verification and consistent SQLite snapshots are mandatory. Do not copy a live WAL database directly.
The public signing-key exposure needs an approved transition before production cloud use.

## Backend foundation
Worker API and D1 migration are implemented for review. Android integration, migration, UI, retention/garbage collection and live integration tests are not release-ready.
Create email/password user in Firebase, verify the email, approve the exact UID:
```sql
INSERT INTO cloud_accounts(uid) VALUES ('FIREBASE_UID_HERE');
```
Disable accounts with enabled=0. No automatic open registration.
Endpoints:
- GET /health
- GET /v1/account
- POST /v1/device/claim {deviceId,expectedRevision,takeover}
- PUT /v1/objects/{sha256} (raw bytes, Content-Length, max 8 MiB)
- GET /v1/objects/{sha256}
- GET /v1/backups/latest
- GET /v1/backups (last 40 entries)
- GET /v1/backups/{revision}
- POST /v1/backups {backupId,expectedRevision,manifest:{format:1,files:[{path,bytes,sha256,chunks:[{sha256,bytes}]}]}}
Authenticated endpoints use Bearer Firebase ID token; writes include X-Device-ID and X-Device-Epoch except claim. Publication uses conditional revision/device checks. Backup versions immutable. Reservation cap 2 GB/account includes incomplete uploads. No automatic purge yet. Do not upload production records until retention and quota management are complete.

## Deployment (owner only; not yet deployed)
Keep bucket private. Test in an isolated environment. From cloudflare/ using Wrangler and scoped credentials:
```sh
npx wrangler d1 migrations apply purchase-sales-accounts --remote
npx wrangler deploy
```
Use restricted deployment token via GitHub Actions Secrets. Never commit it. Verify account isolation, signature rejection, simultaneous claims, interrupted uploads, restore integrity before release.
