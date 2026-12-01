import test from "node:test";
import assert from "node:assert/strict";
import {webcrypto} from "node:crypto";
import worker from "../src/worker.mjs";

test("verified Firebase account lookup provisions once, never trusts caller-supplied UID, preserves disabled and existing accounts",async()=>{
 const cryptoImpl=globalThis.crypto||webcrypto;
 const pair=await cryptoImpl.subtle.generateKey({name:"RSASSA-PKCS1-v1_5",modulusLength:2048,publicExponent:new Uint8Array([1,0,1]),hash:"SHA-256"},true,["sign","verify"]);
 const publicKey=await cryptoImpl.subtle.exportKey("jwk",pair.publicKey);
 const project="synthetic-registration-test",kid="test-registration-key";
 const originalFetch=globalThis.fetch;
 const accounts=new Map(),backups=new Map();
 let inserts=0;
 const DB={prepare(sql){return {bind(...args){return {
  async first(){
   if(sql.startsWith("SELECT * FROM cloud_accounts"))return accounts.get(args[0])||null;
   if(sql.startsWith("SELECT revision,backup_id,manifest,created_at FROM cloud_backups"))return backups.get(args[0])||null;
   throw Error("Unexpected read: "+sql);
  },
  async run(){
   assert.equal(sql,"INSERT INTO cloud_accounts(uid) VALUES(?) ON CONFLICT(uid) DO NOTHING");
   assert.equal(args.length,1);
   if(!accounts.has(args[0])){accounts.set(args[0],{uid:args[0],enabled:1,active_device:null,device_epoch:0,quota_bytes:2000000000});inserts++;}
   return {meta:{changes:1}};
  }
 }}}}};
 globalThis.fetch=async()=>Response.json({keys:[{...publicKey,kid,alg:"RS256"}]},{headers:{"cache-control":"max-age=60"}});
 const enc=x=>Buffer.from(JSON.stringify(x)).toString("base64url");
 async function token(uid,patch={}){
  const now=Math.floor(Date.now()/1000);
  const claims={iss:"https://securetoken.google.com/"+project,aud:project,sub:uid,iat:now-5,exp:now+3600,auth_time:now-5,email_verified:true,firebase:{sign_in_provider:"password"},...patch};
  const prefix=enc({alg:"RS256",kid})+"."+enc(claims);
  const signature=await cryptoImpl.subtle.sign("RSASSA-PKCS1-v1_5",pair.privateKey,new TextEncoder().encode(prefix));
  return prefix+"."+Buffer.from(signature).toString("base64url");
 }
 async function req(path,auth){return worker.fetch(new Request("https://example.invalid"+path,{headers:auth?{Authorization:"Bearer "+auth}:{}}),{DB,FIREBASE_PROJECT_ID:project});}
 try{
  assert.equal((await req("/v1/account")).status,401);
  assert.equal((await req("/v1/account",await token("unverified",{email_verified:false}))).status,401);
  assert.equal((await req("/v1/account",await token("wrong-project",{aud:"wrong"}))).status,401);
  assert.equal(inserts,0);
  const t=await token("new-user");
  assert.equal((await req("/v1/backups/latest",t)).status,403);
  assert.equal(inserts,0);
  const responses=await Promise.all([req("/v1/account?uid=other",t),req("/v1/account",t)]);
  for(const response of responses){assert.equal(response.status,200);assert.deepEqual(await response.json(),{revision:0,deviceEpoch:0,activeDevice:null,quotaBytes:2000000000});}
  assert.equal(inserts,1);
  assert.equal(accounts.has("other"),false);
  accounts.set("new-user",{uid:"new-user",enabled:1,active_device:"existing-phone",device_epoch:3,quota_bytes:2000000000});
  backups.set("new-user",{revision:4});
  assert.deepEqual(await (await req("/v1/account",t)).json(),{revision:4,deviceEpoch:3,activeDevice:"existing-phone",quotaBytes:2000000000});
  accounts.get("new-user").enabled=0;
  assert.equal((await req("/v1/account",t)).status,403);
  assert.equal(accounts.get("new-user").enabled,0);
  assert.equal(inserts,1);
 }finally{globalThis.fetch=originalFetch;}
});
