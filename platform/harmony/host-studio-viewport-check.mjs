// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict';
import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import{pathToFileURL}from'node:url';
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ar-studio-viewport-'));
try {
 const file=path.join(dir,'policy.ts');fs.copyFileSync(new URL('./entry/src/main/ets/model/StudioViewportPolicy.ets',import.meta.url),file);
 const {studioViewport}=await import(pathToFileURL(file).href);
 const phone=studioViewport(390,844);assert(!phone.wide&&!phone.compactLandscape&&!phone.cameraSide);
 const landscape=studioViewport(844,390);assert(landscape.compactLandscape&&!landscape.wide&&landscape.cameraSide);
 assert(landscape.panelWidth<=320);assert(844-36-60-landscape.panelWidth>=116);
 const half=studioViewport(375,820);assert(!half.wide&&!half.compactLandscape);
 assert(studioViewport(840,1100).wide);assert(!studioViewport(840,1100).threeColumn);
 assert(studioViewport(1376,1032).threeColumn);assert(studioViewport(1376,1032).cameraSide);
 assert(!studioViewport(1100,380).threeColumn);assert(studioViewport(1100,380).compactLandscape);
 assert(!studioViewport(760,500).wide);assert(studioViewport(761,500).wide);
 assert(!studioViewport(1040,500).threeColumn);assert(studioViewport(1041,500).threeColumn);
 assert(studioViewport(390,360,true).panelHeight>=116);
 let count=0;
 for(const w of [280,320,375,390,520,579,580,600,760,761,844,1040,1041,1376,1600]){
  for(const h of [220,320,360,439,440,441,480,481,700,844,1032])for(const search of [false,true]){
   const p=studioViewport(w,h,search);count++;
   assert(Number.isFinite(p.panelHeight)&&p.panelHeight>=116);
   assert(p.cameraPanelHeight>=136&&p.cameraPanelHeight<=330);
   assert(!p.threeColumn||p.wide);
   if(p.compactLandscape){assert(w-36-60-p.panelWidth>=116);assert(!p.wide&&!p.threeColumn);}
   if(p.cameraSide)assert(w-34-p.cameraPanelWidth>=116);
  }
 }
 assert.deepEqual(studioViewport(NaN,0),studioViewport(390,800));
 console.log('PASS',count,'measured-viewport policy cases + phone/tablet/width boundary assertions; actual ArkUI rendering/device remains untested');
}finally{fs.rmSync(dir,{recursive:true,force:true});}
