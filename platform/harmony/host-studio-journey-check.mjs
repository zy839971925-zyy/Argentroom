// SPDX-License-Identifier: GPL-3.0-or-later
// Called by host-local-project-check.mjs on Node 24. Exercise the real page
// controller, service, receipt store, LibRaw and spectral bridge. The ArkUI
// builders, file picker, display surface and JPEG encoder require a device.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {createHash} from 'node:crypto';

export async function checkJourney({root,addon,assets,source,hash,io}){
 const read=name=>fs.readFileSync(new URL('./entry/src/main/ets/'+name+'.ets',import.meta.url),'utf8');
 const model=name=>read('model/'+name).replace(/^import .*;$/gm,'');
 const page=read('pages/Index');
 function part(start,end){
   const a=page.indexOf(start),b=page.indexOf(end,a+1);
   assert(a>=0&&b>a,'missing production page segment '+start);
   return page.slice(a,b);
 }
 const controller=[
  part('  @State private ready','  aboutToAppear()').replaceAll('@State ',''),
  part('  private supportsCreativeWB()', '  private currentFilm()'),
  part('  private stopFilmSearch()', '  @Builder'),
  part('  private copyTone(', '  private rawTonePoints('),
  part('  private cameraPresetName(', '  private openCameraPreset('),
  part('  onBackPress()', '  private resumeNativeReturn(')
 ].join('\n');
 const adapter=`
 import {createRequire} from 'node:module';
 import path from 'node:path';
 import {fileIo,cryptoFramework,buffer,util} from './shim.mjs';
 import {NativeProjects} from './model.ts';
 const native=createRequire(import.meta.url)(${JSON.stringify(path.resolve(addon))});
 const appManager={getAppMemorySize:async()=>3000};
 class CameraProjects {async list(){return [];}}
 class CaptureVault {}
 class Scroller {}
 class CanvasRenderingContext2D {}
 class RenderingContextSettings {}
 export const selection={paths:[],packed:[],failEncoder:false};
 const picker={DocumentSelectOptions:class {},DocumentViewPicker:class {async select(){return selection.paths;}}};
 const fileUri={FileUri:class {constructor(uri){this.name=path.basename(uri);}},getUriFromPath:p=>p};
 const colorSpaceManager={ColorSpace:{SRGB:0},create:v=>v};
 const image={
   AlphaType:{OPAQUE:0},PixelMapFormat:{RGBA_8888:1},
   createPixelMap:async (rgba,{size})=>({
     rgba,setColorSpace(){},getImageInfo:async()=>({pixelFormat:1,size}),
     readPixelsToBuffer:async target=>new Uint8Array(target).set(new Uint8Array(rgba)),
     getPixelBytesNumber:()=>rgba.byteLength,release:async()=>{}
   }),
   createImagePacker:()=>({release:async()=>{},packToData:async pixel=>{
     if(selection.failEncoder)throw Error('simulated unavailable encoder');
     selection.packed.push(pixel.rgba);
     // Marker bytes only for the disposable IO adapter, never a JPEG test.
     return Uint8Array.of(255,216,1,2,255,217).buffer;
   }})
 };
 `;
 const file=path.join(root,'journey.ts');
 fs.writeFileSync(file,[adapter,model('PhotoKind'),model('CameraDevelopPreset'),model('StudioProof'),model('StudioJourney'),
   model('NativeStudio'),'export class Index {',controller,'drawHistogram(){} drawToneCurve(){} }'].join('\n'));
 const {Index,NativeStudio,selection,studioProof,referenceIdentity,opensOnInput}=await import(pathToFileURL(file).href);
 const context={filesDir:path.join(root,'page'),cacheDir:path.join(root,'cache'),tempDir:root};
 const makePage=()=>{
   const index=new Index();index.ready=index.active=true;
   index.studio=new NativeStudio(context);index.studio.prepared=true;
   index.films=[{id:'fujifilm_velvia_100',name:'Velvia 100'}];
   return index;
 };
 const sha=bytes=>createHash('sha256').update(Buffer.from(bytes)).digest('hex');
 const page1=makePage();
 assert.equal(page1.surface,0);
 selection.paths=[source];await page1.open(1);
 assert.equal(page1.surface,1,page1.status);assert.equal(page1.comparing,true);
 assert.equal(page1.document.sha256,hash);assert(page1.original.rgba.byteLength>0);
 assert.notEqual(sha(page1.original.rgba),sha(page1.developed.rgba));
 assert.equal(opensOnInput(true,false),false);
 const key=referenceIdentity(page1.recipe(),true);
 assert.notEqual(key,referenceIdentity({...page1.recipe(),rawWhiteBalance:1},true));
 assert.notEqual(key,referenceIdentity({...page1.recipe(),manualRotation:90},true));
 assert.equal(key,referenceIdentity({...page1.recipe(),filmEV:1},true));
 page1.enterDarkroom(1);assert.equal(page1.surface,2);assert(!page1.comparing);
 page1.filmEV=0.65;page1.rawWhiteBalance=1;page1.manualRotation=90;page1.rotationExplicit=true;
 await page1.renderPreview(++page1.revision);assert(page1.currentPreviewReady(),page1.status);
 const result=sha(page1.developed.rgba),reference=sha(page1.original.rgba);
 await page1.saveProject();assert(!page1.hasUnsavedWork(),page1.status);
 assert.equal(selection.packed.length,1);assert(selection.packed[0].byteLength<=224*224*4);
 assert.equal(page1.onBackPress(),true);assert.equal(page1.surface,1);
 await page1.showCameraOriginals();assert.equal(page1.surface,0);page1.libraryQuery='velvia';
 const rows=page1.libraryEntries();assert.equal(rows.length,1);assert(fs.existsSync(rows[0].proofURI));
 const page2=makePage();await page2.open(3,rows[0].id);
 assert.equal(page2.surface,1,page2.status);assert(!page2.comparing);assert(!page2.hasUnsavedWork());
 assert.equal(page2.filmEV,0.65);assert.equal(page2.manualRotation,90);assert.equal(page2.document.sha256,hash);
 assert.equal(sha(page2.original.rgba),reference);assert.equal(sha(page2.developed.rgba),result);
 selection.paths=[];await page2.open(1);assert.equal(sha(page2.developed.rgba),result);
 page2.enterDarkroom(1);page2.filmEV=1;
 io.failNextCommit();await page2.saveProject();assert(page2.hasUnsavedWork());
 assert.equal((await page2.studio.listCaptured())[0].proofURI,rows[0].proofURI);
 await page2.saveProject();assert(!page2.hasUnsavedWork());assert.equal(selection.packed.length,1);
 assert.equal((await page2.studio.listCaptured())[0].proofURI,undefined,'never reuse stale image after saving pending controls');
 selection.failEncoder=true;await page2.renderPreview(++page2.revision);await page2.saveProject();
 assert(page2.currentPreviewReady());assert(!page2.hasUnsavedWork());
 assert.equal((await page2.studio.openCaptured(rows[0].id)).localRecipe.filmEV,1);
 const padded=Uint8Array.of(123,33,12,255,66,77,88,99,1,2,3,255,44,55,66,77);
 assert.deepEqual([...new Uint8Array(studioProof(padded.buffer,1,2,8).rgba)],[123,33,12,255,1,2,3,255]);
 assert.throws(()=>studioProof(padded.buffer,1,2,6));
 console.log('PASS Files → RAW input → edit, WB and rotate → save → search → new controller reopen, byte-identical output',result,
   'and reference',reference,'; cancelled picker, failed save, stale thumbnail and encoder fallback. No ArkUI/device proof.');
}
