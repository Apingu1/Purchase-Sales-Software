export const CHUNK_BYTES=8*1024*1024;
export const MAX_MANIFEST_BYTES=512*1024;
export const isHash=x=>typeof x==="string"&&/^[0-9a-f]{64}$/.test(x);
export const isId=x=>typeof x==="string"&&/^[a-zA-Z0-9_-]{16,80}$/.test(x);
export const isRevision=x=>Number.isSafeInteger(x)&&x>=0;
const safePath=p=>typeof p==="string"&&p.length<=240&&p.split("/").every(x=>x!=="."&&x!==".."&&/^[A-Za-z0-9_.-]+$/.test(x));
export function validateManifest(m){
 if(!m||m.format!==1||!Array.isArray(m.files)||m.files.length<1||m.files.length>2000)throw Error("Invalid manifest");
 const paths=new Set(),hashes=new Map();let count=0,total=0;
 const files=m.files.map(f=>{
  if(!safePath(f?.path)||paths.has(f.path)||!isRevision(f.bytes)||!Array.isArray(f.chunks)||!isHash(f.sha256))throw Error("Invalid file");
  paths.add(f.path);let sum=0;
  const chunks=f.chunks.map(c=>{
   if(!isHash(c?.sha256)||!Number.isInteger(c.bytes)||c.bytes<1||c.bytes>CHUNK_BYTES)throw Error("Invalid chunk");
   if(hashes.has(c.sha256)&&hashes.get(c.sha256)!==c.bytes)throw Error("Inconsistent chunk length");
   hashes.set(c.sha256,c.bytes);sum+=c.bytes;count++;
   return {sha256:c.sha256,bytes:c.bytes};
  });
  if(sum!==f.bytes)throw Error("File length mismatch");total+=sum;
  return {path:f.path,bytes:f.bytes,sha256:f.sha256,chunks};
 });
 if(count>3000||total>2000000000)throw Error("Backup exceeds limits");
 if(!paths.has("account/catalog.json"))throw Error("Account catalog required");
 return {manifest:{format:1,files},hashes};
}
