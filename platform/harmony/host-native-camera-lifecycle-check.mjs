// SPDX-License-Identifier: GPL-3.0-or-later
// Exercises the production ArkTS session controller with a fake hardware
// boundary. Tests only lifecycle and exact byte delivery, not physical camera.
import assert from 'node:assert/strict';import fs from 'node:fs';import os from 'node:os';import path from 'node:path';
import {pathToFileURL} from 'node:url';import {createHash} from 'node:crypto';
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'ar-camera-lifecycle-'));
try{
 const policy=new URL('./entry/src/main/ets/model/NativeCapturePolicy.ets',import.meta.url);
 fs.copyFileSync(policy,path.join(dir,'policy.ts'));
 const preset=fs.readFileSync(new URL('./entry/src/main/ets/model/CameraDevelopPreset.ets',import.meta.url),'utf8').replace("import { Recipe } from 'libentry.so';","");
 fs.writeFileSync(path.join(dir,'preset.ts'),preset);
 const shim=`
 export const events=[];export const outputs=[];export const apiQueries=[];
 export const config={failOutput:false,failCapture:false,failRotate:false,failExposure:false,badExposure:false,unsupportedExposure:false,unsupportedZoom:false,failZoom:false,neverZoom:false,invalidZoomRead:false,api:26,allowExtensions:true,failApi:false,failAvailability:false,failLensMetadata:false};
 export const deviceInfo={
   get sdkApiVersion(){if(config.failApi)throw Error('no device metadata');return config.api;},
   apiAvailable(v){if(config.failAvailability)throw Error('unavailable check');return config.allowExtensions&&config.api>=v;}
 };
 export const rear={cameraId:'rear',cameraPosition:1,cameraType:0,connectionType:0,isLogicalCamera:true,get lensEquivalentFocalLength(){if(config.failLensMetadata)throw Error('optional field unavailable');return [23];}};
 export const tele={cameraId:'tele',cameraPosition:1,cameraType:3,connectionType:0,lensEquivalentFocalLength:[75]};
 export const remote={cameraId:'remote',cameraPosition:1,cameraType:0,connectionType:2};
 const profile=(format,width,height)=>({format,size:{width,height}});
 const cameraManager={
  getSupportedCameras(){return [rear,remote];},getCameraDevices(p,t,c){apiQueries.push('extra');return p===1?[rear,tele]:[];},getSupportedSceneModes(){return [1];},
  getSupportedFullOutputCapability(d){apiQueries.push('full');return {previewProfiles:[profile(1003,1600,1200)],photoProfiles:d.cameraId==='rear'?[profile(4,4000,3000),profile(2000,4000,3000)]:[profile(2000,3000,2000)]};},
  getSupportedOutputCapability(d){apiQueries.push('legacy');return {previewProfiles:[profile(1003,1600,1200)],photoProfiles:[profile(2000,4000,3000)]};},
  createCameraInput(d){return {open:async()=>{events.push('open:'+d.cameraId);},close:async()=>{events.push('input.close');}};},
  createPreviewOutput(p,s){return {getPreviewRotation(){return 90;},setPreviewRotation(r,l){events.push('rotation:'+r+':'+l);},release:async()=>{events.push('preview.release');}};},
  createPhotoOutput(p){let listener;const out={profile:p,on:(e,f)=>{listener=f;events.push('listener.on');},off:(e,f)=>{if(listener===f)listener=undefined;events.push('listener.off');},
    emit:(err,photo)=>listener?.(err,photo),getPhotoRotation(){if(config.failRotate)throw Error('rotation unavailable');return 270;},
    async capture(s){events.push('shutter:'+s.rotation);if(config.failCapture)throw Error('shutter unavailable');},release:async()=>{events.push('photo.release');}};outputs.push(out);return out;},
  createSession(){let ev=0,z=1,target=1,remaining=0;return {beginConfig(){events.push('begin');},canAddInput(){return true;},addInput(){events.push('add.input');},canAddOutput(o){return !config.failOutput||!o.profile;},addOutput(){events.push('add.output');},
   commitConfig:async()=>{events.push('commit');},isFocusModeSupported(){return true;},setFocusMode(){events.push('af');},isExposureModeSupported(){return !config.unsupportedExposure;},setExposureMode(){events.push('ae');},getExposureBiasRange(){return config.badExposure?[0]:[-2,2];},getExposureValue(){return ev;},setExposureBias(n){if(config.failExposure)throw Error('EV unsupported');ev=Math.round(n*2)/2;events.push('ev:'+ev);},
   getZoomRatioRange(){return config.unsupportedZoom?[]:[.6,5];},
   getZoomRatio(){if(config.invalidZoomRead)return NaN;if(remaining>0&&!config.neverZoom){remaining--;if(remaining===0)z=target;}return z;},
   setZoomRatio(n){if(config.failZoom)throw Error('zoom rejected');target=Math.round(n*100)/100;remaining=2;events.push('zoom:'+target);},
   start:async()=>{events.push('start');},stop:async()=>{events.push('stop');},release:async()=>{events.push('session.release');}};}
 };
 export const camera={getCameraManager:()=>cameraManager,CameraPosition:{CAMERA_POSITION_BACK:1,CAMERA_POSITION_FRONT:2,CAMERA_POSITION_FOLD_INNER:3},CameraType:{CAMERA_TYPE_DEFAULT:0,CAMERA_TYPE_WIDE_ANGLE:1,CAMERA_TYPE_ULTRA_WIDE:2,CAMERA_TYPE_TELEPHOTO:3,CAMERA_TYPE_TRUE_DEPTH:4},ConnectionType:{CAMERA_CONNECTION_BUILT_IN:0},SceneMode:{NORMAL_PHOTO:1},FocusMode:{FOCUS_MODE_CONTINUOUS_AUTO:1},ExposureMode:{EXPOSURE_MODE_CONTINUOUS_AUTO:2},QualityLevel:{QUALITY_LEVEL_HIGH:0}};
 export const image={ComponentType:{JPEG:4}};
 `;
 fs.writeFileSync(path.join(dir,'shim.mjs'),shim);
 const src=fs.readFileSync(new URL('./entry/src/main/ets/model/NativeCamera.ets',import.meta.url),'utf8')
 .replace("from '@kit.CameraKit'","from './shim.mjs'").replace("from '@kit.ImageKit'","from './shim.mjs'")
 .replace(/import \{ common \} from '@kit.AbilityKit';\n/,'').replace(/import \{ BusinessError, deviceInfo \} from '@kit.BasicServicesKit';\n/,"import {deviceInfo} from './shim.mjs';\n")
 .replace(/import \{ Document \} from '.\/NativeStudio';\n/,'')
 .replace('CameraDevelopIntent, snapshotCameraDevelop','snapshotCameraDevelop').replace("from './CameraDevelopPreset'","from './preset.ts'")
 .replace('NativeProfile, NativeExposure, NativeZoom, NativeZoomUpdate, nativeCapturePlan','nativeCapturePlan').replace("from './NativeCapturePolicy'","from './policy.ts'");
 fs.writeFileSync(path.join(dir,'camera.ts'),src);
 const {NativeCamera}=await import(pathToFileURL(path.join(dir,'camera.ts')).href);
 const {events,outputs,config,apiQueries}=await import(pathToFileURL(path.join(dir,'shim.mjs')).href);
 const delay=()=>new Promise(resolve=>setImmediate(resolve));
 const received=[];let hold=false,complete;
 const raw=Uint8Array.of(73,73,42,0,7,8,9);
 const digest=bytes=>createHash('sha256').update(bytes).digest('hex');
 // Run the actual NativeCamera discovery path on representative lower
 // API levels. Unsupported extension checks are never prerequisites for
 // ordinary JPEG preparation/callback; explicit unavailable DNG is rejected.
 const compatReceived=[];
 const compat=new NativeCamera({},async(data,name,develop)=>{
   const bytes=new Uint8Array(data);compatReceived.push(digest(bytes));
   return {path:'compat-private',name,sha256:digest(bytes),raw:bytes[0]===73,retainedCapture:true};
 });
 for(const api of [12,20,22]){
   config.api=api;apiQueries.length=0;
   const supported=compat.discover();
   assert.equal(supported.length,1);assert(supported[0].hasJPEG&&!supported[0].hasDNG);
   assert(!supported[0].label.includes('mm'));assert.deepEqual(apiQueries,['legacy']);
 }
 config.api=23;apiQueries.length=0;
 const api23=compat.discover();assert.equal(api23.length,2);assert(api23.every(x=>x.hasJPEG&&!x.hasDNG));
 assert(apiQueries.includes('full')&&apiQueries.includes('extra'));
 config.api=24;apiQueries.length=0;
 const api24=compat.discover();assert.equal(api24.length,2);assert(api24[0].hasDNG);
 assert(api24[1].label.includes('75mm'));
 config.failLensMetadata=true;
 const noFocal=compat.discover();assert.equal(noFocal.length,2);assert(noFocal[0].hasJPEG);
 assert(!noFocal[0].label.includes('mm'));config.failLensMetadata=false;
 for(const failure of ['allowExtensions','failAvailability','failApi']){
   config.api=26;apiQueries.length=0;config[failure]=failure!=='allowExtensions';
   const supported=compat.discover();assert.equal(supported.length,1);
   assert(supported[0].hasJPEG&&!supported[0].hasDNG);assert.deepEqual(apiQueries,['legacy']);
   config[failure]=failure==='allowExtensions';
 }
 config.api=12;
 const base=compat.discover()[0];await assert.rejects(compat.configure(base,4,true,'surface'),/未开放 CameraKit DNG/);
 await compat.configure(base,2000,false,'surface');
 const compatShot=compat.capture();await delay();const compatJpeg=Uint8Array.of(255,216,255,8);let compatRelease=0;
 outputs.at(-1).emit(null,{main:{getComponent:async()=>({byteBuffer:compatJpeg.buffer})},release:async()=>compatRelease++});
 const compatDoc=await compatShot;assert(!compatDoc.raw);assert.equal(compatDoc.sha256,digest(compatJpeg));
 assert.deepEqual(compatReceived,[digest(compatJpeg)]);assert.equal(compatRelease,1);await compat.close();
 console.log('PASS actual controller lower-API discovery and ordinary JPEG callback, explicit unsupported RAW rejects; 23/24 capability separation and 26 failed availability safely use legacy. This is simulated CameraKit, not device validation.');
 config.api=26;apiQueries.length=0;events.length=0;outputs.length=0;

 const service=new NativeCamera({},async(data,name,develop)=>{const bytes=new Uint8Array(data);received.push({sha:digest(bytes),name,develop});if(hold)await new Promise(resolve=>{complete=resolve;});return {path:'private',name,sha256:digest(bytes),raw:bytes[0]===73,retainedCapture:true};});
 const lenses=service.discover();assert.equal(lenses.length,2);assert.equal(lenses[0].device.cameraId,'rear');assert(lenses[0].hasDNG&&!lenses[1].hasDNG);assert(lenses[0].label.includes('23mm'));
 const create=()=>{let released=0;return{main:{getComponent:async()=>({byteBuffer:raw.buffer})},release:async()=>{released++;},get count(){return released;}};};
 const c=await service.configure(lenses[0],4,true,'surface');assert.equal(c.width,4000);assert.equal(c.height,3000);assert.equal(c.rotation,90);assert.deepEqual(c.exposure,{minimum:-2,maximum:2,actual:0});assert.equal(c.zoom,undefined);await assert.rejects(service.setZoom(2,c.generation),/未公开/);
 assert.equal(service.setExposure(1.2,c.generation).actual,1);const evCalls=events.filter(x=>x.startsWith('ev:')).length;assert.equal(service.setExposure(1.2,c.generation).actual,1);assert.equal(events.filter(x=>x.startsWith('ev:')).length,evCalls);assert.equal(service.setExposure(-9,c.generation).actual,-2);assert.throws(()=>service.setExposure(NaN,c.generation),/无效/);
 config.failExposure=true;assert.throws(()=>service.setExposure(0,c.generation),/未确认/);config.failExposure=false;assert.equal(service.setExposure(0,c.generation).actual,0);
 assert(events.indexOf('commit')<events.indexOf('rotation:90:false')&&events.indexOf('rotation:90:false')<events.indexOf('start'));
 const idle=create();outputs.at(-1).emit(null,idle);await delay();assert.equal(idle.count,1);assert.equal(received.length,0);
 hold=true;const draft={version:1,film:'kodak_portra_400',filmEV:1.2,frame:{format:'135',fog:.4,leaks:.8}};const frozen=structuredClone(draft);const shot=service.capture(draft);draft.filmEV=-3;draft.frame.leaks=4;await delay();assert.throws(()=>service.setExposure(1,c.generation),/会话已改变/);const a=create(),duplicate=create();outputs.at(-1).emit(null,a);outputs.at(-1).emit(null,duplicate);
 await delay();assert.equal(received.length,1);assert.equal(received[0].sha,digest(raw));assert.deepEqual(received[0].develop,frozen);assert.equal(duplicate.count,1);assert.equal(a.count,0);
 const closing=service.close();await delay();assert(!events.includes('stop'));complete();const doc=await shot;await closing;assert.equal(doc.sha256,digest(raw));assert.equal(a.count,1);assert(events.includes('session.release'));
 assert.equal(events.filter(x=>x.startsWith('shutter:')).length,1);await assert.rejects(service.capture(),/尚未就绪/);
 // A requested DNG returning JPEG is preserved as the actual bytes by the
 // vault, not forcibly transformed here. The source's header determines route.
 hold=false;const second=await service.configure(lenses[0],4,false,'surface');assert.notEqual(second.generation,c.generation);assert.throws(()=>service.setExposure(1,c.generation),/会话已改变/);const p=service.capture();await delay();
 const jpeg=Uint8Array.of(255,216,255,9);let actual=0;outputs.at(-1).emit(null,{main:{getComponent:async()=>({byteBuffer:jpeg.buffer})},release:async()=>actual++});
 const j=await p;assert(!j.raw);assert.equal(j.sha256,digest(jpeg));assert.equal(actual,1);await assert.rejects(service.capture(),/尚未就绪/);await service.close();
 // JPEG session-only native zoom, delayed provider readback and true shutter arbitration.
 const zoomed=await service.configure(lenses[1],2000,false,'surface');assert.deepEqual(zoomed.zoom,{minimum:.6,maximum:5,actual:1});
 const moving=service.setZoom(2.345,zoomed.generation);await delay();
 assert(events.includes('zoom:2.35'));await assert.rejects(service.capture(),/尚未就绪/);
 await assert.rejects(service.setZoom(3,zoomed.generation),/会话已改变/);
 assert.throws(()=>service.setExposure(1,zoomed.generation),/会话已改变/);
 const confirmed=await moving;assert(confirmed.confirmed);assert.equal(confirmed.range.actual,2.35);
 const zoomCalls=events.filter(x=>x.startsWith('zoom:')).length;
 assert.equal((await service.setZoom(2.35,zoomed.generation)).range.actual,2.35);
 assert.equal(events.filter(x=>x.startsWith('zoom:')).length,zoomCalls);
 await assert.rejects(service.setZoom(NaN,zoomed.generation),/无效/);
 config.failZoom=true;await assert.rejects(service.setZoom(3,zoomed.generation),/zoom rejected/);config.failZoom=false;
 config.neverZoom=true;const unconfirmed=await service.setZoom(4,zoomed.generation);
 assert(!unconfirmed.confirmed);assert.equal(unconfirmed.range.actual,2.35);config.neverZoom=false;
 const staleZoom=service.setZoom(3,zoomed.generation);await delay();const zoomClose=service.close(false);
 await assert.rejects(staleZoom,/会话已改变/);await zoomClose;
 const freshZoom=await service.configure(lenses[1],2000,false,'surface');assert.equal(freshZoom.zoom?.actual,1);
 await assert.rejects(service.setZoom(2,zoomed.generation),/会话已改变/);
 const lostRead=service.setZoom(2,freshZoom.generation);await delay();config.invalidZoomRead=true;
 await assert.rejects(lostRead,/未获得系统变焦回读/);config.invalidZoomRead=false;
 // After a valid confirmed setting, actual callback JPEG bytes still take
 // the exact same ownership path; no DNG alias or crop is fabricated.
 const acknowledged=await service.setZoom(2,freshZoom.generation);assert(acknowledged.confirmed);
 const jpegZoomed=service.capture();await delay();let zoomRelease=0;
 outputs.at(-1).emit(null,{main:{getComponent:async()=>({byteBuffer:jpeg.buffer})},release:async()=>zoomRelease++});
 const zoomDoc=await jpegZoomed;assert(!zoomDoc.raw);assert.equal(zoomDoc.sha256,digest(jpeg));assert.equal(zoomRelease,1);
 await service.close();
 config.unsupportedZoom=true;const noZoom=await service.configure(lenses[1],2000,false,'surface');assert.equal(noZoom.zoom,undefined);
 await assert.rejects(service.setZoom(2,noZoom.generation),/未公开/);await service.close();config.unsupportedZoom=false;
 config.invalidZoomRead=true;const unknownZoom=await service.configure(lenses[1],2000,false,'surface');
 assert.equal(unknownZoom.zoom,undefined);await service.close();config.invalidZoomRead=false;
 config.badExposure=true;const none=await service.configure(lenses[1],2000,false,'surface');assert.equal(none.exposure,undefined);assert.throws(()=>service.setExposure(1,none.generation),/未公开/);await service.close();config.badExposure=false;
 config.unsupportedExposure=true;const unsupported=await service.configure(lenses[1],2000,false,'surface');assert.equal(unsupported.exposure,undefined);await service.close();config.unsupportedExposure=false;
 config.failOutput=true;await assert.rejects(service.configure(lenses[0],4,true,'surface'),/不支持所选格式/);config.failOutput=false;
 await service.configure(lenses[1],2000,false,'surface');config.failCapture=true;await assert.rejects(service.capture(),/快门请求失败/);config.failCapture=false;await service.close();
 await service.configure(lenses[1],2000,false,'surface');config.failRotate=true;await assert.rejects(service.capture(),/rotation unavailable/);config.failRotate=false;await service.close();
 // Simulate close during pending configuration. Both futures settle and no
 // stale native camera can start after the queued close.
 const pending=service.configure(lenses[0],4,true,'surface');const close=service.close();await assert.rejects(pending,/已关闭/);await close;
 // Force a background departure before a provider callback. Close promptly;
 // no second shutter may be issued and no nonexistent source may be invented.
 await service.configure(lenses[0],4,true,'surface');const bg=service.capture();await delay();
 const departed=service.close(false);await assert.rejects(bg,/相机已关闭/);await departed;
 assert.equal(received.length,3);
 // A genuine late file after a timeout and before close is still preserved,
 // yet a second request cannot confuse the original shutter identity.
 const realTimer=global.setTimeout;global.setTimeout=(f,n,...args)=>realTimer(f,n===18000?15:n,...args);
 try{
  await service.configure(lenses[0],4,true,'surface');const timeout=service.capture();
  await assert.rejects(timeout,/没有收到本次快门/);await assert.rejects(service.capture(),/尚未就绪/);
  const late=create();outputs.at(-1).emit(null,late);await service.close();assert.equal(late.count,1);assert.equal(received.length,4);
 }finally{global.setTimeout=realTimer;}
 console.log('PASS actual controller with simulated CameraKit: device dedup, real-profile selection, rotation/config order, unsolicited/duplicate photo release, close waits physical bytes, one shutter, actual returned format, unsupported stream, provider failure, synchronous rotation failure, close/config race, forced background release and late timeout retention, hardware EV range/readback and JPEG-only delayed zoom readback/failed request/stale session/shutter/failure. No physical-camera claims.');
}finally{fs.rmSync(dir,{recursive:true,force:true});}
