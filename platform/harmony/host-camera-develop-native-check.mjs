// SPDX-License-Identifier: GPL-3.0-or-later
// True shared C++ N-API/LibRaw host image route with clean frozen presets.
// No ArkUI or physical camera claims. The supplied addon must be compiled
// from the repository's actual native_bridge.cpp and portable engine.
import assert from 'node:assert/strict';
import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import{pathToFileURL}from'node:url';
import{createRequire}from'node:module';import{createHash}from'node:crypto';
const [addon,assets,...rawFiles]=process.argv.slice(2);
assert(addon&&assets&&rawFiles.length);
const ar=createRequire(import.meta.url)(path.resolve(addon));ar.configure(path.resolve(assets));
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ar-camera-develop-native-'));
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
const sig=a=>hash(Buffer.from(a));
try{
 const source=fs.readFileSync(new URL('./entry/src/main/ets/model/CameraDevelopPreset.ets',import.meta.url),'utf8').replace("import { Recipe } from 'libentry.so';","");
 const file=path.join(dir,'preset.ts');fs.writeFileSync(file,source);const p=await import(pathToFileURL(file).href);
 const clean=p.standardDevelopRecipe();
 const actual=p.cameraDevelopRecipe({version:1,film:'kodak_portra_400',filmEV:1.2,frame:{format:'120_645',fog:.8,leaks:.3}},'kodak_portra_400',false);
 const explicit={...clean,film:'kodak_portra_400',outputRoute:1,filmEV:1.2,frameFormat:'120_645',frameFog:.8,frameLeaks:.3};
 for(const raw of rawFiles){
   const src=path.resolve(raw),original=hash(fs.readFileSync(src));
   const r=await ar.renderRaw(src,dir,true,300000,1400*1024*1024,actual,true,false);
   const expected=await ar.renderRaw(src,dir,true,300000,1400*1024*1024,explicit,true,false);
   assert.equal(r.processedBits,16);assert.equal(r.width,expected.width);assert.equal(r.height,expected.height);
   assert.equal(sig(r.rgba),sig(expected.rgba));assert.equal(sig(r.reference),sig(expected.reference));
   const old=p.cameraDevelopRecipe(p.defaultCameraDevelop(),'fujifilm_velvia_100',true);
   const baseline=await ar.renderRaw(src,dir,true,300000,1400*1024*1024,clean,true,false);
   const legacy=await ar.renderRaw(src,dir,true,300000,1400*1024*1024,old,true,false);
   assert.equal(sig(baseline.rgba),sig(legacy.rgba));assert.notEqual(sig(r.rgba),sig(baseline.rgba));
   assert.equal(Math.sign(r.width-r.height),Math.sign(baseline.width-baseline.height));
   assert.equal(sig(r.reference),sig(baseline.reference));assert.equal(hash(fs.readFileSync(src)),original);
   console.log(src,'actual 16-bit RAW',baseline.width+'x'+baseline.height,'-> framed',r.width+'x'+r.height,'source SHA',original,'real output',sig(r.rgba));
   ar.releasePreview();
 }
}catch(error){throw error;}finally{try{ar.releasePreview();}catch{}fs.rmSync(dir,{recursive:true,force:true});}
