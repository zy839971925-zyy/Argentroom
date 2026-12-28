// SPDX-License-Identifier: GPL-3.0-or-later
// Actual pure ArkTS implementation executed by Node; no ArkUI/hardware claim.
import assert from 'node:assert/strict';
import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import{pathToFileURL}from'node:url';
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ar-camera-develop-'));
try{
 const source=fs.readFileSync(new URL('./entry/src/main/ets/model/CameraDevelopPreset.ets',import.meta.url),'utf8').replace("import { Recipe } from 'libentry.so';","");
 const file=path.join(dir,'preset.ts');fs.writeFileSync(file,source);
 const p=await import(pathToFileURL(file).href);
 const catalog=JSON.parse(fs.readFileSync(new URL('../../engine/spektra-core/src/main/assets/spektra/catalog.json',import.meta.url)));
 const films=Object.entries(catalog.stocks).filter(([,stock])=>stock.kind==='film');assert.equal(films.length,125);
 let count=0;
 for(const [film,stock] of films)for(const format of ['',...p.cameraFrameFormats])for(const ev of [-4,-1.2,0,1.2,4]){
   const draft={version:1,film,filmEV:ev,frame:format?{format,fog:.8,leaks:.3}:undefined};
   const frozen=p.snapshotCameraDevelop(draft);assert(p.validCameraDevelop(frozen));assert(p.sameCameraDevelop(frozen,JSON.parse(JSON.stringify(frozen))));
   draft.filmEV=ev===4?0:4;if(draft.frame)draft.frame.fog=4;
   assert.equal(frozen.filmEV,ev);if(format)assert.equal(frozen.frame.fog,.8);
   const recipe=p.cameraDevelopRecipe(frozen,film,stock.group==='color_reversal');
   assert.equal(recipe.film,film);assert.equal(recipe.filmEV,ev);assert.equal(recipe.frameFormat,format);
   if(film!=='fujifilm_velvia_100')assert.equal(recipe.outputRoute,stock.group==='color_reversal'?2:1);
   else assert.equal(recipe.outputRoute,undefined);
   assert.equal(recipe.paperID,'');assert.equal(recipe.paperEV,0);assert.equal(recipe.cropActive,false);assert.equal(recipe.rawWhiteBalance,0);
   assert.equal(recipe.manualRotation,undefined);assert.equal(recipe.toneCurve,undefined);assert.equal(recipe.gradeSaturation,undefined);
   assert.equal(p.cameraDevelopRecipe(frozen,'other_film',false),undefined);count++;
 }
 const invalid=[{version:2,film:'valid',filmEV:0},null,"bad",{}, {version:1,film:'../private',filmEV:0},
   {version:1,film:'a'.repeat(97),filmEV:0},{version:1,film:'valid',filmEV:NaN},{version:1,film:'valid',filmEV:4.01},
   {version:1,film:'valid',filmEV:0,frame:null},{version:1,film:'valid',filmEV:0,frame:'bad'},
   {version:1,film:'valid',filmEV:0,frame:{format:'invalid',fog:0,leaks:0}},
   {version:1,film:'valid',filmEV:0,frame:{format:'135',fog:-.1,leaks:0}},
   {version:1,film:'valid',filmEV:0,frame:{format:'135',fog:0,leaks:Infinity}}];
 for(const value of invalid){assert(!p.validCameraDevelop(value));assert.equal(p.snapshotCameraDevelop(value).version,0);assert.equal(p.cameraDevelopRecipe(value,'valid',false),undefined);}
 assert.equal(p.snapshotCameraDevelop(undefined),undefined);assert.equal(p.cameraDevelopExposure(-.001),'+0.0 EV');
 assert.deepEqual(p.cameraDevelopRecipe(p.defaultCameraDevelop(),'fujifilm_velvia_100',true),p.standardDevelopRecipe());
 console.log('PASS '+count+' actual catalog/film-edge/EV snapshots + '+invalid.length+' invalid shapes, old absent intent, clean source-specific fields and matching native route');
}finally{fs.rmSync(dir,{recursive:true,force:true});}
