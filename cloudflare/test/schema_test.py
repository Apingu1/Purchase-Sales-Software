import json
import sqlite3
import unittest
from pathlib import Path

class BackupSchemaTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.execute("PRAGMA foreign_keys=ON")
        self.db.executescript((Path(__file__).parent.parent/"migrations"/"0001_cloud_backup.sql").read_text())
        for uid in ("alice", "bob"):
            self.db.execute("INSERT INTO cloud_accounts(uid,active_device,device_epoch) VALUES(?,?,1)",(uid,"old-device"))
        self.h="a"*64
        self.m=json.dumps({"format":1,"files":[{"path":"account/catalog.json","bytes":1,"sha256":self.h,"chunks":[{"sha256":self.h,"bytes":1}]}]})
    def object(self,uid):
        self.db.execute("INSERT INTO cloud_objects(uid,sha256,bytes,ready) VALUES(?,?,1,1)",(uid,self.h))
    def publish(self,uid,n,device="old-device",epoch=1,created=None):
        return self.db.execute("""INSERT OR IGNORE INTO cloud_backups(uid,revision,backup_id,device_epoch,manifest,created_at)
          SELECT uid,?,?,device_epoch,?,COALESCE(?,CURRENT_TIMESTAMP) FROM cloud_accounts
          WHERE uid=? AND enabled=1 AND active_device=? AND device_epoch=?
          AND COALESCE((SELECT MAX(revision) FROM cloud_backups WHERE uid=?),0)=?""",
          (n,f"backup-{n}",self.m,created,uid,device,epoch,uid,n-1)).rowcount
    def test_returning_distinguishes_trigger_writes_from_revision_conflict(self):
        self.object("alice")
        query="""INSERT OR IGNORE INTO cloud_backups(uid,revision,backup_id,device_epoch,manifest)
          SELECT uid,?,?,device_epoch,? FROM cloud_accounts
          WHERE uid=? AND enabled=1 AND active_device=? AND device_epoch=?
          AND COALESCE((SELECT MAX(revision) FROM cloud_backups WHERE uid=?),0)=?
          RETURNING revision,backup_id"""
        args=(1,"returning-backup-1",self.m,"alice","old-device",1,"alice",0)
        before=self.db.total_changes
        self.assertEqual(self.db.execute(query,args).fetchall(),[(1,"returning-backup-1")])
        self.assertGreater(self.db.total_changes-before,1)  # trigger writes included
        self.assertEqual(self.db.execute("SELECT count(*) FROM cloud_backup_objects").fetchone()[0],1)
        self.assertEqual(self.db.execute(query,(1,"different-backup",self.m,"alice","old-device",1,"alice",0)).fetchall(),[])
        self.db.execute("UPDATE cloud_accounts SET active_device='new-device',device_epoch=2 WHERE uid='alice'")
        self.assertEqual(self.db.execute(query,(2,"stale-device-backup",self.m,"alice","old-device",1,"alice",1)).fetchall(),[])
        self.assertEqual(self.db.execute(query,(2,"current-device-backup",self.m,"alice","new-device",2,"alice",1)).fetchall(),[(2,"current-device-backup")])
        self.assertEqual(self.db.execute("SELECT revision FROM cloud_backups ORDER BY revision").fetchall(),[(1,),(2,)])
    def test_self_provision_is_idempotent_and_preserves_existing_state(self):
        provision="INSERT INTO cloud_accounts(uid) VALUES(?) ON CONFLICT(uid) DO NOTHING"
        self.db.execute(provision,("new-user",))
        self.assertEqual(self.db.execute("SELECT enabled,active_device,device_epoch,quota_bytes FROM cloud_accounts WHERE uid='new-user'").fetchone(),(1,None,0,2000000000))
        self.db.execute("UPDATE cloud_accounts SET active_device='existing-phone',device_epoch=7,enabled=0 WHERE uid='new-user'")
        self.db.execute(provision,("new-user",))
        self.assertEqual(self.db.execute("SELECT enabled,active_device,device_epoch FROM cloud_accounts WHERE uid='new-user'").fetchone(),(0,"existing-phone",7))
        self.object("alice")
        self.assertEqual(self.publish("alice",1),1)
        self.db.execute(provision,("alice",))
        self.assertEqual(self.db.execute("SELECT revision FROM cloud_backups WHERE uid='alice'").fetchone(),(1,))
    def test_cross_account_and_missing_objects(self):
        self.object("alice")
        self.assertEqual(self.publish("alice",1),1)
        with self.assertRaises(sqlite3.IntegrityError):self.publish("bob",1)
        self.assertEqual(self.db.execute("SELECT count(*) FROM cloud_backups WHERE uid='bob'").fetchone()[0],0)
    def test_stale_device_and_revision(self):
        self.object("alice")
        self.assertEqual(self.publish("alice",1),1)
        self.db.execute("UPDATE cloud_accounts SET active_device='new-device',device_epoch=2 WHERE uid='alice'")
        self.assertEqual(self.publish("alice",2),0)
        self.assertEqual(self.publish("alice",2,"new-device",2),1)
        self.assertEqual(self.publish("alice",2,"new-device",2),0)
    def test_retention_and_protection(self):
        self.object("alice")
        for n in range(1,16):self.assertEqual(self.publish("alice",n,created="2020-01-01 00:00:00"),1)
        self.assertEqual([r[0] for r in self.db.execute("SELECT revision FROM cloud_backups ORDER BY revision")],list(range(6,16)))
        self.assertEqual(self.db.execute("SELECT count(*) FROM cloud_backup_objects").fetchone()[0],10)
        with self.assertRaises(sqlite3.IntegrityError):self.db.execute("DELETE FROM cloud_objects WHERE uid='alice'")
    def test_marked_objects_cannot_be_published(self):
        self.object("alice")
        self.db.execute("UPDATE cloud_objects SET ready=2 WHERE uid='alice'")
        with self.assertRaises(sqlite3.IntegrityError):self.publish("alice",1)

if __name__=="__main__":unittest.main()
