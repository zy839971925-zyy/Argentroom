// SPDX-License-Identifier: GPL-3.0-or-later
// Shared semantics with normal film selection, without mutating the active
// photo, source correction, camera data, crop or final frame recipe.
import { Recipe } from 'libentry.so';
export interface ProofStock{id:string;name:string;group:string;monochrome:boolean}
export const PROOF_CAP:number=300000;
export const PROOF_OUTPUT_CAP:number=650000;
export function proofDefaults(current:string,stocks:ProofStock[]):string[]{
  const result:string[]=[];
  for(const id of [current,'fujifilm_velvia_100','kodak_portra_400','fujifilm_provia_100f','kodak_vision3_500t','kodak_tri_x_400']){
    if(result.length<6&&!result.includes(id)&&stocks.some((stock:ProofStock)=>stock.id===id)){result.push(id);}
  }
  return result;
}
export function selectedPaper(base:string,currentFilm:string,stock:ProofStock):string{
  // A different negative selects its actual catalog printing support (the
  // shared native engine resolves the empty ID); reversal scans directly.
  // Re-selecting the current stock must retain an explicit paper.
  return currentFilm===stock.id?base:'';
}
export function selectedRoute(base:Recipe,stock:ProofStock,currentPositive:boolean):number|undefined{
  if(base.film===stock.id){return base.outputRoute;}
  if(stock.group==='color_reversal'){return 2;}
  if(currentPositive){return 1;}
  return base.outputRoute;
}
export function proofVariant(base:Recipe,stock:ProofStock,currentPositive:boolean=false):Recipe{
  // Every actual artistic and source-specific value is copied; only the
  // chosen film, compatible paper, and explicitly excluded physical rebate
  // differ. This small variant never becomes the saved recipe itself.
  return {film:stock.id,filmEV:base.filmEV,paperID:selectedPaper(base.paperID,base.film,stock),paperEV:base.paperEV,
    highlights:base.highlights,shadows:base.shadows,whites:base.whites,blacks:base.blacks,halo:base.halo,
    headroom:base.headroom,fast:base.fast,grain:base.grain,autoExposure:base.autoExposure,
    printHighlightExpansion:base.printHighlightExpansion,
    outputRoute:selectedRoute(base,stock,currentPositive),digitalBlueCompensation:base.digitalBlueCompensation,
    filmDevelopmentSeconds:base.filmDevelopmentSeconds,printDevelopmentSeconds:base.printDevelopmentSeconds,
    lensBlurMicrometers:base.lensBlurMicrometers,lensBlurModel:base.lensBlurModel,printMidgrayModel:base.printMidgrayModel,
    filmGamma:base.filmGamma,printGamma:base.printGamma,
    toneCurve:base.toneCurve?{active:base.toneCurve.active,contrast:base.toneCurve.contrast,
      master:base.toneCurve.master.map((p:number[])=>p.slice()),red:base.toneCurve.red.map((p:number[])=>p.slice()),
      green:base.toneCurve.green.map((p:number[])=>p.slice()),blue:base.toneCurve.blue.map((p:number[])=>p.slice())}:undefined,
    gradeSaturation:base.gradeSaturation,gradeVibrance:base.gradeVibrance,gradeGamut:base.gradeGamut,
    creativeTemperature:base.creativeTemperature,creativeTint:base.creativeTint,
    manualRotation:base.manualRotation,
    rawWhiteBalance:base.rawWhiteBalance,rawTemperature:base.rawTemperature,rawTint:base.rawTint,
    cropActive:base.cropActive,cropCenterX:base.cropCenterX,cropCenterY:base.cropCenterY,cropSizeX:base.cropSizeX,cropSizeY:base.cropSizeY,
    frameFormat:'',frameFog:0,frameLeaks:0};
}
