// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict';
import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import{pathToFileURL}from'node:url';
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ar-camera-policy-'));
try {
 const src=new URL('./entry/src/main/ets/model/NativeCapturePolicy.ets',import.meta.url);
 const file=path.join(dir,'policy.ts');fs.copyFileSync(src,file);
 const {selectPhotoProfile,selectPreviewProfile,nativeCapturePlan,fitSurface,exposureRange,exposureRequest,exposureLabel,zoomRange,zoomRequest,zoomMatches,zoomLabel,nativeCaptureAutoOpen,supportsPublicCameraApi}=await import(pathToFileURL(file).href);
 const p=(format,width,height)=>({format,width,height});
 const photo=[p(2000,4000,3000),p(2000,8000,6000),p(4,4000,3000),p(4,8192,6144),p(4,10000,10000),p(5,8000,6000),p(4,0,6000)];
 const preview=[p(1003,1920,1080),p(1003,1600,1200),p(1003,4000,3000),p(2002,1600,1200)];
 assert.equal(selectPhotoProfile(photo,2000,false),0);assert.equal(selectPhotoProfile(photo,2000,true),1);
 assert.equal(selectPhotoProfile(photo,4,false),2);assert.equal(selectPhotoProfile(photo,4,true),3);
 assert.equal(selectPhotoProfile(photo,5,true),-1);assert.equal(selectPhotoProfile(photo.filter(x=>x.format===2000),4,true),-1);
 assert.equal(selectPhotoProfile([photo[3]],4,false),0);assert.equal(selectPhotoProfile([photo[4]],4,true),-1);
 assert.equal(selectPhotoProfile([p(4,1.1,2)],4,false),-1);
 assert.equal(selectPreviewProfile(preview,photo[3]),1);assert.equal(selectPreviewProfile([preview[2]],photo[2]),-1);
 assert.equal(selectPreviewProfile([preview[3]],photo[2]),-1);
 assert.deepEqual(nativeCapturePlan(photo,preview,4,true),{photoIndex:3,previewIndex:1});
 assert.deepEqual(nativeCapturePlan([],preview,4,true),{photoIndex:-1,previewIndex:-1});
 assert.deepEqual(fitSurface(400,800,1600,1200,90),{width:400,height:533});
 assert.deepEqual(fitSurface(1000,600,1600,1200,0),{width:800,height:600});
 assert.deepEqual(fitSurface(1000,600,1600,1200,270),{width:450,height:600});
 assert.deepEqual(fitSurface(0,600,1600,1200,0),{width:1,height:1});
 for(const api of [12,13,20,22,23,24,25]){
   assert.equal(supportsPublicCameraApi(api,23),api>=23);
   assert.equal(supportsPublicCameraApi(api,24),api>=24);
 }
 for(const api of [26,27]){
   assert.equal(supportsPublicCameraApi(api,23,()=>true),true);
   assert.equal(supportsPublicCameraApi(api,24,()=>false),false);
   assert.equal(supportsPublicCameraApi(api,24,()=>{throw Error('absent')}),false);
   assert.equal(supportsPublicCameraApi(api,24),false);
 }
 for(const api of [NaN,0,-1,23.5])assert.equal(supportsPublicCameraApi(api,23,()=>true),false);
 assert.equal(supportsPublicCameraApi(26,26,()=>true),false);
 console.log('PASS 27 explicit base API version/optional method cases, no inferred DNG or blocked ordinary fallback.');
 const range=exposureRange([-2,2],0.5);assert.deepEqual(range,{minimum:-2,maximum:2,actual:0.5});
 assert.equal(exposureRange([],0),undefined);assert.equal(exposureRange([2,-2],0),undefined);assert.equal(exposureRange([-2,2],3),undefined);assert.equal(exposureRange([-2,2],NaN),undefined);
 assert.equal(exposureRequest(range,5),2);assert.equal(exposureRequest(range,-5),-2);assert.equal(exposureRequest(range,NaN),undefined);assert.equal(exposureLabel(-0.001),'+0.0 EV');
 const zoom=zoomRange([.6,5],1);assert.deepEqual(zoom,{minimum:.6,maximum:5,actual:1});
 assert.equal(zoomRange(undefined,1),undefined);assert.equal(zoomRange([0,5],1),undefined);
 assert.equal(zoomRange([1,1],1),undefined);assert.equal(zoomRange([.6,5],6),undefined);
 assert.equal(zoomRange([.6,5],NaN),undefined);assert.equal(zoomRequest(zoom,2.345),2.35);
 assert.equal(zoomRequest(zoom,9),5);assert.equal(zoomRequest(zoom,.1),.6);
 assert.equal(zoomRequest(zoom,NaN),undefined);assert.equal(zoomRequest(zoom,-1),undefined);
 assert(zoomMatches(2.004,2));assert(!zoomMatches(1.98,2));assert.equal(zoomLabel(1.25),'1.25×');
 for(const requested of [4,2000,5])for(const raw of [true,false])for(const container of ['raw-container','jpeg','unknown-container','heif',undefined]){
   const expected=(requested===4&&raw&&container==='raw-container')||(requested===2000&&!raw&&container==='jpeg');
   assert.equal(nativeCaptureAutoOpen(requested,raw,container),expected);
 }
 console.log('PASS 30 format-identity cases (wrong actual callback never auto-opens); 40 existing policy assertions: actual enumerated format and pixel ceiling, no automatic RAW fallthrough/XDRAW, preview allocation cap, rotation-aware aspect fit. Synthetic capability fixtures only.');
} finally {fs.rmSync(dir,{recursive:true,force:true});}
