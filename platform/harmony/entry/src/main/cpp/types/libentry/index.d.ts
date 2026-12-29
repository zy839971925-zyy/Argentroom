export interface NativeToneCurve {
  active:boolean;contrast:number;
  master:number[][];red:number[][];green:number[][];blue:number[][];
}
export interface Recipe {
  film: string;
  filmEV: number;
  paperID: string;
  highlights: number;
  shadows: number;
  whites: number;
  blacks: number;
  paperEV: number;
  halo: number;
  headroom: number;
  fast: boolean;
  grain: boolean;
  autoExposure: boolean;
  printHighlightExpansion?: boolean;
  outputRoute?: number; // 1 print, 2 direct scan, 3 DI; undefined legacy auto
  digitalBlueCompensation?: boolean;
  gradeSaturation?:number;
  gradeVibrance?:number;
  gradeGamut?:number;
  creativeTemperature?:number;
  creativeTint?:number;
  manualRotation?:number; // clockwise after EXIF/LibRaw, 0/90/180/270
  toneCurve?:NativeToneCurve;
  filmDevelopmentSeconds?:number;
  printDevelopmentSeconds?:number;
  lensBlurMicrometers?:number;
  lensBlurModel?:number;
  printMidgrayModel?:number;
  filmGamma?:number;
  printGamma?:number;
  rawWhiteBalance?: number;
  rawTemperature?: number;
  rawTint?: number;
  frameFormat?: string;
  frameFog?: number;
  frameLeaks?: number;
  cropActive?: boolean;
  cropCenterX?: number;
  cropCenterY?: number;
  cropSizeX?: number;
  cropSizeY?: number;
}
export interface DisplayHistogram {
  red:number[];green:number[];blue:number[];luma:number[];
  samples:number;nearBlack:number;nearWhite:number;anyHighChannel:number;
}
export interface RenderResult {
  rgba: ArrayBuffer;
  width: number;
  height: number;
  reference: ArrayBuffer;
  refWidth: number;
  refHeight: number;
  referenceEncoding: number;
  sourceWidth: number;
  sourceHeight: number;
  linearBufferPixels?: number;
  effectiveBits: number;
  processedBits: number;
  storedBits:number;
  linearizationValues:number;
  linearizedMaximum:number;
  proxy: boolean;
  histogram?: DisplayHistogram;
  outputExternal: boolean;
  referenceExternal: boolean;
}
export const configure: (assetDir: string) => boolean;
export const cancel: () => void;
export const releasePreview: () => boolean;
/** Compact and normalize a private, freshly decoded RGBA buffer. */
export const normalizeRgba: (rgba: ArrayBuffer, width: number, height: number, stride: number, straightAlpha: boolean) => ArrayBuffer;
export const renderRgba: (rgba: ArrayBuffer, width: number, height: number, recipe: Recipe, encoding?: number, includeReference?: boolean, analyzeDisplay?:boolean) => Promise<RenderResult>;
export const renderRaw: (sourcePath: string, scratchDir: string, preview: boolean, pixelCap: number,
  admittedBytes: number, recipe: Recipe, includeReference?: boolean, analyzeDisplay?:boolean) => Promise<RenderResult>;

export interface CameraProjectProjection {
  sourceName: string;
  sourceSha256: string;
  sourceBytes: number;
  raw: boolean;
  recipeState: number;
  rotation: number;
  geometryPending: boolean;
  masksPending: boolean;
  stampPending: boolean;
  displayLookPending?:boolean;
  toneCurvePending?:boolean;
  developmentPending?:boolean;
  opticsPending?:boolean;
  stockBalancePending?:boolean;
  recipe: Recipe;
}
export const inspectProject: (manifest: ArrayBuffer) => CameraProjectProjection;
export interface NativeCropRect {x:number;y:number;width:number;height:number;}
export const cropRect:(width:number,height:number,cx:number,cy:number,sx:number,sy:number)=>NativeCropRect;

export const validateRecipe:(recipe:Recipe)=>boolean;
export const developmentChoices:(family:number)=>number[];
export const supportsDevelopment:(film:string,paper:string,route:number,family:number)=>boolean;
export const sampleToneCurve:(curve:NativeToneCurve,channel:number,composedMaster:boolean,count:number)=>number[];

export const supportsPrintHighlightExpansion:(film:string,paper:string,route?:number)=>boolean;
export const deriveProjectManifest:(manifest:ArrayBuffer,recipe:Recipe,referenceWidth:number,referenceHeight:number)=>ArrayBuffer;
