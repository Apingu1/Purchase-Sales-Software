-- Explicit administrator-approved Firebase UID, never an untrusted email or business ID.
CREATE TABLE IF NOT EXISTS cloud_accounts (
 uid TEXT PRIMARY KEY NOT NULL,
 enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0,1)),
 active_device TEXT,
 device_epoch INTEGER NOT NULL DEFAULT 0 CHECK(device_epoch >= 0),
 quota_bytes INTEGER NOT NULL DEFAULT 2000000000 CHECK(quota_bytes > 0),
 created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS cloud_objects (
 uid TEXT NOT NULL REFERENCES cloud_accounts(uid),
 sha256 TEXT NOT NULL,
 bytes INTEGER NOT NULL CHECK(bytes > 0 AND bytes <= 8388608),
 ready INTEGER NOT NULL DEFAULT 0 CHECK(ready IN (0,1)),
 created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(uid,sha256)
);
CREATE TABLE IF NOT EXISTS cloud_backups (
 uid TEXT NOT NULL REFERENCES cloud_accounts(uid),
 revision INTEGER NOT NULL CHECK(revision > 0),
 backup_id TEXT NOT NULL,
 device_epoch INTEGER NOT NULL,
 manifest TEXT NOT NULL,
 created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(uid,revision),
 UNIQUE(uid,backup_id)
);
