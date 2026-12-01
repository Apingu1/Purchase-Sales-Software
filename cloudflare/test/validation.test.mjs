import test from "node:test";
import assert from "node:assert/strict";
import {validateClaims} from "../src/auth.mjs";
import {validateManifest,CHUNK_BYTES} from "../src/manifest.mjs";
const h="a".repeat(64),p="purchase-sales-software";
const claims={iss:"https://securetoken.google.com/"+p,aud:p,sub:"user1",exp:200,iat:90,auth_time:80,email_verified:true,firebase:{sign_in_provider:"password"}};
const file={path:"account/catalog.json",bytes:3,sha256:h,chunks:[{sha256:h,bytes:3}]};
test("valid Firebase claims",()=>assert.equal(validateClaims(claims,p,100).sub,"user1"));
test("reject invalid claims",()=>{
 for(const patch of [{aud:"other"},{exp:100},{auth_time:101},{email_verified:false},{sub:""},{firebase:{sign_in_provider:"anonymous"}}])assert.throws(()=>validateClaims({...claims,...patch},p,100));
});
test("accept valid manifest",()=>assert.equal(validateManifest({format:1,files:[file]}).hashes.get(h),3));
test("reject traversal, duplicates, missing catalog, invalid lengths",()=>{
 for(const files of [[{...file,path:"../account/catalog.json"}],[file,file],[{...file,path:"other"}],[{...file,bytes:4}],[{...file,chunks:[{sha256:h,bytes:CHUNK_BYTES+1}]}]])assert.throws(()=>validateManifest({format:1,files}));
});
