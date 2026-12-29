// SPDX-License-Identifier: GPL-3.0-or-later
// Choose only profiles published by CameraKit. No invented sensor geometry,
// fake zoom, or automatic retry of a shutter using a different format.
export interface NativeProfile {format:number;width:number;height:number}
export interface NativeCapturePlan {photoIndex:number;previewIndex:number}
export const DNG_FORMAT:number=4;
export const JPEG_FORMAT:number=2000;
/** Legacy base API number for pre-26 devices; on 26+ verify the
 * documented API availability of pre-26 shared CameraKit extensions.
 * Missing/failed optional capability checks never disable ordinary JPEG or
 * import, and never create a guessed physical RAW capability. */
export function supportsPublicCameraApi(api:number,required:number,available?:(v:number)=>boolean):boolean{
  if(!Number.isInteger(api)||api<1||!Number.isInteger(required)||required<1||required>=26){return false;}
  if(api<26){return api>=required;}
  if(available!==undefined){
    try{return available(required)===true;}catch(_error){return false;}
  }
  return false;
}

const NORMAL_PIXELS=12000000;
const MAX_JPEG_PIXELS=48000000;
const MAX_DNG_PIXELS=64000000;
const MAX_PREVIEW_PIXELS=2304000;
function pixels(p:NativeProfile):number{
  if(!Number.isInteger(p.width)||!Number.isInteger(p.height)||p.width<1||p.height<1||p.width>16384||p.height>16384){return 0;}
  return p.width*p.height;
}
export function selectPhotoProfile(profiles:NativeProfile[],format:number,full:boolean):number{
  if(format!==JPEG_FORMAT&&format!==DNG_FORMAT){return -1;}
  const cap=format===DNG_FORMAT?MAX_DNG_PIXELS:MAX_JPEG_PIXELS;
  let best=-1;let bestPixels=0;let fallback=-1;let fallbackPixels=cap+1;
  for(let i=0;i<profiles.length;i++){
    const p=profiles[i];const n=pixels(p);
    if(p.format!==format||n===0||n>cap){continue;}
    if(n<fallbackPixels){fallback=i;fallbackPixels=n;}
    if((full||n<=NORMAL_PIXELS)&&n>bestPixels){best=i;bestPixels=n;}
  }
  return best>=0?best:fallback;
}
export function selectPreviewProfile(profiles:NativeProfile[],photo:NativeProfile):number{
  if(pixels(photo)===0){return -1;}
  const aspect=Math.max(photo.width,photo.height)/Math.min(photo.width,photo.height);
  let best=-1;let bestError=Number.POSITIVE_INFINITY;let bestPixels=0;
  // Anchor tolerance to the true closest aspect instead of drifting through
  // an ordered list of nearly-identical aspect ratios.
  for(const p of profiles){
    const n=pixels(p);if((p.format===1003||p.format===3)&&n>0&&n<=MAX_PREVIEW_PIXELS){
      const error=Math.abs(Math.log((Math.max(p.width,p.height)/Math.min(p.width,p.height))/aspect));
      bestError=Math.min(bestError,error);
    }
  }
  for(let i=0;i<profiles.length;i++){
    const p=profiles[i],n=pixels(p);
    // Native surface SDR YUV420SP or RGBA only. No full-res preview texture.
    if((p.format!==1003&&p.format!==3)||n===0||n>MAX_PREVIEW_PIXELS){continue;}
    const error=Math.abs(Math.log((Math.max(p.width,p.height)/Math.min(p.width,p.height))/aspect));
    if(error<=bestError+0.015&&n>bestPixels){best=i;bestPixels=n;}
  }
  return best;
}
export function nativeCapturePlan(photo:NativeProfile[],preview:NativeProfile[],format:number,full:boolean):NativeCapturePlan{
  const photoIndex=selectPhotoProfile(photo,format,full);
  return {photoIndex:photoIndex,previewIndex:photoIndex<0?-1:selectPreviewProfile(preview,photo[photoIndex])};
}
export interface SurfaceFit {width:number;height:number}
export function fitSurface(w:number,h:number,nativeWidth:number,nativeHeight:number,rotation:number):SurfaceFit{
  if(!Number.isFinite(w)||!Number.isFinite(h)||w<=0||h<=0||nativeWidth<1||nativeHeight<1){return {width:1,height:1};}
  const swap=rotation===90||rotation===270;
  const a=swap?nativeHeight:nativeWidth,b=swap?nativeWidth:nativeHeight;
  const scale=Math.min(w/a,h/b);
  return {width:Math.max(1,Math.floor(a*scale)),height:Math.max(1,Math.floor(b*scale))};
}

export interface NativeExposure {minimum:number;maximum:number;actual:number}
// The public CameraKit range's first two values are minimum and maximum.
// Provider quantization is hardware-dependent; never invent a step or
// replace actual getExposureValue() with the requested slider value.
export function exposureRange(range:number[]|undefined,value:number):NativeExposure|undefined{
  if(!range||range.length<2||!Number.isFinite(range[0])||!Number.isFinite(range[1])||!Number.isFinite(value)||
    range[0]>=range[1]||value<range[0]-0.001||value>range[1]+0.001){return undefined;}
  return {minimum:range[0],maximum:range[1],actual:Math.max(range[0],Math.min(range[1],value))};
}
export function exposureRequest(range:NativeExposure,value:number):number|undefined{
  if(!Number.isFinite(value)){return undefined;}
  return Math.max(range.minimum,Math.min(range.maximum,value));
}
export function exposureLabel(value:number):string{
  const v=Math.abs(value)<0.05?0:value;
  return (v>=0?'+':'')+v.toFixed(1)+' EV';
}


// This is the ratio exposed by the configured CameraKit session, not a
// fabricated equivalent focal length or a promise of optical magnification.
export interface NativeZoom {minimum:number;maximum:number;actual:number}
export interface NativeZoomUpdate {range:NativeZoom;confirmed:boolean}
export function zoomRange(range:number[]|undefined,value:number):NativeZoom|undefined{
  if(!range||range.length<2||!Number.isFinite(range[0])||!Number.isFinite(range[1])||
    !Number.isFinite(value)||range[0]<=0||range[1]<=range[0]||value<range[0]-0.005||value>range[1]+0.005){
    return undefined;
  }
  return {minimum:range[0],maximum:range[1],actual:Math.max(range[0],Math.min(range[1],value))};
}
export function zoomRequest(range:NativeZoom,value:number):number|undefined{
  if(!Number.isFinite(value)||value<=0){return undefined;}
  return Math.max(range.minimum,Math.min(range.maximum,Math.round(value*100)/100));
}
export function zoomMatches(actual:number,target:number):boolean{
  return Number.isFinite(actual)&&Number.isFinite(target)&&Math.abs(actual-target)<=0.0051;
}
export function zoomLabel(value:number):string{return value.toFixed(2)+'×';}

// A real driver callback may contradict its requested output profile. Only
// a matching actual container may auto-open. Others stay in the vault for
// explicit user review; a TIFF candidate still needs actual LibRaw decoding.
export function nativeCaptureAutoOpen(requested:number,raw:boolean,container:string|undefined):boolean{
  if(requested===DNG_FORMAT){return raw&&container==='raw-container';}
  if(requested===JPEG_FORMAT){return !raw&&container==='jpeg';}
  return false;
}
