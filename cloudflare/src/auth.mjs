const KEYS="https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
let cache={expires:0,keys:[]};
function from64(s){
 if(!/^[A-Za-z0-9_-]+$/.test(s))throw Error("Invalid JWT encoding");
 return Uint8Array.from(atob(s.replace(/-/g,"+").replace(/_/g,"/")),c=>c.charCodeAt(0));
}
function part(s){return JSON.parse(new TextDecoder().decode(from64(s)));}
async function keys(force=false){
 if(!force&&Date.now()<cache.expires)return cache.keys;
 const r=await fetch(KEYS);if(!r.ok)throw Error("Signing keys unavailable");
 const j=await r.json();if(!Array.isArray(j.keys))throw Error("Invalid keys");
 const age=Number(/max-age=(\d+)/i.exec(r.headers.get("cache-control")||"")?.[1]||60);
 cache={keys:j.keys,expires:Date.now()+Math.max(0,Math.min(age,3600))*1000};return cache.keys;
}
export function validateClaims(c,project,now=Math.floor(Date.now()/1000)){
 if(c.iss!=="https://securetoken.google.com/"+project||c.aud!==project||
 typeof c.sub!=="string"||c.sub.length<1||c.sub.length>128||
 !Number.isFinite(c.exp)||c.exp<=now||!Number.isFinite(c.iat)||c.iat>now||c.iat<0||
 !Number.isFinite(c.auth_time)||c.auth_time>now||c.auth_time<0||
 c.email_verified!==true||c.firebase?.sign_in_provider!=="password")throw Error("Invalid Firebase claims");
 return c;
}
export async function verifyToken(header,project){
 if(!header?.startsWith("Bearer ")||header.length>12000)throw Error("Authentication required");
 const jwt=header.slice(7).split(".");if(jwt.length!==3)throw Error("Invalid token");
 const h=part(jwt[0]);if(h.alg!=="RS256"||typeof h.kid!=="string"||!h.kid)throw Error("Invalid signing algorithm");
 const matches=k=>k.kid===h.kid&&k.kty==="RSA"&&(!k.alg||k.alg==="RS256");
 let jwk=(await keys()).find(matches);if(!jwk)jwk=(await keys(true)).find(matches);
 if(!jwk)throw Error("Unknown signing key");
 const key=await crypto.subtle.importKey("jwk",jwk,{name:"RSASSA-PKCS1-v1_5",hash:"SHA-256"},false,["verify"]);
 if(!await crypto.subtle.verify("RSASSA-PKCS1-v1_5",key,from64(jwt[2]),new TextEncoder().encode(jwt[0]+"."+jwt[1])))throw Error("Invalid signature");
 return validateClaims(part(jwt[1]),project);
}
