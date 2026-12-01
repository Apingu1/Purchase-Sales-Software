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
 ready INTEGER NOT NULL DEFAULT 0 CHECK(ready IN (0,1,2)),
 last_used TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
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

-- Referenced objects are protected from reclamation, including when publishing races GC.
CREATE TABLE IF NOT EXISTS cloud_backup_objects (
 uid TEXT NOT NULL,
 revision INTEGER NOT NULL,
 sha256 TEXT NOT NULL,
 PRIMARY KEY(uid,revision,sha256),
 FOREIGN KEY(uid,revision) REFERENCES cloud_backups(uid,revision) ON DELETE CASCADE,
 FOREIGN KEY(uid,sha256) REFERENCES cloud_objects(uid,sha256)
);
CREATE INDEX IF NOT EXISTS cloud_backup_object_lookup ON cloud_backup_objects(uid,sha256);
CREATE INDEX IF NOT EXISTS cloud_object_gc ON cloud_objects(ready,last_used);
CREATE TRIGGER IF NOT EXISTS cloud_backup_verify_objects
BEFORE INSERT ON cloud_backups
BEGIN
 SELECT CASE WHEN EXISTS(
  SELECT 1 FROM json_each(NEW.manifest,'$.files') f, json_each(f.value,'$.chunks') c
  WHERE NOT EXISTS(SELECT 1 FROM cloud_objects o WHERE o.uid=NEW.uid AND o.sha256=json_extract(c.value,'$.sha256')
     AND o.bytes=json_extract(c.value,'$.bytes') AND o.ready=1)
 ) THEN RAISE(ABORT,'backup object unavailable') END;
END;
CREATE TRIGGER IF NOT EXISTS cloud_backup_retain
AFTER INSERT ON cloud_backups
BEGIN
 INSERT OR IGNORE INTO cloud_backup_objects(uid,revision,sha256)
 SELECT NEW.uid,NEW.revision,json_extract(c.value,'$.sha256')
 FROM json_each(NEW.manifest,'$.files') f,json_each(f.value,'$.chunks') c;
 -- Keep latest ten plus latest revision on each of the preceding 30 calendar days (UTC).
 DELETE FROM cloud_backups WHERE uid=NEW.uid
  AND revision NOT IN (SELECT revision FROM cloud_backups WHERE uid=NEW.uid ORDER BY revision DESC LIMIT 10)
  AND revision NOT IN (
   SELECT MAX(revision) FROM cloud_backups WHERE uid=NEW.uid
    AND date(created_at)>=date('now','-29 days') GROUP BY date(created_at)
  );
END;
