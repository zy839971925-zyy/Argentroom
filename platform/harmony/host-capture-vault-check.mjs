// SPDX-License-Identifier: GPL-3.0-or-later
// Real file, SHA and interruption behavior of the production ArkTS vault;
// Node represents only the OS file/crypto API boundary, not Huawei hardware.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {pathToFileURL} from 'node:url';
import {spawnSync} from 'node:child_process';
const [rawSource,jpegSource]=process.argv.slice(2);
const root=fs.mkdtempSync(path.join(os.tmpdir(),'ar-capture-vault-'));
const hash=x=>createHash('sha256').update(x).digest('hex');
const digest=p=>hash(fs.readFileSync(p));
try{
 const shim=`
 import fs from 'node:fs';import crypto from 'node:crypto';
 let fail=false,failPreset=false,crash=false;export function failNextReceipt(){fail=true;}export function crashNextReceipt(){crash=true;}export function failNextPreference(){failPreset=true;}
 export const fileIo={
  OpenMode:{READ_ONLY:0,CREATE:64,WRITE_ONLY:1,TRUNC:512},
  accessSync:fs.existsSync,mkdirSync:(p,r)=>fs.mkdirSync(p,{recursive:r??false}),
  statSync:p=>typeof p==='number'?fs.fstatSync(p):fs.statSync(p),lstatSync:fs.lstatSync,
  openSync:(p,m)=>({fd:fs.openSync(p,m)}),closeSync:f=>fs.closeSync(f.fd),
  read:async(fd,b)=>fs.readSync(fd,new Uint8Array(b),0,b.byteLength,null),
  writeSync:(fd,b)=>fs.writeSync(fd,new Uint8Array(b),0,b.byteLength,null),
  fsyncSync:fs.fsyncSync,unlinkSync:fs.unlinkSync,
  renameSync:(a,b)=>{if(crash&&b.endsWith('.receipt')){process.exit(77);}if(fail&&b.endsWith('.receipt')){fail=false;throw Error('receipt commit interrupted');}if(failPreset&&b.endsWith('.preference')){failPreset=false;throw Error('preference commit interrupted');}fs.renameSync(a,b);}
 };
 export const cryptoFramework={createMd:()=>{let h=crypto.createHash('sha256');return {
  update:async b=>h.update(b.data),digest:async()=>({data:h.digest()})};}};
 export const buffer=Buffer;export const util={generateRandomUUID:crypto.randomUUID,TextEncoder:class{encodeInto(s){return new TextEncoder().encode(s);}}};
 `;
 fs.writeFileSync(path.join(root,'shim.mjs'),shim);
 const preset=fs.readFileSync(new URL('./entry/src/main/ets/model/CameraDevelopPreset.ets',import.meta.url),'utf8')
   .replace("import { Recipe } from 'libentry.so';","");
 fs.writeFileSync(path.join(root,'preset.ts'),preset);
 const model=fs.readFileSync(new URL('./entry/src/main/ets/model/CaptureVault.ets',import.meta.url),'utf8')
   .replace("from '@kit.CoreFileKit'","from './shim.mjs'")
   .replace("from '@kit.CryptoArchitectureKit'","from './shim.mjs'")
   .replace("from '@kit.ArkTS'","from './shim.mjs'")
   .replace('CameraDevelopIntent, validCameraDevelop','validCameraDevelop').replace("from './CameraDevelopPreset'","from './preset.ts'");
 fs.writeFileSync(path.join(root,'vault.ts'),model);
 const {CaptureVault,captureFormat}=await import(pathToFileURL(path.join(root,'vault.ts')).href);
 const {failNextReceipt,failNextPreference}=await import(pathToFileURL(path.join(root,'shim.mjs')).href);
 const workspace=path.join(root,'library'),vault=new CaptureVault(workspace);
 const raw=fs.readFileSync(rawSource),jpeg=fs.readFileSync(jpegSource);
 const rawsha=hash(raw),jpegsha=hash(jpeg);
 const payload=buf=>buf.buffer.slice(buf.byteOffset,buf.byteOffset+buf.byteLength);
 const a=await vault.retainBytes(payload(raw),'native-source.dng');
 const b=await vault.retainBytes(payload(raw),'same-byte-independent.dng');
 const c=await vault.retainBytes(payload(jpeg),'provider-called-this.dng');
 assert.notEqual(a.id,b.id);
 assert.equal(a.sha256,rawsha);assert.equal(b.sha256,rawsha);
 assert(a.raw&&!a.recovered);assert(c.name.endsWith('.jpg')&&!c.raw);
 assert.equal(c.sha256,jpegsha);assert.equal(digest(vault.path(c.id)),jpegsha);
 assert.equal(captureFormat(Buffer.from('0000ftypheic0000'),'wrong.jpg').extension,'heic');
 const newInstance=new CaptureVault(workspace);
 assert.deepEqual(await newInstance.open(a.id),a);
 assert.deepEqual(await newInstance.open(b.id),b);
 assert.deepEqual(await newInstance.open(c.id),c);
 const file=vault.path(a.id),changed=Buffer.from(raw);changed[changed.length-1]^=1;
 fs.writeFileSync(file,changed);
 await assert.rejects(newInstance.open(a.id),/首次封存/);
 assert.equal(digest(vault.path(b.id)),rawsha);
 fs.writeFileSync(file,raw);
 assert.deepEqual(await newInstance.open(a.id),a);
 const receipt=path.join(workspace,'camera-originals','.receipts',a.id+'.receipt'),saved=fs.readFileSync(receipt);
 fs.appendFileSync(receipt,'x');
 await assert.rejects(newInstance.open(a.id),/校验|SHA/);
 assert.equal(digest(file),rawsha);fs.writeFileSync(receipt,saved);
 // Old captures and interruption before a receipt is written survive.
 const legacy=vault.path('legacy-camera.jpg');fs.writeFileSync(legacy,raw);
 const recovered=await newInstance.open('legacy-camera.jpg');
 assert(recovered.recovered&&recovered.raw&&recovered.name.endsWith('.tif'));
 assert.equal(recovered.sha256,rawsha);
 const pending='interrupted-camera.jpg';fs.writeFileSync(vault.path(pending),jpeg);
 failNextReceipt();await assert.rejects(vault.seal(pending,jpegsha,false),/interrupted/);
 assert.equal(digest(vault.path(pending)),jpegsha);
 const restored=await newInstance.open(pending);
 assert(restored.recovered&&!restored.raw&&restored.sha256===jpegsha);
 const mismatch='different-source.jpg';fs.writeFileSync(vault.path(mismatch),jpeg);
 await assert.rejects(vault.seal(mismatch,rawsha),/来源校验/);
 assert.equal(digest(vault.path(mismatch)),jpegsha);
 const link='linked.jpg';fs.symlinkSync(rawSource,vault.path(link));
 await assert.rejects(vault.open(link));
 assert.deepEqual(await newInstance.open(a.id),a);
 // Two actual camera presets, same source/different identities and a
 // mutation while the asynchronous source retention is already underway.
 const draft={version:1,film:'kodak_portra_400',filmEV:1.2,frame:{format:'120_645',fog:.8,leaks:.3}};
 const frozen=structuredClone(draft),pendingPreset=vault.retainBytes(payload(raw),'preset.dng',draft);
 draft.film='fujifilm_velvia_100';draft.filmEV=-.5;draft.frame.fog=3.2;
 const first=await pendingPreset;
 assert.deepEqual(first.develop,frozen);assert.equal(first.sha256,rawsha);
 const second=await vault.retainBytes(payload(jpeg),'preset.jpg',draft);
 assert.deepEqual(second.develop,draft);assert.equal(second.sha256,jpegsha);assert.notEqual(first.id,second.id);
 assert.deepEqual((await newInstance.open(first.id)).develop,frozen);
 assert.deepEqual((await newInstance.open(second.id)).develop,draft);
 await assert.rejects(vault.seal(first.id,rawsha,false,'preset.dng',draft),/其他拍摄预设/);
 await vault.saveDevelopPreference(draft);assert.deepEqual(await newInstance.loadDevelopPreference(),draft);
 failNextPreference();await assert.rejects(vault.saveDevelopPreference(frozen),/preference commit interrupted/);
 assert.deepEqual(await newInstance.loadDevelopPreference(),draft);
 const newPreference={version:1,film:'kodak_tri_x_400',filmEV:0};
 await vault.saveDevelopPreference(newPreference);
 assert.equal((await newInstance.loadDevelopPreference()).film,newPreference.film);
 assert.deepEqual((await newInstance.open(first.id)).develop,frozen);
 // A valid envelope with malformed optional creative metadata preserves
 // the actual sealed source but marks the creative recipe unresolved.
 const firstReceipt=path.join(workspace,'camera-originals','.receipts',first.id+'.receipt');
 const firstBytes=fs.readFileSync(firstReceipt),firstJSON=JSON.parse(firstBytes.subarray(65).toString());
 firstJSON.develop="invalid optional creative field";
 const badPayload=Buffer.from(JSON.stringify(firstJSON));
 fs.writeFileSync(firstReceipt,Buffer.concat([Buffer.from(hash(badPayload)+'\n'),badPayload]));
 const bad=await newInstance.open(first.id);assert.equal(bad.develop.version,0);assert.equal(bad.sha256,rawsha);
 fs.writeFileSync(firstReceipt,firstBytes);
 const invalid=await vault.retainBytes(payload(jpeg),'invalid.jpg',{version:1,film:'fake',filmEV:NaN});
 assert.equal(invalid.develop.version,0);assert.equal(invalid.sha256,jpegsha);
 const pref=path.join(workspace,'camera-originals','.receipts','camera-develop-v1.preference');
 fs.writeFileSync(pref,'invalid JSON');assert.equal((await newInstance.loadDevelopPreference()).version,0);
 // Actual retained native bytes and their expected hash were durably
 // recorded before publication. The simulated final-rename interruption
 // must restore the frozen preset, but never a changed same-size file.
 const priorNames=new Set(fs.readdirSync(path.join(workspace,'camera-originals')));
 failNextReceipt();await assert.rejects(vault.retainBytes(payload(raw),'interrupted.dng',frozen),/interrupted/);
 const added=fs.readdirSync(path.join(workspace,'camera-originals')).filter(id=>!priorNames.has(id));
 assert.equal(added.length,1);const lostID=added[0],lostPath=vault.path(lostID);
 const pendingPath=path.join(workspace,'camera-originals','.receipts',lostID+'.pending');
 assert(fs.existsSync(pendingPath));const pendingBytes=fs.readFileSync(pendingPath);
 fs.writeFileSync(lostPath,changed);
 await assert.rejects(newInstance.open(lostID),/来源校验/);
 assert.equal(digest(lostPath),hash(changed));assert.deepEqual(fs.readFileSync(pendingPath),pendingBytes);
 fs.writeFileSync(lostPath,raw);
 const recoveredExact=await newInstance.open(lostID);
 assert(recoveredExact.recovered);assert.equal(recoveredExact.recoveryEvidence,'delivered-sha');
 assert.equal(recoveredExact.sha256,rawsha);assert.deepEqual(recoveredExact.develop,frozen);assert(!fs.existsSync(pendingPath));
 // A system picker may outlive the original process. Its private target
 // has an intent, not a delivered source hash: label that limitation.
 const picker='system-picker-recovery.jpg';
 await vault.stageCameraIntent(picker,'system-capture.jpg',draft);
 fs.writeFileSync(vault.path(picker),jpeg);
 const recoveredPicker=await newInstance.open(picker);
 assert(recoveredPicker.recovered);assert.equal(recoveredPicker.recoveryEvidence,'picker-target');
 assert.equal(recoveredPicker.sha256,jpegsha);assert.deepEqual(recoveredPicker.develop,draft);
 // Cancel only our empty picker target, never a nonempty source.
 const unused='unused-picker.jpg';await vault.stageCameraIntent(unused,unused,draft);
 fs.writeFileSync(vault.path(unused),Buffer.alloc(0));await vault.discardEmptyIntent(unused);
 assert(!fs.existsSync(path.join(workspace,'camera-originals','.receipts',unused+'.pending')));
 const privateSource='pending-mismatch.jpg';
 await vault.stageCameraIntent(privateSource,privateSource,frozen,rawsha,raw.length);
 fs.writeFileSync(vault.path(privateSource),jpeg);
 await assert.rejects(newInstance.open(privateSource),/长度不匹配/);
 const corrupt='bad-pending.jpg';await vault.stageCameraIntent(corrupt,corrupt,draft);
 fs.writeFileSync(vault.path(corrupt),jpeg);
 const corruptPath=path.join(workspace,'camera-originals','.receipts',corrupt+'.pending');
 fs.appendFileSync(corruptPath,'x');
 await assert.rejects(newInstance.open(corrupt),/SHA 校验失败/);
 assert.equal(digest(vault.path(corrupt)),jpegsha);
 await assert.rejects(vault.stageCameraIntent(privateSource,privateSource,draft,jpegsha,jpeg.length),/冲突/);
 assert.equal(digest(vault.path(first.id)),rawsha);assert.equal(digest(vault.path(second.id)),jpegsha);
 // Independent *actual* host process exits precisely on terminal
 // publication. The next process (this test's own vault instance) cannot
 // access any prior in-memory settings and reopens only durable bytes.
 const crashRoot=path.join(root,'real-process-crash');
 const child=path.join(root,'crash-child.mjs');
 fs.writeFileSync(child,`
 import fs from 'node:fs';
 import {CaptureVault} from './vault.ts';import {crashNextReceipt} from './shim.mjs';
 const raw=fs.readFileSync(process.argv[2]);
 const vault=new CaptureVault(process.argv[3]);crashNextReceipt();
 await vault.retainBytes(raw.buffer.slice(raw.byteOffset,raw.byteOffset+raw.byteLength),'interrupted-real.dng',
   {version:1,film:'kodak_portra_400',filmEV:1.2,frame:{format:'120_645',fog:.8,leaks:.3}});
 process.exit(9);
 `);
 const crash=spawnSync(process.execPath,[child,rawSource,crashRoot],{encoding:'utf8'});
 assert.equal(crash.status,77,crash.stderr);
 const crashVault=new CaptureVault(crashRoot);
 const crashIDs=fs.readdirSync(path.join(crashRoot,'camera-originals')).filter(id=>!id.startsWith('.'));
 assert.equal(crashIDs.length,1);
 const recoveredProcess=await crashVault.open(crashIDs[0]);
 assert.equal(recoveredProcess.recoveryEvidence,'delivered-sha');assert.deepEqual(recoveredProcess.develop,frozen);
 assert.equal(digest(crashVault.path(crashIDs[0])),rawsha);
 console.log('PASS real separate host process exit(77) at final receipt rename and fresh-process source+creative recovery');
 console.log('PASS delivered SHA/length pending recovery, system-target-only recovery marked separately, same-size mutation, corrupt/conflicting pending, wrong size, empty cancelled picker cleanup, previous originals intact');
 assert.equal(digest(rawSource),rawsha);assert.equal(digest(jpegSource),jpegsha);
 console.log('PASS frozen exact creative presets, changed draft during IO, per-shot identity conflict, invalid optional creative recovery, independent atomic preference with interrupted rename; old receipts unaffected');
 console.log('PASS genuine '+raw.length+'B DNG and '+jpeg.length+'B JPEG; distinct identities, exact original bytes, source mutation rejection, receipt corruption rejection, interrupted seal recovery, verified format labels, old unsealed source recovery, no source modification');
}finally{fs.rmSync(root,{recursive:true,force:true});}
