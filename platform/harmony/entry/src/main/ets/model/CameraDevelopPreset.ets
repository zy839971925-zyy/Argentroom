// SPDX-License-Identifier: GPL-3.0-or-later
// Same limited camera intent as the Apple native receipt: independent from
// sensor exposure, zoom, input WB/calibration, geometry and prior work.
import { Recipe } from 'libentry.so';
export interface CameraFramePreset { format:string; fog:number; leaks:number }
export interface CameraDevelopIntent { version:number; film:string; filmEV:number; frame?:CameraFramePreset }
export const cameraFrameFormats:string[]=['135','135_half','120_645','120_6x6','120_6x7','120_6x8','120_6x9','135_xpan','120_6x12','120_6x17'];
export function defaultCameraDevelop():CameraDevelopIntent{return {version:1,film:'fujifilm_velvia_100',filmEV:0};}
export function unresolvedCameraDevelop():CameraDevelopIntent{return {version:0,film:'',filmEV:0};}
export function validCameraDevelop(value:CameraDevelopIntent|undefined):boolean{
  if(value===undefined||value===null||typeof value!=='object'||value.version!==1||typeof value.film!=='string'||
    !/^[a-z0-9_-]{1,96}$/.test(value.film)||typeof value.filmEV!=='number'||!Number.isFinite(value.filmEV)||
    value.filmEV< -4||value.filmEV>4){return false;}
  const frame=value.frame;
  return frame===undefined||(frame!==null&&typeof frame==='object'&&cameraFrameFormats.includes(frame.format)&&
    typeof frame.fog==='number'&&Number.isFinite(frame.fog)&&frame.fog>=0&&frame.fog<=4&&
    typeof frame.leaks==='number'&&Number.isFinite(frame.leaks)&&frame.leaks>=0&&frame.leaks<=4);
}
export function snapshotCameraDevelop(value:CameraDevelopIntent|undefined):CameraDevelopIntent|undefined{
  if(value===undefined){return undefined;} // old receipts, not a failed preference
  if(!validCameraDevelop(value)){return unresolvedCameraDevelop();}
  const frame=value.frame;
  return {version:value.version,film:value.film,filmEV:value.filmEV,
    frame:frame?{format:frame.format,fog:frame.fog,leaks:frame.leaks}:undefined};
}
export function sameCameraDevelop(a:CameraDevelopIntent|undefined,b:CameraDevelopIntent|undefined):boolean{
  return JSON.stringify(snapshotCameraDevelop(a))===JSON.stringify(snapshotCameraDevelop(b));
}
export function cameraDevelopExposure(value:number):string{return (value>=-0.0499?'+':'')+(Math.abs(value)<0.05?0:value).toFixed(1)+' EV';}
export function standardDevelopRecipe():Recipe{
  return {film:'fujifilm_velvia_100',filmEV:0,paperID:'',paperEV:0,highlights:0,shadows:0,whites:0,blacks:0,
    halo:1,headroom:4,fast:true,grain:false,autoExposure:true,rawWhiteBalance:0,rawTemperature:6504,rawTint:1,
    lensBlurMicrometers:0,lensBlurModel:1,printMidgrayModel:1,filmGamma:1,printGamma:1,
    frameFormat:'',frameFog:0,frameLeaks:0,cropActive:false,cropCenterX:0.5,cropCenterY:0.5,cropSizeX:0.7,cropSizeY:0.5};
}
export function cameraDevelopRecipe(value:CameraDevelopIntent|undefined,knownID:string,positive:boolean):Recipe|undefined{
  if(!validCameraDevelop(value)||!value||value.film!==knownID){return undefined;}
  const next=standardDevelopRecipe();
  // As in Apple/regular film selection, a different negative uses the
  // actual catalog paper default, a reversal its direct scanning route.
  if(next.film!==value.film){next.film=value.film;next.outputRoute=positive?2:1;}
  next.filmEV=value.filmEV;
  if(value.frame){next.frameFormat=value.frame.format;next.frameFog=value.frame.fog;next.frameLeaks=value.frame.leaks;}
  return next;
}
