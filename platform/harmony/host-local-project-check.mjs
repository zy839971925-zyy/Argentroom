// SPDX-License-Identifier: GPL-3.0-or-later
// Execute the actual production ArkTS storage model on a Node host using
// real streaming filesystem + SHA-256 IO and the actual C++ N-API validator
// and renderer. The tiny adapter represents the OS APIs only; not an ArkUI
// runtime/device result. A separate Hvigor build checks real ArkTS typing.
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import assert from 'node:assert/strict';
import {createHash,randomUUID} from 'node:crypto';
import {pathToFileURL} from 'node:url';
import {createRequire} from 'node:module';
import {checkJourney} from './host-studio-journey-check.mjs';
const [addon,assets,source,other]=process.argv.slice(2);
const require=createRequire(import.meta.url),native=require(path.resolve(addon));
const root=fs.mkdtempSync(path.join(os.tmpdir(),'ar-local-project-'));
const digest=x=>createHash('sha256').update(x).digest('hex');
const shaFile=p=>digest(fs.readFileSync(p));
const specifier=pathToFileURL(path.resolve(addon)).href;
try{
 const shim=`
 import fs from 'node:fs';import crypto from 'node:crypto';import {createRequire} from 'node:module';
 export let failCommit=false,originalBytesRead=0;
 const originalFds=new Set();
 export function clearCount(){originalBytesRead=0;}
 export function failNextCommit(){failCommit=true;}
 export const fileIo={
   OpenMode:{READ_ONLY:0,CREATE:64,WRITE_ONLY:1,TRUNC:512},
   accessSync:fs.existsSync,mkdirSync:(p,r)=>fs.mkdirSync(p,{recursive:r??false}),
   listFile:async p=>fs.readdirSync(p),
   statSync:p=>{let s=fs.statSync(p);return {size:s.size,isFile:()=>s.isFile(),mtime:s.mtimeMs/1000};},
   openSync:(p,m)=>{const fd=fs.openSync(p,m);if(p.includes('/native-projects/originals/')&&!p.endsWith('.part'))originalFds.add(fd);return {fd};},
   closeSync:f=>{originalFds.delete(f.fd);fs.closeSync(f.fd);},
   read:async (fd,b)=>{const n=fs.readSync(fd,new Uint8Array(b),0,b.byteLength,null);if(originalFds.has(fd))originalBytesRead+=n;return n;},
   writeSync:(fd,b)=>fs.writeSync(fd,new Uint8Array(b),0,b.byteLength,null),
   fsyncSync:fs.fsyncSync,unlinkSync:fs.unlinkSync,
   renameSync:(a,b)=>{if(failCommit&&b.endsWith('.recipe')){failCommit=false;throw Error('test interrupted before receipt commit');}fs.renameSync(a,b);}
 };
 export const cryptoFramework={createMd:()=>{let h=crypto.createHash('sha256');return {
   update:async b=>h.update(b.data),digest:async()=>({data:h.digest()})};}};
 export const buffer=Buffer;export const util={generateRandomUUID:crypto.randomUUID,TextEncoder:class {encodeInto(s){return new TextEncoder().encode(s);}}};
 `;
 fs.writeFileSync(path.join(root,'shim.mjs'),shim);
 const originalModel=fs.readFileSync(new URL('./entry/src/main/ets/model/NativeProjects.ets',import.meta.url),'utf8');
 const model=originalModel.replace("from '@kit.CoreFileKit'","from './shim.mjs'")
   .replace("from '@kit.CryptoArchitectureKit'","from './shim.mjs'")
   .replace("from '@kit.ArkTS'","from './shim.mjs'")
   .replace("import native from 'libentry.so';",`import {createRequire} from 'node:module';const native=createRequire(import.meta.url)(${JSON.stringify(path.resolve(addon))});`)
   .replace("import { Recipe } from 'libentry.so';","type Recipe=any;");
 fs.writeFileSync(path.join(root,'model.ts'),model);
 const {NativeProjects}=await import(pathToFileURL(path.join(root,'model.ts')).href);
 const io=await import(pathToFileURL(path.join(root,'shim.mjs')).href);
 const {failNextCommit}=io;
 const library=path.join(root,'library');const store=new NativeProjects(library);
 const hash=shaFile(source),alternate=shaFile(other),portableID=randomUUID();
 const src={path:source,name:path.basename(source),sha256:hash,raw:true,portableID};
 const look={film:'kodak_portra_400',paperID:'kodak_2383',filmEV:.5,paperEV:-.25,highlights:-15,shadows:25,
   whites:8,blacks:-12,halo:.75,headroom:3,fast:true,grain:false,autoExposure:true,rawWhiteBalance:3,
   rawTemperature:4200,rawTint:1.15,frameFormat:'135',frameFog:.2,frameLeaks:.1,
   cropActive:true,cropCenterX:.5,cropCenterY:.5,cropSizeX:.6,cropSizeY:.8};
 assert.equal(native.validateRecipe(look),true);
 const a=await store.save(src,look,6_000_000);
 assert.equal(shaFile(store.sourcePath(a)),hash);assert.deepEqual(a.recipe,look);
 const update={...look,filmEV:1.1,frameLeaks:.3};
 io.clearCount();
 const b=await store.save({...src,path:store.sourcePath(a)},update,12_000_000,a.id);
 assert.equal(io.originalBytesRead,2*a.bytes,'one full source check before commit and one after');
 console.log('PASS same-path update read',io.originalBytesRead,'source bytes on',a.bytes,'byte original');
 // Same hash claim, distinct incoming path. Its contents must still be checked.
 const forged=path.join(root,'forged.raw');fs.copyFileSync(source,forged);
 const forgedFd=fs.openSync(forged,'r+');const altered=Buffer.from([fs.readFileSync(source)[0]^1]);
 fs.writeSync(forgedFd,altered,0,1,0);fs.closeSync(forgedFd);
 await assert.rejects(store.save({...src,path:forged},look,6_000_000,a.id),/SHA-256/);
 assert.equal(a.id,b.id);assert.deepEqual(b.recipe,update);
 const c=await store.save(src,look,3_000_000);assert.notEqual(c.id,a.id);
 assert.equal(store.sourcePath(b),store.sourcePath(c));
 assert.equal(fs.readdirSync(path.dirname(store.sourcePath(b))).length,1);
 assert.equal((await store.list()).length,2);
 const restarted=new NativeProjects(library);
 assert.deepEqual((await restarted.reopen(a.id)).recipe,update);
 assert.deepEqual((await restarted.reopen(c.id)).recipe,look);
 assert.equal((await restarted.reopen(c.id)).portableID,portableID);
 assert.equal((await restarted.reopen(a.id)).pixelCeiling,12_000_000);
 // Ordinary interrupted receipt update must not replace the preceding recipe.
 failNextCommit();await assert.rejects(restarted.save(src,{...look,filmEV:2},6_000_000,a.id));
 assert.deepEqual((await restarted.reopen(a.id)).recipe,update);
 // Refuse switching an existing project to a different original.
 await assert.rejects(restarted.save({path:other,name:path.basename(other),sha256:alternate,raw:true},
   look,6_000_000,a.id));
 assert.deepEqual((await restarted.reopen(a.id)).recipe,update);
 // A user-visible invalid adjustment is rejected before touching a recipe.
 await assert.rejects(restarted.save(src,{...look,filmEV:80},6_000_000,a.id));
 assert.deepEqual((await restarted.reopen(a.id)).recipe,update);
 // A physically corrupted copy cannot be mistaken for the verified original.
 const corrupt=store.sourcePath(a),fd=fs.openSync(corrupt,'r+'),first=Buffer.alloc(1);
 fs.readSync(fd,first,0,1,0);fs.writeSync(fd,Buffer.from([first[0]^1]),0,1,0);fs.closeSync(fd);
 await assert.rejects(restarted.reopen(a.id));fs.copyFileSync(source,corrupt);
 assert.equal(shaFile(corrupt),hash);
 const receipt=path.join(library,'native-projects','records',a.id+'.recipe'),before=fs.readFileSync(receipt);
 fs.appendFileSync(receipt,'\n');await assert.rejects(restarted.reopen(a.id));fs.writeFileSync(receipt,before);
 const reopened=await restarted.reopen(a.id);
 native.configure(assets);
 const original=await native.renderRaw(source,root,true,350000,1400000000,update,true);
 const restored=await native.renderRaw(store.sourcePath(reopened),root,true,350000,1400000000,reopened.recipe,true);
 assert.deepEqual(restored.rgba,original.rgba);assert.deepEqual(restored.reference,original.reference);
 const firstLook=await native.renderRaw(store.sourcePath(c),root,true,350000,1400000000,c.recipe,true);
 assert.notEqual(digest(Buffer.from(firstLook.rgba)),digest(Buffer.from(restored.rgba)));
 await checkJourney({root,addon,assets,source,hash,io});
 assert.equal(shaFile(source),hash);assert.equal(shaFile(other),alternate);
 console.log('PASS native project save, explicit update, independent version, one shared exact source, process-style reopen/cap, portable identity, failed commit recovery, original mismatch, invalid adjustment, damaged file/receipt, actual RAW rendering byte-identical; '+restored.width+'x'+restored.height);
}finally{native.releasePreview();fs.rmSync(root,{recursive:true,force:true});}
