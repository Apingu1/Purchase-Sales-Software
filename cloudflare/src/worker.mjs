import {verifyToken} from "./auth.mjs";
import {CHUNK_BYTES,MAX_MANIFEST_BYTES,isHash,isId,isRevision,validateManifest} from "./manifest.mjs";
const json=(body,status=200)=>Response.json(body,{status,headers:{"Cache-Control":"no-store","X-Content-Type-Options":"nosniff"}});
class HttpError extends Error{constructor(status,message){super(message);this.status=status;}}
const fail=(status,message)=>{throw new HttpError(status,message);};
const keyFor=(uid,hash)=>"accounts/"+encodeURIComponent(uid)+"/objects/"+hash;
const changes=r=>r.meta?.changes||0;
async function bodyJson(req,max=MAX_MANIFEST_BYTES){
 const reader=req.body?.getReader();if(!reader)fail(400,"Missing body");
 let n=0;const parts=[];
 while(true){const {done,value}=await reader.read();if(done)break;n+=value.byteLength;if(n>max){await reader.cancel();fail(413,"Request too large");}parts.push(value);}
 const bytes=new Uint8Array(n);let pos=0;for(const p of parts){bytes.set(p,pos);pos+=p.length;}
 try{return JSON.parse(new TextDecoder().decode(bytes));}catch{fail(400,"Invalid JSON");}
}
async function account(db,uid,provision=false){
 // Called only after the signed, email-verified Firebase token is validated.
 // No email, UID, quota or device information is accepted from the request body.
 let a=await db.prepare("SELECT * FROM cloud_accounts WHERE uid=?").bind(uid).first();
 if(!a&&provision){
  await db.prepare("INSERT INTO cloud_accounts(uid) VALUES(?) ON CONFLICT(uid) DO NOTHING").bind(uid).run();
  a=await db.prepare("SELECT * FROM cloud_accounts WHERE uid=?").bind(uid).first();
 }
 if(!a)fail(403,"Set up your account first");
 if(a.enabled!==1)fail(403,"Account access disabled");
 return a;
}
async function latest(db,uid){
 return db.prepare("SELECT revision,backup_id,manifest,created_at FROM cloud_backups WHERE uid=? ORDER BY revision DESC LIMIT 1").bind(uid).first();
}
function active(a,req){
 const device=req.headers.get("X-Device-ID"),epoch=Number(req.headers.get("X-Device-Epoch"));
 if(!isId(device)||!Number.isSafeInteger(epoch)||epoch<1||device!==a.active_device||epoch!==a.device_epoch)fail(409,"Device not active");
 return {device,epoch};
}
async function handle(req,env){
 const path=new URL(req.url).pathname,method=req.method;
 if(path==="/health"&&method==="GET")return json({ok:true,service:"purchase-sales-backup",apiVersion:1});
 let user;try{user=await verifyToken(req.headers.get("Authorization"),env.FIREBASE_PROJECT_ID);}catch{fail(401,"Valid verified Firebase login required");}
 const uid=user.sub,db=env.DB,a=await account(db,uid,path==="/v1/account"&&method==="GET");
 if(path==="/v1/account"&&method==="GET"){
  const last=await latest(db,uid);return json({revision:last?.revision||0,deviceEpoch:a.device_epoch,activeDevice:a.active_device,quotaBytes:a.quota_bytes});
 }
 if(path==="/v1/device/claim"&&method==="POST"){
  const b=await bodyJson(req,4096);if(!isId(b.deviceId)||!isRevision(b.expectedRevision))fail(400,"Invalid claim");
  if(a.active_device===b.deviceId)return json({deviceEpoch:a.device_epoch});
  if(a.active_device&&(b.takeover!==true||Math.floor(Date.now()/1000)-user.auth_time>300))fail(409,"Explicit takeover and recent sign-in required");
  const r=await db.prepare(`UPDATE cloud_accounts SET active_device=?,device_epoch=device_epoch+1 WHERE uid=? AND enabled=1 AND device_epoch=? AND COALESCE((SELECT MAX(revision) FROM cloud_backups WHERE uid=?),0)=?`).bind(b.deviceId,uid,a.device_epoch,uid,b.expectedRevision).run();
  if(changes(r)!==1)fail(409,"Account changed; refresh and restore first");return json({deviceEpoch:a.device_epoch+1});
 }
 if(path==="/v1/objects/missing"&&method==="POST"){
  active(a,req);const b=await bodyJson(req,16384);
  if(!Array.isArray(b.hashes)||b.hashes.length>90||!b.hashes.every(isHash))fail(400,"Invalid hashes");
  const hashes=[...new Set(b.hashes)];if(!hashes.length)return json({missing:[]});
  const rows=await db.prepare("SELECT sha256 FROM cloud_objects WHERE uid=? AND ready=1 AND sha256 IN ("+hashes.map(()=>"?").join(",")+")").bind(uid,...hashes).all();
  const ready=new Set(rows.results.map(o=>o.sha256));
  await db.prepare("UPDATE cloud_objects SET last_used=CURRENT_TIMESTAMP WHERE uid=? AND ready=1 AND sha256 IN ("+hashes.map(()=>"?").join(",")+")").bind(uid,...hashes).run();
  return json({missing:hashes.filter(h=>!ready.has(h))});
 }
 const objectMatch=/^\/v1\/objects\/([0-9a-f]{64})$/.exec(path);
 if(objectMatch){
  const hash=objectMatch[1],key=keyFor(uid,hash);
  if(method==="GET"){
   const row=await db.prepare("SELECT bytes FROM cloud_objects WHERE uid=? AND sha256=? AND ready=1").bind(uid,hash).first();
   if(!row)fail(404,"Object not found");
   const obj=await env.BACKUPS.get(key);if(!obj||obj.size!==row.bytes)fail(503,"Backup object missing or damaged");
   return new Response(obj.body,{headers:{"Content-Type":"application/octet-stream","Content-Length":String(obj.size),"Cache-Control":"no-store","X-Content-Type-Options":"nosniff"}});
  }
  if(method==="PUT"){
   const {device,epoch}=active(a,req);
   const header=req.headers.get("Content-Length"),size=Number(header);
   if(!header||!Number.isInteger(size)||size<1||size>CHUNK_BYTES||!req.body)fail(400,"Invalid object length");
   await db.prepare(`INSERT OR IGNORE INTO cloud_objects(uid,sha256,bytes) SELECT uid,?,? FROM cloud_accounts WHERE uid=? AND enabled=1 AND active_device=? AND device_epoch=? AND (SELECT COALESCE(SUM(bytes),0) FROM cloud_objects WHERE uid=?)+?<=quota_bytes`).bind(hash,size,uid,device,epoch,uid,size).run();
   const row=await db.prepare("SELECT bytes,ready FROM cloud_objects WHERE uid=? AND sha256=?").bind(uid,hash).first();
   if(!row)fail(409,"Storage quota exceeded or device changed");if(row.bytes!==size)fail(409,"Object length conflicts");
   if(row.ready===2)fail(503,"Object reclamation in progress; retry");
   const lease=await db.prepare("UPDATE cloud_objects SET last_used=CURRENT_TIMESTAMP WHERE uid=? AND sha256=? AND ready<>2").bind(uid,hash).run();
   if(changes(lease)!==1)fail(503,"Object reclamation in progress; retry");
   if(row.ready===1){const head=await env.BACKUPS.head(key);if(head?.size===size)return json({sha256:hash,bytes:size,alreadyPresent:true});}
   let written;
   try{written=await env.BACKUPS.put(key,req.body,{sha256:hash,httpMetadata:{contentType:"application/octet-stream"}});}catch{fail(400,"Object upload failed checksum or storage validation");}
   if(!written||written.size!==size)fail(400,"Object length mismatch");
   await db.prepare("UPDATE cloud_objects SET ready=1,last_used=CURRENT_TIMESTAMP WHERE uid=? AND sha256=? AND bytes=? AND ready<>2").bind(uid,hash,size).run();
   return json({sha256:hash,bytes:size},201);
  }
 }
 if(path==="/v1/backups/latest"&&method==="GET"){
  const row=await latest(db,uid);if(!row)return json({revision:0,manifest:null});
  return json({revision:row.revision,backupId:row.backup_id,createdAt:row.created_at,manifest:JSON.parse(row.manifest)});
 }
 if(path==="/v1/backups"&&method==="GET"){
  const rows=await db.prepare("SELECT revision,backup_id,created_at FROM cloud_backups WHERE uid=? ORDER BY revision DESC LIMIT 40").bind(uid).all();
  return json({backups:rows.results});
 }
 const historical=/^\/v1\/backups\/([1-9][0-9]{0,12})$/.exec(path);
 if(historical&&method==="GET"){
  const row=await db.prepare("SELECT revision,backup_id,manifest,created_at FROM cloud_backups WHERE uid=? AND revision=?").bind(uid,Number(historical[1])).first();
  if(!row)fail(404,"Backup not found");
  return json({revision:row.revision,backupId:row.backup_id,createdAt:row.created_at,manifest:JSON.parse(row.manifest)});
 }
 if(path==="/v1/backups"&&method==="POST"){
  const {device,epoch}=active(a,req),b=await bodyJson(req);
  if(!isId(b.backupId)||!isRevision(b.expectedRevision))fail(400,"Invalid backup ID or revision");
  let checked;try{checked=validateManifest(b.manifest);}catch(e){fail(400,e.message);}
  const manifest=JSON.stringify(checked.manifest);
  const prior=await db.prepare("SELECT revision,manifest FROM cloud_backups WHERE uid=? AND backup_id=?").bind(uid,b.backupId).first();
  if(prior){if(prior.manifest!==manifest)fail(409,"Backup ID already used");return json({revision:prior.revision,idempotent:true});}
  const hashes=[...checked.hashes.keys()];
  for(let i=0;i<hashes.length;i+=90){
   const part=hashes.slice(i,i+90);
   const rows=await db.prepare("SELECT sha256,bytes FROM cloud_objects WHERE uid=? AND ready=1 AND sha256 IN ("+part.map(()=>"?").join(",")+")").bind(uid,...part).all();
   if(rows.results.length!==part.length||rows.results.some(o=>o.bytes!==checked.hashes.get(o.sha256)))fail(409,"Backup has missing objects");
  }
  const revision=b.expectedRevision+1;
  // The insert also fires triggers that maintain reference rows and retention.
  // D1 metadata is not a reliable assertion that exactly one backup was inserted.
  // RETURNING reports the top-level inserted row, independently of trigger writes.
  const inserted=await db.prepare(`INSERT OR IGNORE INTO cloud_backups(uid,revision,backup_id,device_epoch,manifest) SELECT uid,?,?,device_epoch,? FROM cloud_accounts WHERE uid=? AND enabled=1 AND active_device=? AND device_epoch=? AND COALESCE((SELECT MAX(revision) FROM cloud_backups WHERE uid=?),0)=? RETURNING revision,backup_id`).bind(revision,b.backupId,manifest,uid,device,epoch,uid,b.expectedRevision).first();
  if(!inserted){
   // A concurrent retry of the identical operation is safe; never accept another backup.
   const committed=await db.prepare("SELECT revision,manifest FROM cloud_backups WHERE uid=? AND backup_id=?").bind(uid,b.backupId).first();
   if(committed && committed.revision===revision && committed.manifest===manifest)return json({revision,idempotent:true});
   fail(409,"Revision or device changed; do not overwrite");
  }
  if(inserted.revision!==revision||inserted.backup_id!==b.backupId)fail(503,"Backup publication could not be verified");
  return json({revision},201);
 }
 fail(404,"Not found");
}
// Mark first, delete R2 next, then release reservation. If interrupted, the next run resumes.
// A marked object cannot be uploaded or used by a new published backup.
async function reclaim(env){
 const db=env.DB;
 await db.prepare(`UPDATE cloud_objects SET ready=2 WHERE rowid IN (
   SELECT o.rowid FROM cloud_objects o WHERE o.ready<>2 AND o.last_used < datetime('now','-2 days')
    AND NOT EXISTS(SELECT 1 FROM cloud_backup_objects r WHERE r.uid=o.uid AND r.sha256=o.sha256)
   ORDER BY o.last_used LIMIT 40)`).run();
 const rows=(await db.prepare("SELECT uid,sha256 FROM cloud_objects WHERE ready=2 LIMIT 40").all()).results;
 if(!rows.length)return;
 await env.BACKUPS.delete(rows.map(r=>keyFor(r.uid,r.sha256)));
 await db.prepare("DELETE FROM cloud_objects WHERE ready=2 AND ("+
   rows.map(()=>"(uid=? AND sha256=?)").join(" OR ")+")").bind(...rows.flatMap(r=>[r.uid,r.sha256])).run();
}
export default {
 async fetch(req,env){try{return await handle(req,env);}catch(e){if(e instanceof HttpError)return json({error:e.message},e.status);console.error("Backup API failure",e?.name);return json({error:"Backup service unavailable"},503);}},
 async scheduled(_event,env,ctx){ctx.waitUntil(reclaim(env));}
};
