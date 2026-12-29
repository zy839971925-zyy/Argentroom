// Original native ArkUI darkroom. Image-first adaptive tablet/phone workspace.
import { common, appManager } from '@kit.AbilityKit';
import { image } from '@kit.ImageKit';
import { NativeStudio, Film, Document, Raster, CaptureEntry } from '../model/NativeStudio';
import { filmCover } from '../model/FilmCovers';
import native from 'libentry.so';
import { Recipe, RenderResult, DisplayHistogram, NativeToneCurve } from 'libentry.so';
import { NativeCameraPage } from './NativeCameraPage';
import { opensOnInput, referenceIdentity } from '../model/StudioJourney';
import { StudioViewport, studioViewport, LibraryViewport, libraryViewport } from '../model/StudioViewportPolicy';
import { ProofStock, proofDefaults, proofVariant, selectedPaper, selectedRoute } from '../model/ContactProofPolicy';
import { CameraDevelopIntent, CameraFramePreset, defaultCameraDevelop, validCameraDevelop, snapshotCameraDevelop, cameraDevelopExposure, standardDevelopRecipe, cameraDevelopRecipe } from '../model/CameraDevelopPreset';

interface ContactTile {id:string;bitmap?:image.PixelMap;width:number;height:number;paper:string;failure?:string}

@Entry
@Component
struct Index {
  @State private ready: boolean = false;
  @State private nativeCameraVisible:boolean=false;
  @State private nativeCameraClosing:boolean=false;
  @State private nativeCaptureNote:string='';
  @State private showCameraPreset:boolean=false;
  @State private cameraPresetChoosing:boolean=false;
  @State private cameraPresetSaving:boolean=false;
  @State private cameraPresetWarning:string='';
  @State private cameraPresetQuery:string='';
  @State private cameraPreset:CameraDevelopIntent=defaultCameraDevelop();
  @State private cameraPresetDraft:CameraDevelopIntent=defaultCameraDevelop();
  private nativeCameraPreset:CameraDevelopIntent=defaultCameraDevelop();
  @State private contactVisible:boolean=false;
  @State private contactRunning:boolean=false;
  @State private contactClosing:boolean=false;
  @State private contactChoosing:boolean=false;
  @State private contactIDs:string[]=[];
  @State private contactDraft:string[]=[];
  @State private contactSearch:string='';
  @State private contactTiles:ContactTile[]=[];
  @State private contactStaged:string='';
  private contactDocument?:Document;
  private contactBase?:Recipe;
  private contactGeneration:number=0;
  private contactTask:Promise<void>=Promise.resolve();
  private contactPriorStatus:string='';
  private contactInterrupted:boolean=false;
  private nativeInterruptedWork:boolean=false;
  private foreground:boolean=true;
  private nativeReturnStatus:string='';
  @State private busy: boolean = false;
  @State private exporting: boolean = false;
  @State private exportCommitting: boolean = false;
  @State private importing: boolean = false;
  @State private comparing: boolean = false;
  @State private holdingReference:boolean=false;
  @State private renderedRecipeKey:string="";
  @State private viewportWidth: number = 390;
  @State private textScale:number=1;
  @State private viewportHeight: number = 800;
  @State private original: image.PixelMap | undefined = undefined;
  @State private developed: image.PixelMap | undefined = undefined;
  @State private histogram:DisplayHistogram|undefined=undefined;
  @State private histogramIncludesFrame:boolean=false;
  private histogramCanvasReady:boolean=false;
  private histogramContext:CanvasRenderingContext2D=new CanvasRenderingContext2D(new RenderingContextSettings(true));
  @State private sourceName: string = '';
  @State private receipt: string = '';
  @State private status: string = '正在核验本地光谱数据';
  @State private films: Film[] = [];
  @State private papers: Film[] = [];
  @State private filtered: Film[] = [];
  @State private query: string = '';
  @State private filmSearching: boolean = false;
  @State private showCaptures: boolean = false;
  @State private showStockInfo: boolean = false;
  @State private showDocumentDetails:boolean=false;
  @State private focusPanel:boolean=false;
  @State private stockInfo: Film | undefined = undefined;
  @State private captured: CaptureEntry[] = [];
  @State private film: string = 'fujifilm_velvia_100';
  @State private filmEV: number = 0;
  @State private paperID: string = '';
  @State private highlights: number = 0;
  @State private shadows: number = 0;
  @State private whites: number = 0;
  @State private blacks: number = 0;
  @State private paperEV: number = 0;
  @State private printHighlightExpansion: boolean = false;
  private printHighlightExplicit: boolean = false;
  @State private outputRoute:number=0;
  @State private digitalBlueCompensation:boolean=false;
  private diBlueExplicit:boolean=false;
  @State private filmDevelopment:number=0;
  @State private printDevelopment:number=0;
  @State private showDevelopment:boolean=false;
  @State private lensBlurMicrometers:number=0;
  @State private lensBlurModel:number=0;
  @State private printMidgrayModel:number=0;
  @State private filmGamma:number=1;
  @State private printGamma:number=1;
  @State private showOptics:boolean=false;
  private opticsExplicit:boolean=false;
  private developmentExplicit:boolean=false;
  @State private tone:NativeToneCurve={active:false,contrast:0,master:[],red:[],green:[],blue:[]};
  @State private showTone:boolean=false;
  @State private toneChannel:number=0;
  @State private toneSelected:number=0;
  private toneExplicit:boolean=false;
  private toneCanvasReady:boolean=false;
  private toneContext:CanvasRenderingContext2D=new CanvasRenderingContext2D(new RenderingContextSettings(true));
  private toneLabels:SelectOption[]=[{value:'主曲线'},{value:'红'},{value:'绿'},{value:'蓝'}];
  @State private gradeSat:number=0;
  @State private gradeVib:number=0;
  @State private gradeGamut:number=0;
  @State private showCreativeGrade:boolean=false;
  private gradeExplicit:boolean=false;
  @State private creativeTemp:number=0;
  @State private creativeTint:number=0;
  @State private showCreativeWB:boolean=false;
  @State private managedLinearInput:boolean=false;
  private creativeWBExplicit:boolean=false;
  private routeLabels:SelectOption[]=[{value:'光学印放'},{value:'直接扫描'},{value:'数字中间片 · DI'}];
  @State private halo: number = 1;
  @State private headroom: number = 4;
  @State private fast: boolean = true;
  @State private grain: boolean = false;
  @State private autoExposure: boolean = true;
  @State private rawWhiteBalance: number = 0;
  @State private rawTemperature: number = 6504;
  @State private rawTint: number = 1;
  private rawBalanceLabels: SelectOption[] = [{value:'随拍摄'},{value:'日光'},{value:'钨丝灯'},
    {value:'自定义'},{value:'室内 DNG 标定 · 实验'}];
  @State private manualRotation:number=0;
  private rotationExplicit:boolean=false;
  @State private cropActive: boolean = false;
  @State private cropCenterX: number = 0.5;
  @State private cropCenterY: number = 0.5;
  @State private cropSizeX: number = 0.7;
  @State private cropSizeY: number = 0.5;
  private referenceKey: string = '';
  private currentReferenceWidth:number=0;
  private currentReferenceHeight:number=0;
  @State private frameFormat: string = '';
  @State private frameFog: number = 0;
  @State private frameLeaks: number = 0;
  private frameIDs: string[] = ['', '135', '135_half', '120_645', '120_6x6', '120_6x7',
    '120_6x8', '120_6x9', '135_xpan', '120_6x12', '120_6x17'];
  private frameNames: SelectOption[] = [
    { value: '无片边' }, { value: '135 · 全幅' }, { value: '135 · 半格' },
    { value: '120 · 645' }, { value: '120 · 6×6' }, { value: '120 · 6×7' },
    { value: '120 · 6×8' }, { value: '120 · 6×9' }, { value: '135 · XPan' },
    { value: '120 · 6×12' }, { value: '120 · 6×17' }];
  @State private cap: number = 12_000_000;
  @State private isRaw: boolean = false;
  @State private panel: number = 0;
  @State private surface:number=0; // 0 library, 1 photo, 2 darkroom
  @State private stage:number=0;
  @State private libraryQuery:string='';
  @State private libraryFilter:number=0;
  private libraryReturnID:string="";
  private libraryRequest:number=0;
  private libraryScroller:Scroller=new Scroller();
  @State private glass: boolean = false;
  private studio?: NativeStudio;
  private document?: Document;
  private projectSaveSource?:Document;
  private pixels?: Raster;
  private revision: number = 0;
  private lifecycle: number = 0;
  private active: boolean = false;
  private debounce: number = -1;
  private accent = '#F3B96A';
  private canvasBackground = '#11100F';
  private card = '#211F1C';

  aboutToAppear(): void { this.active = true; this.start(); }
  aboutToDisappear(): void {
    this.active = false; this.lifecycle++; this.revision++;this.contactGeneration++;
    if (this.debounce >= 0) { clearTimeout(this.debounce); this.debounce = -1; }
    this.studio?.cancel();
    if(this.document!==this.projectSaveSource){this.studio?.discard(this.document);}
    this.document = undefined; this.pixels = undefined;
    // ArkUI Image manages its displayed PixelMap. Do not manually release
    // an object still referenced by the native renderer; clear the UI state.
    this.original = undefined; this.developed = undefined;this.histogram=undefined;
  }
  private async start(): Promise<void> {
    const lifetime = ++this.lifecycle;
    try {
      let context = this.getUIContext().getHostContext() as common.UIAbilityContext;
      const service = new NativeStudio(context);
      this.studio = service;
      let glass = false;
      try { glass = !(await appManager.isRamConstrainedDevice()); } catch (_e) {}
      if (!this.active || lifetime !== this.lifecycle) { return; }
      this.glass = glass;
      const materials = await service.prepare();
      if (!this.active || lifetime !== this.lifecycle) { return; }
      this.films = materials.films;
      this.papers = materials.papers;
      this.filtered = this.films;
      try{
        const pref=await service.loadCameraDevelopPreference();
        if(!this.active||lifetime!==this.lifecycle){return;}
        if(pref!==undefined){
          if(validCameraDevelop(pref)&&this.films.some((stock:Film)=>stock.id===pref.film)){this.cameraPreset=pref;}
          else{this.cameraPresetWarning='旧拍摄预设无法恢复，请重新选择。当前使用默认显影。';}
        }
      }catch(_e){this.cameraPresetWarning='拍摄预设读取失败，当前使用默认显影。';}
      if(!this.active||lifetime!==this.lifecycle){return;}
      this.ready = true; this.status = '导入一张照片开始';
      await this.refreshLibrary();
    } catch (e) {
      if (this.active && lifetime === this.lifecycle) { this.status = '引擎初始化失败：' + String(e); }
    }
  }
  private supportsCreativeWB():boolean { return this.isRaw||this.managedLinearInput; }
  private recipe(): Recipe {
    return { film: this.film, filmEV: this.filmEV, paperID: this.paperID, paperEV: this.paperEV,
      highlights: this.highlights, shadows: this.shadows, whites: this.whites, blacks: this.blacks, halo: this.halo,
      headroom: this.headroom, fast: this.fast, grain: this.grain, autoExposure: this.autoExposure,
      printHighlightExpansion: this.printHighlightExplicit ? this.printHighlightExpansion : undefined,
      outputRoute:this.outputRoute===0?undefined:this.outputRoute,
      digitalBlueCompensation:this.diBlueExplicit?this.digitalBlueCompensation:undefined,
      filmDevelopmentSeconds:this.developmentExplicit?this.filmDevelopment:undefined,
      printDevelopmentSeconds:this.developmentExplicit?this.printDevelopment:undefined,
      lensBlurMicrometers:this.opticsExplicit?this.lensBlurMicrometers:undefined,
      lensBlurModel:this.opticsExplicit?this.lensBlurModel:undefined,
      printMidgrayModel:this.opticsExplicit?this.printMidgrayModel:undefined,
      filmGamma:this.opticsExplicit?this.filmGamma:undefined,
      printGamma:this.opticsExplicit?this.printGamma:undefined,
      toneCurve:this.toneExplicit?this.copyTone(this.tone):undefined,
      gradeSaturation:this.gradeExplicit?this.gradeSat:undefined,
      gradeVibrance:this.gradeExplicit?this.gradeVib:undefined,
      gradeGamut:this.gradeExplicit?this.gradeGamut:undefined,
      creativeTemperature:this.creativeWBExplicit?this.creativeTemp:undefined,
      creativeTint:this.creativeWBExplicit?this.creativeTint:undefined,
      manualRotation:this.rotationExplicit?this.manualRotation:undefined,
      rawWhiteBalance: this.rawWhiteBalance, rawTemperature: this.rawTemperature, rawTint: this.rawTint,
      frameFormat: this.frameFormat, frameFog: this.frameFog, frameLeaks: this.frameLeaks,
      cropActive:this.cropActive,cropCenterX:this.cropCenterX,cropCenterY:this.cropCenterY,
      cropSizeX:this.cropSizeX,cropSizeY:this.cropSizeY };
  }
  private standardRecipe():Recipe{return standardDevelopRecipe();}
  private applyNewRecipe(r:Recipe):void {
        this.film=r.film;this.paperID=r.paperID;this.filmEV=r.filmEV;this.paperEV=r.paperEV;
        this.printHighlightExplicit=r.printHighlightExpansion!==undefined;
        this.printHighlightExpansion=r.printHighlightExpansion??false;
        this.outputRoute=r.outputRoute??0;this.diBlueExplicit=r.digitalBlueCompensation!==undefined;
        this.digitalBlueCompensation=r.digitalBlueCompensation??false;
        this.developmentExplicit=r.filmDevelopmentSeconds!==undefined;
        this.filmDevelopment=r.filmDevelopmentSeconds??0;this.printDevelopment=r.printDevelopmentSeconds??0;
        this.opticsExplicit=r.lensBlurModel!==undefined;
        this.lensBlurMicrometers=r.lensBlurMicrometers??0;this.lensBlurModel=r.lensBlurModel??0;
        this.printMidgrayModel=r.printMidgrayModel??0;this.filmGamma=r.filmGamma??1;this.printGamma=r.printGamma??1;
        this.toneExplicit=r.toneCurve!==undefined;
        this.tone=r.toneCurve?this.copyTone(r.toneCurve):{active:false,contrast:0,master:[],red:[],green:[],blue:[]};
        this.toneSelected=0;this.drawToneCurve();
        this.gradeExplicit=r.gradeSaturation!==undefined;
        this.gradeSat=r.gradeSaturation??0;this.gradeVib=r.gradeVibrance??0;this.gradeGamut=r.gradeGamut??0;
        this.creativeWBExplicit=r.creativeTemperature!==undefined;this.creativeTemp=r.creativeTemperature??0;this.creativeTint=r.creativeTint??0;
        this.highlights=r.highlights;this.shadows=r.shadows;this.whites=r.whites;this.blacks=r.blacks;
        this.halo=r.halo;this.headroom=r.headroom;this.grain=r.grain;this.autoExposure=r.autoExposure;this.fast=r.fast;
        this.rawWhiteBalance=r.rawWhiteBalance ?? 0;this.rawTemperature=r.rawTemperature ?? 6504;this.rawTint=r.rawTint ?? 1;
        this.frameFormat=r.frameFormat ?? '';this.frameFog=r.frameFog ?? 0;this.frameLeaks=r.frameLeaks ?? 0;
        this.manualRotation=r.manualRotation??0;this.rotationExplicit=r.manualRotation!==undefined;
        this.cropActive=r.cropActive??false;this.cropCenterX=r.cropCenterX??0.5;this.cropCenterY=r.cropCenterY??0.5;
        this.cropSizeX=r.cropActive?r.cropSizeX??0.7:0.7;this.cropSizeY=r.cropActive?r.cropSizeY??0.5:0.5;
  }
  private currentPreviewReady():boolean{
    return this.developed!==undefined && this.renderedRecipeKey===JSON.stringify(this.recipe());
  }
  private enterDarkroom(panel:number):void{
    if(!this.document||this.importing||this.exporting){return;}
    this.comparing=false;this.holdingReference=false;
    this.selectPanel(panel);this.surface=2;
  }
  private returnToViewer():void{
    this.holdingReference=false;this.comparing=false;this.focusPanel=false;
    this.stopFilmSearch();this.surface=1;
  }
  private async open(kind: number, savedID: string = '',nativeCapture?:Document): Promise<void> {
    if (!this.active || !this.ready || this.exporting || this.importing || this.contactVisible || this.contactClosing || !this.studio) { return; }
    const service = this.studio;
    const lifetime = this.lifecycle;
    this.showDocumentDetails=false;this.importing=true;
    let doc:Document|undefined;
    let stagedOriginal:image.PixelMap|undefined;
    let stagedOutput:image.PixelMap|undefined;
    let stagedRaster:Raster|undefined;
    let committed=false;
    // Retain the current work until BOTH real source decoding and its exact
    // resolved preview have succeeded. A cancelled/failed candidate cannot
    // evict the current source, nor hand off stale geometry.
    const token=++this.revision;
    if(this.debounce>=0){clearTimeout(this.debounce);this.debounce=-1;}
    service.cancel();
    try {
      if (kind === 0) { doc = await service.pickPhoto(); }
      else if (kind === 1) { doc = await service.pickFile(); }
      else if (kind === 2) { doc = await service.capture(snapshotCameraDevelop(this.cameraPreset)); }
      else if (kind === 4) { doc = nativeCapture; }
      else { doc = await service.openCaptured(savedID); }
      if(!doc||!this.active||lifetime!==this.lifecycle||token!==this.revision){
        if(!doc&&this.active&&lifetime===this.lifecycle&&token===this.revision){this.status='未更换照片，当前工作保留';}
        return;
      }
      let target:Recipe=doc.localRecipe??doc.portable?.recipe??this.standardRecipe();
      let cameraIntentNote:string='';
      if(doc.retainedCapture&&doc.captureDevelop!==undefined&&!doc.localRecipe&&!doc.portable){
        const intent=doc.captureDevelop;
        const stock=this.films.find((film:Film)=>film.id===intent.film);
        const preset=stock?cameraDevelopRecipe(intent,stock.id,stock.group==='color_reversal'):undefined;
        if(preset&&stock){
          target=preset;cameraIntentNote='拍摄显影预设 · '+stock.name+' · 底片 '+cameraDevelopExposure(intent.filmEV)+
            (intent.frame?' · '+intent.frame.format:'');
        }else{cameraIntentNote='拍摄显影预设无法恢复 · 原片已保全 · 当前为默认显影，可重新选择胶片。';}
      }
      if (!this.films.some((stock:Film)=>stock.id===target.film) ||
          (target.paperID.length>0 && !this.papers.some((paper:Film)=>paper.id===target.paperID))) {
        throw new Error('工程原片已保留；当前没有所需胶片或相纸');
      }
      this.busy=true;this.status=doc.raw?'LibRaw · 核对新原片，当前工作仍保留':'系统色彩管理 · 核对新照片';
      if(!doc.raw){
        stagedRaster=await service.decodeSDR(doc,2_000_000,1400);
        if(!this.active||lifetime!==this.lifecycle||token!==this.revision){return;}
      }
      const result=await service.render(doc,stagedRaster,true,2_000_000,target,true);
      if(!this.active||lifetime!==this.lifecycle||token!==this.revision){return;}
      if(result.reference.byteLength>0){
        stagedOriginal=await service.toPixel({rgba:result.reference,width:result.refWidth,height:result.refHeight,encoding:result.referenceEncoding});
      }else if(stagedRaster&&!target.cropActive&&(target.manualRotation??0)===0){
        stagedOriginal=await service.toPixel(stagedRaster);
      }else{throw new Error('新原片缺少真实输入参考');}
      if(!this.active||lifetime!==this.lifecycle||token!==this.revision){return;}
      stagedOutput=await service.toPixel({rgba:result.rgba,width:result.width,height:result.height});
      if(!this.active||lifetime!==this.lifecycle||token!==this.revision){return;}
      const previous=this.document;
      // Do not release the same path or old work until candidate ownership
      // is committed. The retained camera/project store is never removed.
      this.document=doc;this.pixels=stagedRaster;this.managedLinearInput=(stagedRaster?.encoding??0)>0;
      this.showCaptures=false;this.surface=1;
      if(kind!==4){this.nativeCaptureNote='';}
      this.original=stagedOriginal;stagedOriginal=undefined;
      this.developed=stagedOutput;stagedOutput=undefined;
      this.comparing=opensOnInput(doc.retainedCapture,doc.localRecipe!==undefined||doc.portable!==undefined);
      this.holdingReference=false;this.isRaw=doc.raw;this.focusPanel=false;this.stage=0;this.panel=0;
      this.libraryReturnID=savedID;
      this.sourceName=doc.name+(doc.captureRecovered?
        (doc.captureRecoveryEvidence==='delivered-sha'?' · 中断恢复（交付原片 SHA 已核验）':
         doc.captureRecoveryEvidence==='picker-target'?' · 恢复拍摄目标（首次来源哈希缺失）':
         ' · 恢复后首次封存（旧拍摄未验证）'):(doc.retainedCapture?' · 已保全相机原片':''));
      this.applyNewRecipe(target);this.cap=doc.localPixelCeiling??12_000_000;
      this.referenceKey=referenceIdentity(this.recipe(),this.isRaw);
      const swapped=target.manualRotation===90||target.manualRotation===270;
      this.currentReferenceWidth=swapped?result.sourceHeight:result.sourceWidth;
      this.currentReferenceHeight=swapped?result.sourceWidth:result.sourceHeight;
      this.histogram=result.histogram;this.histogramIncludesFrame=(target.frameFormat??'').length>0;this.drawHistogram();
      this.renderedRecipeKey=JSON.stringify(this.recipe());
      if(doc.raw){
        this.receipt=(result.linearizationValues>0?'RAW '+result.storedBits+'bit 压扩码 / '+result.linearizationValues+' 种重建值':'RAW '+result.effectiveBits+'bit')+
          ' → '+result.processedBits+'bit · SHA-256 '+doc.sha256.substring(0,12);
      }else{
        const encoding=stagedRaster?.encoding??0;
        const space=encoding===2?'JPEG Display P3':encoding===3?'JPEG Adobe RGB':encoding===1?'JPEG sRGB':'SDR sRGB';
        this.receipt=space+' · 原片 SHA-256 '+doc.sha256.substring(0,12);
      }
      if(cameraIntentNote.length>0){this.receipt+='\n'+cameraIntentNote;}
      committed=true;this.busy=false;this.status='显影完成 · '+result.width+' × '+result.height+(doc.raw?' · RAW 代理':' · SDR');
      if(previous&&previous.path!==doc.path){try{service.discard(previous);}catch(_e){console.warn('Argentroom previous source kept');}}
    }catch(e){
      if(this.active&&lifetime===this.lifecycle&&token===this.revision){this.busy=false;this.status='读取失败，原工作未被替换：'+String(e);}
    }finally{
      if(stagedOriginal){try{await stagedOriginal.release();}catch(_e){console.warn('Argentroom candidate preview release failed');}}
      if(stagedOutput){try{await stagedOutput.release();}catch(_e){console.warn('Argentroom candidate render release failed');}}
      if(!committed&&doc&&this.document?.path!==doc.path){try{service.discard(doc);}catch(_e){console.warn('Argentroom candidate source kept');}}
      if(this.active&&lifetime===this.lifecycle){this.importing=false;this.busy=false;}
    }
  }
  private async refreshLibrary():Promise<void>{
    const service=this.studio,lifetime=this.lifecycle;
    if(!this.active||!service){return;}
    const request=++this.libraryRequest;
    try{
      const entries=await service.listCaptured();
      if(this.active&&lifetime===this.lifecycle&&request===this.libraryRequest){this.captured=entries;}
    }catch(e){if(this.active&&lifetime===this.lifecycle&&request===this.libraryRequest){this.status='暗房库读取失败：'+String(e);}}
  }
  private async showCameraOriginals(): Promise<void> {
    if(!this.active||!this.ready||this.exporting||this.importing){return;}
    this.showCaptures=false;this.surface=0;this.stopFilmSearch();this.holdingReference=false;
    await this.refreshLibrary();
  }
  private hasUnsavedWork():boolean{
    return this.document!==undefined && (this.document.localRecipe===undefined ||
      JSON.stringify(this.document.localRecipe)!==JSON.stringify(this.recipe()) ||
      (this.document.localPixelCeiling!==undefined&&this.document.localPixelCeiling!==this.cap));
  }
  private requestOpen(kind:number,id:string=''):void{
    if(!this.ready||this.exporting||this.importing||(kind===2&&this.cameraPresetSaving)){return;}
    if(this.hasUnsavedWork()){
      AlertDialog.show({title:'当前修改尚未存为工程',message:'更换照片会关闭当前工作。请先从工程面板保存，或明确放弃未保存调整。相机原片不会删除。',
        primaryButton:{value:'取消',action:()=>{}},
        secondaryButton:{value:'放弃修改并打开',action:()=>{this.open(kind,id);}}});
    }else{this.open(kind,id);}
  }
  private requestNativeCamera():void{
    if(this.cameraPresetSaving){return;}
    if(this.hasUnsavedWork()){
      AlertDialog.show({title:'当前修改尚未存为工程',message:'相机原片保留不变。请先保存当前工程，或明确继续拍摄。',
        primaryButton:{value:'取消',action:()=>{}},
        secondaryButton:{value:'继续',action:()=>{this.beginNativeCamera();}}});
    }else{this.beginNativeCamera();}
  }
  private libraryEntries():CaptureEntry[]{
    const q=this.libraryQuery.trim().toLowerCase();
    return this.captured.filter((entry:CaptureEntry)=>{
      const project=entry.id.startsWith('native:')||entry.id.startsWith('project:');
      return (this.libraryFilter===0||(this.libraryFilter===1&&project)||(this.libraryFilter===2&&!project)) &&
        (q.length===0||entry.name.toLowerCase().includes(q)||
          (entry.film!==undefined&&this.cameraPresetName(entry.film).toLowerCase().includes(q)));
    });
  }
  private async saveOriginal(): Promise<void> {
    const service = this.studio; const doc = this.document; const lifetime = this.lifecycle;
    if (!this.active || !service || !doc || this.exporting || this.importing) { return; }
    this.importing = true;
    try {
      const saved = await service.saveOriginal(doc);
      if (saved && this.active && lifetime === this.lifecycle) { this.status = '原片副本已校验保存'; }
    } catch (e) {
      if (this.active && lifetime === this.lifecycle) { this.status = '原片保存失败：' + String(e); }
    } finally {
      if (this.active && lifetime === this.lifecycle) { this.importing = false; }
    }
  }
  private async saveProject(copy:boolean=false):Promise<void>{
    const service=this.studio;const doc=this.document;const lifetime=this.lifecycle;
    if(!this.active||!service||!doc||this.importing||this.exporting){return;}
    // Capture the recipe at the explicit user action, rather than taking a
    // later live mutable slider value after an asynchronous file copy.
    const recipe=this.recipe();const cap=this.cap;
    const preview=this.currentPreviewReady()?this.developed:undefined;
    let resume=false;
    this.importing=true;this.projectSaveSource=doc;this.status='正在保存原片与显影配方';
    try{
      const project=await service.saveLocalProject(doc,recipe,cap,copy,preview);
      if(this.active&&lifetime===this.lifecycle&&this.document===doc){
        this.document=project;
        // Original import path may be a temporary staging copy; the durable
        // project now owns independent original bytes. Release obsolete
        // native proxy and this temporary source only after commit.
        resume=this.busy;
        service.cancel();this.revision++;
        service.discard(doc);this.referenceKey='';
        this.sourceName=doc.name+' · 已保存暗房工程';
        this.status=copy?'新暗房版本已保存 · 共用原片':'暗房工程已校验保存 · 原片与配方';
        if(project.localID){this.libraryReturnID='native:'+project.localID;}
        if(this.surface===0){await this.refreshLibrary();}
      }
    }catch(e){
      if(this.active&&lifetime===this.lifecycle){this.status='工程保存未完成：'+String(e);}
    }finally{
      this.projectSaveSource=undefined;
      if(this.active&&lifetime===this.lifecycle){
        this.importing=false;
        if(resume){this.schedule();}
      }
      else{service.discard(doc);}
    }
  }
  private async copyPortableOriginal(): Promise<void> {
    const service=this.studio;const doc=this.document;const lifetime=this.lifecycle;
    if (!this.active || !service || !doc?.portableID || this.exporting || this.importing) { return; }
    this.importing=true;
    try {
      if (await service.copyOriginalProject(doc) && this.active && lifetime===this.lifecycle) {
        this.status='原 Android 工程已校验保存（不含本机后续调整）';
      }
    } catch(e) {
      if (this.active && lifetime===this.lifecycle) { this.status='工程副本未完成：'+String(e); }
    } finally {
      if (this.active && lifetime===this.lifecycle) { this.importing=false; }
    }
  }
  private async copyDerivedProject():Promise<void>{
    const service=this.studio;const doc=this.document;const lifetime=this.lifecycle;
    if(!this.active||!service||!doc?.portable||this.exporting||this.importing){return;}
    if(this.busy){this.status='请等待当前构图显影完成。';return;}
    const recipe=this.recipe(),w=this.currentReferenceWidth,h=this.currentReferenceHeight;
    if(w<1||h<1){
      this.schedule();this.status='正在确认构图尺寸，完成后请再次传回。';return;
    }
    this.importing=true;
    try{
      if(await service.copyDerivedProject(doc,recipe,w,h)&&this.active&&lifetime===this.lifecycle){
        this.status='新 Android 显影版本已校验保存 · 原工程未修改';
      }
    }catch(e){
      if(this.active&&lifetime===this.lifecycle){this.status='回写未完成：'+String(e);}
    }finally{if(this.active&&lifetime===this.lifecycle){this.importing=false;}}
  }
  private currentFilm(): Film | undefined {
    return this.films.find((stock: Film) => stock.id === this.film);
  }
  private compatiblePapers(): Film[] {
    const current = this.currentFilm();
    if (!current || this.resolvedRoute()!==1) { return []; }
    return this.papers.filter((paper: Film) => !current.monochrome || paper.monochrome);
  }
  private resolvedRoute():number{
    return this.outputRoute===0?(this.currentFilm()?.group==='color_reversal'?2:1):this.outputRoute;
  }
  private canExpandPrintHighlights():boolean{
    return this.resolvedRoute()===1&&native.supportsPrintHighlightExpansion(this.film,this.paperID,this.resolvedRoute());
  }
  private chooseFilm(stock: Film): void {
    if (this.exporting) { return; }
    this.stopFilmSearch();
    const nextRoute=selectedRoute(this.recipe(),this.asProofStock(stock),this.currentFilm()?.group==='color_reversal');
    this.paperID=selectedPaper(this.paperID,this.film,this.asProofStock(stock));
    this.outputRoute=nextRoute??0;
    this.film = stock.id;
    this.schedule();
  }
  private asProofStock(stock:Film):ProofStock{
    return {id:stock.id,name:stock.name,group:stock.group,monochrome:stock.monochrome};
  }
  private canContact():boolean{
    return this.ready&&this.document!==undefined&&!this.exporting&&!this.importing&&!this.nativeCameraVisible&&!this.nativeCameraClosing;
  }
  private contactFilms():Film[]{
    const result:Film[]=[];
    for(const id of this.contactIDs){const stock=this.films.find((f:Film)=>f.id===id);if(stock){result.push(stock);}}
    return result;
  }
  private contactChoices():Film[]{
    const q=this.contactSearch.trim().toLowerCase();
    return q.length===0?this.films:this.films.filter((stock:Film)=>stock.name.toLowerCase().includes(q)||stock.id.toLowerCase().includes(q)||String(stock.iso).includes(q));
  }
  private contactProof(id:string):ContactTile|undefined{return this.contactTiles.find((tile:ContactTile)=>tile.id===id);}
  private contactSelectedName():string{return this.films.find((stock:Film)=>stock.id===this.contactStaged)?.name??'选择一张试片';}
  private beginContact():void{
    if(!this.active||!this.canContact()||this.contactVisible||this.contactClosing){return;}
    this.stopFilmSearch();this.contactDocument=this.document;this.contactBase=this.recipe();
    this.contactInterrupted=this.busy;this.contactPriorStatus=this.status;this.abort();
    this.contactIDs=proofDefaults(this.film,this.films.map((stock:Film)=>this.asProofStock(stock)));
    this.contactTiles=[];this.contactStaged=this.film;this.contactChoosing=false;this.contactVisible=true;
    this.restartContact();
  }
  private contactValid(generation:number):boolean{
    return this.active&&this.contactVisible&&!this.contactClosing&&generation===this.contactGeneration&&
      this.contactDocument===this.document&&this.contactBase!==undefined&&JSON.stringify(this.contactBase)===JSON.stringify(this.recipe());
  }
  private restartContact():void{
    if(!this.contactVisible||this.contactClosing){return;}
    const previous=this.contactTask,generation=++this.contactGeneration;
    const service=this.studio;service?.cancel();this.contactTiles=[];this.contactRunning=this.contactIDs.length>0;
    const task=this.generateContact(previous,generation);this.contactTask=task.catch(()=>{});
  }
  private async generateContact(previous:Promise<void>,generation:number):Promise<void>{
    await previous;
    const service=this.studio,doc=this.contactDocument,base=this.contactBase;
    if(!this.contactValid(generation)||!service||!doc||!base){return;}
    const stocks=this.contactFilms();
    try{
      const input=await service.contactInput(doc,base);
      for(const stock of stocks){
        if(!this.contactValid(generation)){return;}
        let bitmap:image.PixelMap|undefined=undefined;
        const variant=proofVariant(base,this.asProofStock(stock),this.currentFilm()?.group==='color_reversal');
        const route=variant.outputRoute??(stock.group==='color_reversal'?2:1);
        const paper:string=route===1?(this.papers.find((p:Film)=>p.id===variant.paperID)?.name??'默认匹配相纸'):(route===2?'直接扫描':'数字中间片 · DI');
        try{
          const result=await service.contactRender(doc,input,variant,()=>this.contactValid(generation));
          if(!this.contactValid(generation)){return;}
          bitmap=await service.toPixel({rgba:result.rgba,width:result.width,height:result.height});
          if(!this.contactValid(generation)){return;}
          const tile:ContactTile={id:stock.id,bitmap:bitmap,width:result.width,height:result.height,paper:paper};
          this.contactTiles=this.contactTiles.concat([tile]);bitmap=undefined;
        }catch(e){if(this.contactValid(generation)){
          const tile:ContactTile={id:stock.id,width:0,height:0,paper:paper,failure:String(e)};
          this.contactTiles=this.contactTiles.concat([tile]);
        }}finally{if(bitmap){await bitmap.release();}}
      }
    }catch(e){if(this.contactValid(generation)){
      this.contactTiles=stocks.map((stock:Film):ContactTile=>({id:stock.id,width:0,height:0,paper:'',failure:String(e)}));
    }}finally{if(this.contactValid(generation)){this.contactRunning=false;}}
  }
  private chooseContactStock():void{
    this.contactDraft=this.contactIDs.slice();this.contactSearch='';this.contactChoosing=true;
  }
  private toggleContactDraft(id:string):void{
    let draft=this.contactDraft.slice();
    if(draft.includes(id)){draft=draft.filter((value:string)=>value!==id);}
    else if(draft.length<6){draft.push(id);}
    this.contactDraft=draft;
  }
  private confirmContactDraft():void{
    this.contactChoosing=false;
    if(JSON.stringify(this.contactDraft)===JSON.stringify(this.contactIDs)){return;}
    this.contactIDs=this.contactDraft.slice();if(!this.contactIDs.includes(this.contactStaged)){this.contactStaged='';}
    this.restartContact();
  }
  private async leaveContact(apply:boolean=false):Promise<void>{
    if(!this.contactVisible||this.contactClosing){return;}
    const base=this.contactBase,doc=this.contactDocument,stock=apply&&this.contactProof(this.contactStaged)?.bitmap!==undefined?
      this.films.find((f:Film)=>f.id===this.contactStaged):undefined;
    this.contactClosing=true;this.contactGeneration++;const service=this.studio;service?.cancel();
    await this.contactTask;service?.releaseContactPreview();
    if(!this.active){return;}
    // Displayed maps belong to ArkUI; only unpublished stale maps above are
    // manually released. Clear the temporary proof tiles after the task ends.
    this.contactTiles=[];this.contactVisible=false;this.contactClosing=false;this.contactRunning=false;
    this.contactDocument=undefined;this.contactBase=undefined;
    if(stock&&this.foreground&&doc===this.document&&base!==undefined&&JSON.stringify(base)===JSON.stringify(this.recipe())){
      this.contactInterrupted=false;this.contactPriorStatus='';this.chooseFilm(stock);
    }else{this.resumeContactReturn();}
  }
  private resumeContactReturn():void{
    if(!this.active||!this.foreground||this.contactVisible||this.contactClosing){return;}
    if(this.contactInterrupted){this.contactInterrupted=false;this.schedule();}
    else if(this.contactPriorStatus.length>0){this.status=this.contactPriorStatus;}
    this.contactPriorStatus='';
  }
  private paperOptions(): SelectOption[] {
    let options: SelectOption[] = [{ value: '胶片原生匹配' }];
    this.compatiblePapers().forEach((paper: Film) => options.push({ value: paper.name }));
    return options;
  }
  private paperIndex(): number {
    return this.compatiblePapers().findIndex((p: Film) => p.id === this.paperID) + 1;
  }
  private stopFilmSearch(): void {
    if (this.filmSearching) {
      this.getUIContext().getFocusController().clearFocus();
      this.filmSearching = false;
    }
  }
  private filter(value: string): void {
    this.query = value;
    const q = value.trim().toLowerCase();
    this.filtered = q.length === 0 ? this.films : this.films.filter((f: Film) =>
      f.name.toLowerCase().includes(q) || f.id.toLowerCase().includes(q) || String(f.iso).includes(q));
  }
  private schedule(): void {
    if (this.importing || !this.active || !this.document || !this.studio || this.exporting || this.contactVisible || this.contactClosing) { return; }
    this.studio.cancel();
    if (this.debounce >= 0) { clearTimeout(this.debounce); }
    const token = ++this.revision;
    this.busy = true; this.status = '光谱显影 · ' + (this.fast ? 'Fast' : 'Exact');
    this.debounce = setTimeout(() => { this.debounce = -1; this.renderPreview(token); }, 160);
  }
  private async renderPreview(token: number): Promise<void> {
    const doc = this.document;
    const service = this.studio;
    if (!this.active || !doc || !service || token !== this.revision) { return; }
    let output: image.PixelMap | undefined;
    let reference: image.PixelMap | undefined;
    try {
      const target=this.recipe();
      const refKey=referenceIdentity(target,doc.raw);
      const needReference=this.original===undefined||this.referenceKey!==refKey;
      const r = await service.render(doc, this.pixels, true, 2_000_000, target, needReference);
      if (!this.active || token !== this.revision) { return; }
      output = await service.toPixel({ rgba: r.rgba, width: r.width, height: r.height });
      if (!this.active || token !== this.revision) { return; }
      if (needReference) {
        if(r.reference.byteLength===0){throw new Error('缺少与当前构图匹配的输入参考');}
        reference = await service.toPixel({ rgba:r.reference,width:r.refWidth,height:r.refHeight,encoding:r.referenceEncoding });
      }
      if (!this.active || token !== this.revision) { return; }
      this.developed = output; output = undefined;
      this.renderedRecipeKey=JSON.stringify(target);
      const swapped=target.manualRotation===90||target.manualRotation===270;
      this.currentReferenceWidth=swapped?r.sourceHeight:r.sourceWidth;
      this.currentReferenceHeight=swapped?r.sourceWidth:r.sourceHeight;
      this.histogram=r.histogram;this.histogramIncludesFrame=(target.frameFormat??'').length>0;
      this.drawHistogram();
      if (reference) { this.original = reference;reference=undefined;this.referenceKey=refKey; }
      if (doc.raw) {
        this.receipt = (r.linearizationValues>0?'RAW '+r.storedBits+'bit 压扩码 / '+r.linearizationValues+' 种重建值':'RAW '+r.effectiveBits+'bit')
          +' → '+r.processedBits+'bit · SHA-256 '+doc.sha256.substring(0,12);
      }
      this.status = '显影完成 · ' + r.width + ' × ' + r.height + (doc.raw ? ' · RAW 代理' : ' · SDR');
      this.busy = false;
    } catch (e) {
      if (this.active && token === this.revision) { this.busy = false; this.status = '显影失败：' + String(e); }
    } finally {
      // Only undisplayed, superseded maps are manually released.
      if (output) { await output.release(); }
      if (reference) { await reference.release(); }
    }
  }
  private async exportPhoto(): Promise<void> {
    const doc = this.document; const service = this.studio;
    if (!this.active || !doc || !service || this.exporting || this.importing) { return; }
    if(!this.currentPreviewReady()){this.schedule();this.status='正在更新当前配方的显影预览，请完成后出片';return;}
    const lifetime = this.lifecycle; const token = ++this.revision;
    this.exporting = true; this.exportCommitting = false; this.busy = true;
    service.cancel();
    if (this.debounce >= 0) { clearTimeout(this.debounce); this.debounce = -1; }
    try {
      this.status = doc.raw ? 'LibRaw · 完整解码（非代理）' : '读取完整出片尺寸';
      const result = await service.render(doc, undefined, false, this.cap, this.recipe(), false);
      if (!this.active || token !== this.revision) { return; }
      // Once the platform encoder and user-authorised album transaction begin,
      // do not pretend cancellation can roll back a committed external photo.
      this.exportCommitting = true;
      await service.saveToGallery(result, (stage: string) => {
        if (this.active && lifetime === this.lifecycle) {
          this.status = stage + ' · ' + result.width + ' × ' + result.height;
        }
      });
      if (this.active && lifetime === this.lifecycle) { this.status = '已保存到相册 · ' + result.width + ' × ' + result.height; }
    } catch (e) {
      if (this.active && lifetime === this.lifecycle && token === this.revision) { this.status = '出片未完成：' + String(e); }
    } finally {
      if (this.active && lifetime === this.lifecycle) {
        if (token !== this.revision && !this.exportCommitting) { this.status = '已取消出片'; }
        this.exporting = false; this.exportCommitting = false; this.busy = false;
      }
    }
  }
  private abort(): void {
    if (this.exportCommitting) { return; }
    this.revision++;
    if (this.debounce >= 0) { clearTimeout(this.debounce); this.debounce = -1; }
    this.studio?.cancel();
    if (this.exporting) { this.status = '正在停止出片'; }
    else { this.busy = false; this.status = '已暂停显影'; }
  }
  private viewport():StudioViewport {
    return studioViewport(this.viewportWidth,this.viewportHeight,this.filmSearching);
  }
  private useThreeColumns():boolean{
    return this.viewport().threeColumn&&this.textScale<1.5;
  }
  private selectPanel(value:number):void {
    if(value!==0){this.stopFilmSearch();}
    this.panel=value;this.focusPanel=false;
  }
  @Builder
  private DocumentDetails(){
    Scroll(){
      Column({space:12}){
        Text('工程与原片').fontSize(23).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
        Text(this.importing?this.status:(this.hasUnsavedWork()?'配方尚未保存':this.status))
          .fontSize(14).fontColor(this.accent).width('100%')
        if(!this.importing&&this.hasUnsavedWork()){Text(this.status).fontSize(13).fontColor('#D5CFC5')}
        if(this.sourceName.length>0){Text(this.sourceName).fontSize(14).fontColor('#F4F0EA').copyOption(CopyOptions.LocalDevice)}
        if(this.nativeCaptureNote.length>0){Text(this.nativeCaptureNote).fontSize(13).fontColor(this.accent)}
        if(this.receipt.length>0){Text(this.receipt).fontSize(13).fontColor('#D5CFC5').copyOption(CopyOptions.LocalDevice)}
        if (this.document?.portableNote) {
          Text(this.document?.portableNote ?? '').fontSize(13).fontColor(this.accent)
          if(this.document?.portable){
            Button('复制原 Android 工程').height(44).width('100%').backgroundColor('#35302B')
              .enabled(!this.exporting && !this.importing).onClick(()=>this.copyPortableOriginal())
            Button('传回 Android · 新显影版本').height(44).width('100%').backgroundColor('#35302B')
              .enabled(!this.exporting&&!this.importing&&!this.busy).onClick(()=>this.copyDerivedProject())
            Text('可回写支持的曝光、影调、光晕、颗粒、白平衡、构图、胶片、相纸和工艺；未适配的高级路线不改写，原 Android 工程独立保留。')
              .fontSize(12).fontColor('#AAA49B')
          }
        }
        if(this.document){
          Button(this.document?.localID?'更新工程':'保存暗房工程').height(48).width('100%')
            .backgroundColor(this.accent).fontColor('#211A13')
            .enabled(!this.exporting&&!this.importing).onClick(()=>this.saveProject())
          if(this.document?.localID){
            Button('另存版本').height(44).width('100%').backgroundColor('#35302B')
              .enabled(!this.exporting&&!this.importing).onClick(()=>this.saveProject(true))
          }
          Button('保存原片副本').height(44).width('100%').backgroundColor('#35302B')
            .enabled(!this.exporting&&!this.importing).onClick(()=>this.saveOriginal())
        }
        Button('完成').height(48).width('100%').backgroundColor('#35302B').onClick(()=>{this.showDocumentDetails=false;})
      }.padding(18).width('100%').alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%').backgroundColor(this.card)
  }
  @Builder
  private Canvas() {
    Column({ space: 10 }) {
      if(this.original || this.developed){
        Row({space:5}){
          Text(this.comparing||this.holdingReference||!this.developed?'输入参考':(this.currentPreviewReady()?'光谱显影':'上一版显影')).fontSize(12).fontColor('#AAA49B').layoutWeight(1)
          Button(this.comparing?'查看显影':'查看原图').fontSize(12).height(44).backgroundColor(this.card).fontColor(this.accent)
            .onClick(()=>{this.comparing=!this.comparing;})
            .accessibilityText(this.comparing?'当前原片，切换显影照片':'当前显影，切换输入参考')
        }.width('100%')
      }
      Stack() {
        if ((this.comparing||this.holdingReference) && this.original) {
          Image(this.original).width('100%').height('100%').objectFit(ImageFit.Contain)
            .accessibilityText(this.isRaw ? '实际线性 RAW 参考' : '原始照片')
        } else if (this.developed) {
          Image(this.developed).width('100%').height('100%').objectFit(ImageFit.Contain)
            .accessibilityText(this.currentPreviewReady()?'实际光谱显影结果':'上一版显影，当前参数尚未完成')
        } else if (this.original) {
          Image(this.original).width('100%').height('100%').objectFit(ImageFit.Contain)
        } else {
          Column({ space: 16 }) {
            Text('ARGENTROOM').fontSize(15).fontColor(this.accent).letterSpacing(5)
            Text('让光成为记忆').fontSize(27).fontColor('#F4F0EA').fontWeight(FontWeight.Medium)
            Text('原始光谱 · 底片 · 印相').fontSize(14).fontColor('#AAA49B')
            Button('从文件导入 RAW').backgroundColor(this.accent).fontColor('#211A13')
              .enabled(this.ready && !this.importing).onClick(() => this.requestOpen(1))
          }.padding(20).alignItems(HorizontalAlign.Center)
        }
      }.backgroundColor('#050505').clip(true).layoutWeight(1).width('100%')
        .gesture(LongPressGesture({repeat:false,duration:280})
          .onAction(()=>{if(this.original){this.holdingReference=true;}})
          .onActionEnd(()=>{this.holdingReference=false;})
          .onActionCancel(()=>{this.holdingReference=false;}))
      Column({space:4}) {
        Row({space:6}) {
          if (this.busy) { LoadingProgress().width(20).height(20).color(this.accent); }
          Text(this.status).fontSize(12).fontColor('#F4F0EA').layoutWeight(1).maxLines(2)
          if (this.busy && !this.exportCommitting) {
            Button('取消').fontSize(12).height(44).backgroundColor('#35302B').onClick(() => this.abort());
          }else if(this.document&&!this.currentPreviewReady()&&!this.importing){
            Button('重新显影').fontSize(12).height(44).backgroundColor('#35302B').onClick(()=>this.schedule());
          }
        }.width('100%')
        if(this.surface===2&&!this.viewport().compactLandscape&&this.sourceName.length>0){
          Text(this.sourceName).fontSize(11).fontColor('#BBB5AB').maxLines(1)
            .textOverflow({overflow:TextOverflow.Ellipsis})
        }
      }.alignItems(HorizontalAlign.Start).padding(4).width('100%')
    }.width('100%').height('100%').padding(4)
  }
  private showNote(stock:Film):void {
    this.stopFilmSearch();
    this.stockInfo=stock;
    this.showStockInfo=true;
  }
  private noteBasis(basis:string):string{
    switch(basis){
      case 'family':return '系列参考 · 非单款实测';
      case 'process':return '工艺参考 · 非原厂片基';
      case 'variant':return '衍生版本 · 不是独立厂牌';
      case 'lab':return '实验室拟合 · 尚非实测还原';
      default:return '历史胶片资料';
    }
  }
  @Builder
  private StockNotes(){
    Scroll(){
      Column({space:17}){
        if(this.stockInfo){
          if(this.stockInfo.cover){
            Image(filmCover(this.stockInfo.id)).width('100%').height(82).objectFit(ImageFit.Contain)
              .accessibilityLevel('no')
          }
          Text(this.stockInfo.name).fontSize(27).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
          if(this.stockInfo.iso>0){Text('ISO '+this.stockInfo.iso).fontSize(14).fontColor('#AAA49B')}
          Text(this.noteBasis(this.stockInfo.note.basis)).fontSize(13).fontColor(this.accent)
          Text(this.stockInfo.note.zh).fontSize(17).fontColor('#F4F0EA')
          Text(this.stockInfo.note.en).fontSize(14).fontColor('#C2BAB0')
          Divider().color('#544D43')
          Text('资料来源').fontSize(12).fontColor('#AAA49B')
          Text(this.stockInfo.note.title).fontSize(15).fontColor('#F4F0EA')
          Text(this.stockInfo.note.url).fontSize(12).fontColor(this.accent).copyOption(CopyOptions.LocalDevice)
          Text('仅用于了解资料与历史，不代表光谱模拟已经过实物色彩校准。').fontSize(12).fontColor('#AAA49B')
        }
        Button('完成').height(48).width('100%').backgroundColor(this.accent).fontColor('#211A13')
          .onClick(()=>{this.showStockInfo=false;})
      }.alignItems(HorizontalAlign.Start).width('100%').padding(22)
    }.width('100%').height('100%').backgroundColor(this.card)
  }
  @Builder
  private StockCard(stock: Film) {
    Column({ space: 1 }) {
      Column({space:5}){
        if (stock.cover) {
          Image(filmCover(stock.id)).width('100%').height(40).objectFit(ImageFit.Contain)
            .accessibilityLevel('no')
        } else {
          Text(stock.experimental ? 'FILM LAB' : 'FILM').fontSize(11).fontColor(this.accent).letterSpacing(2)
            .height(36)
        }
        Text(stock.name).fontSize(13).fontColor('#F4F0EA').fontWeight(FontWeight.Medium).maxLines(2)
      }.alignItems(HorizontalAlign.Start).width('100%').accessibilityText(stock.name + (this.film === stock.id ? ' 已选择' : ''))
        .onClick(() => { this.chooseFilm(stock); })
      Row({space:2}) {
        Row({space:3}){
          Text(stock.iso > 0 ? 'ISO ' + stock.iso : '光谱').fontSize(10).fontColor('#AAA49B')
          if (stock.experimental) { Text('LAB').fontColor(this.accent).fontSize(9); }
          if (this.film === stock.id) { Text('✓').fontColor(this.accent).fontSize(12); }
        }.layoutWeight(1).height(44).onClick(()=>{this.chooseFilm(stock);})
        Button('ⓘ').width(44).height(44).fontSize(18).fontColor('#C2BAB0')
          .backgroundColor('transparent').accessibilityText(stock.name+' · 资料')
          .onClick(()=>{this.showNote(stock);})
      }.width('100%')
    }.alignItems(HorizontalAlign.Start).padding(8)
      .backgroundColor(this.film === stock.id ? '#483522' : '#2A2723')
      .border({ width: this.film === stock.id ? 1 : 0, color: this.accent }).borderRadius(15)
  }
  @Builder
  private Shelf(vertical: boolean) {
    Column({ space: 10 }) {
      Row() {
        Text('胶片库').fontColor('#F4F0EA').fontSize(17).fontWeight(FontWeight.Medium)
        Blank()
        Text(this.filtered.length + ' STOCKS').fontSize(10).fontColor(this.accent).letterSpacing(1)
        Button('试片').fontSize(12).height(44).fontColor(this.accent).backgroundColor('#35302B')
          .enabled(this.canContact()&&!this.contactVisible&&!this.contactClosing).onClick(()=>this.beginContact())
          .accessibilityText('真实胶片试片对比')
      }.width('100%')
      Row({ space: 8 }) {
        TextInput({ placeholder: '搜索胶片 / ISO', text: this.query }).fontSize(14)
          .backgroundColor('#2B2824').fontColor('#F4F0EA').height(44).borderRadius(14)
          .layoutWeight(1).onChange((q: string) => this.filter(q))
          .onFocus(() => { this.filmSearching = true; }).onBlur(() => { this.filmSearching = false; })
        if (this.filmSearching) {
          Button('完成').fontSize(13).height(44).backgroundColor('#35302B')
            .onClick(() => this.stopFilmSearch())
        }
      }.width('100%')
      if (vertical) {
        List({ space: 8 }) {
          ForEach(this.filtered, (stock: Film) => { ListItem() { this.StockCard(stock); }.width('100%'); }, (stock: Film) => stock.id)
        }.layoutWeight(1).width('100%').cachedCount(4)
      } else {
        List({ space: 8 }) {
          ForEach(this.filtered, (stock: Film) => { ListItem() { this.StockCard(stock); }.width(144); }, (stock: Film) => stock.id)
        }.listDirection(Axis.Horizontal).height(137).width('100%').cachedCount(4)
      }
    }.padding(12).backgroundColor(this.card).borderRadius(23).width('100%')
  }
  @Builder
  private Dial(label: string, value: number, min: number, max: number, update: (value: number) => void) {
    Column({ space: 4 }) {
      Row() {
        Text(label).fontSize(13).fontColor('#F4F0EA')
        Blank()
        Text(value.toFixed(2)).fontSize(12).fontColor(this.accent)
      }.width('100%')
      Slider({ value: value, min: min, max: max, step: max - min > 50 ? 1 : 0.05, style: SliderStyle.OutSet })
        .selectedColor(this.accent).trackColor('#49413A')
        .accessibilityText(label).enabled(!this.exporting)
        .onChange((v: number, mode: SliderChangeMode) => {
          update(v);
          this.schedule();
        })
    }
  }
  private developmentAvailable(family:number):boolean{
    return this.ready&&native.supportsDevelopment(this.film,this.paperID,this.resolvedRoute(),family);
  }
  private developmentValue(family:number):number{return family===0?this.filmDevelopment:this.printDevelopment;}
  private developmentLabel(seconds:number):string{
    const mins=Math.floor(seconds/60),secs=seconds%60;
    return String(mins)+':'+String(secs).padStart(2,'0');
  }
  private developmentChoices(family:number):number[]{return native.developmentChoices(family);}
  private developmentLabels(family:number):SelectOption[]{
    return this.developmentChoices(family).map((v:number,i:number):SelectOption=>({value:this.developmentLabel(v)+(i===2?' · 标准':'')}));
  }
  private developmentIndex(family:number):number {
    const seconds=this.developmentValue(family);
    return seconds===0?2:Math.max(0,this.developmentChoices(family).indexOf(seconds));
  }
  @Builder
  private DevelopmentClock(family:number){
    Column({space:6}){
      Row(){
        Text(family===0?'Double-X · D-96':'银盐印片 2302 · D-97').fontSize(13).fontColor('#F4F0EA')
        Blank()
        Text(this.developmentLabel(this.developmentChoices(family)[this.developmentIndex(family)]))
          .fontSize(12).fontColor(this.accent)
      }.width('100%')
      if(this.developmentAvailable(family)){
        Select(this.developmentLabels(family)).selected(this.developmentIndex(family))
          .accessibilityText(family===0?'底片冲洗时间':'印片冲洗时间')
          .onSelect((i:number)=>{
            if(!this.developmentAvailable(family)||i<0||i>=5){return;}
            const time=i===2?0:this.developmentChoices(family)[i];
            this.developmentExplicit=true;
            if(family===0){this.filmDevelopment=time;}else{this.printDevelopment=time;}
            this.schedule();
          })
      }else if(this.developmentValue(family)!==0){
        Text(family===0?'当前底片不使用此时钟，设置仅保留。':'当前相纸或扫描路线不使用此时钟，设置仅保留。')
          .fontSize(12).fontColor('#AAA49B')
      }
    }.width('100%')
  }
  @Builder
  private DevelopmentPanel(){
    if(this.developmentAvailable(0)||this.developmentAvailable(1)||this.filmDevelopment!==0||this.printDevelopment!==0){
      Column({space:8}){
        Row(){
          Text('冲洗工艺').fontSize(15).fontColor('#F4F0EA');Blank()
          Text(this.developmentAvailable(0)||this.developmentAvailable(1)?'离散拟合列':'休眠')
            .fontSize(12).fontColor(this.accent)
          Button(this.showDevelopment?'收起':'展开').fontSize(12).height(36)
            .backgroundColor('#35302B').accessibilityText('冲洗工艺面板')
            .onClick(()=>{this.showDevelopment=!this.showDevelopment;})
        }.width('100%')
        if(this.showDevelopment){
          Text('Film Lab · 21 °C · 实验性光谱模型，每个时间使用独立感光拟合曲线，不插值。')
            .fontSize(12).fontColor('#AAA49B')
          if(this.developmentAvailable(0)||this.filmDevelopment!==0){this.DevelopmentClock(0)}
          if(this.developmentAvailable(1)||this.printDevelopment!==0){this.DevelopmentClock(1)}
        }
      }.padding(10).width('100%').backgroundColor('#292724').borderRadius(12)
    }
  }
  @Builder
  private ToneCoordinate(label:string,value:number,low:number,high:number,axis:number){
    Column({space:4}){
      Row(){
        Text(label).fontSize(13).fontColor('#F4F0EA');Blank()
        Text(value.toFixed(3)).fontSize(12).fontColor(this.accent)
      }.width('100%')
      Slider({value:value,min:low,max:high,step:Math.min(0.005,high-low),style:SliderStyle.OutSet})
        .selectedColor(this.accent).trackColor('#49413A').accessibilityText(label).enabled(!this.exporting)
        .onChange((v:number)=>{this.editTonePoint(axis,v);this.schedule();})
    }
  }
  private copyTone(c:NativeToneCurve):NativeToneCurve{
    const copy=(p:number[][]):number[][]=>p.map((point:number[])=>[point[0],point[1]]);
    return {active:c.active,contrast:c.contrast,master:copy(c.master),red:copy(c.red),green:copy(c.green),blue:copy(c.blue)};
  }
  private rawTonePoints():number[][]{
    if(this.toneChannel===1){return this.tone.red;}
    if(this.toneChannel===2){return this.tone.green;}
    if(this.toneChannel===3){return this.tone.blue;}
    return this.tone.master;
  }
  private tonePoints():number[][]{
    const raw=this.rawTonePoints();
    return raw.length===0?[[0,0],[1,1]]:raw.map((p:number[])=>[p[0],p[1]]);
  }
  private toneIndex():number{return Math.max(0,Math.min(this.toneSelected,this.tonePoints().length-1));}
  private toneHasSettings():boolean{
    return this.tone.contrast!==0||this.tone.master.length>0||this.tone.red.length>0||this.tone.green.length>0||this.tone.blue.length>0;
  }
  private setTone(c:NativeToneCurve):void{
    this.toneExplicit=true;this.tone=c;this.drawToneCurve();
  }
  private setTonePoints(p:number[][]):void{
    const next=this.copyTone(this.tone);
    if(this.toneChannel===1){next.red=p;}
    else if(this.toneChannel===2){next.green=p;}
    else if(this.toneChannel===3){next.blue=p;}
    else{next.master=p;}
    this.setTone(next);
  }
  private editTonePoint(axis:number,value:number):void{
    const p=this.tonePoints(),i=this.toneIndex();p[i][axis]=value;this.setTonePoints(p);
  }
  private tonePointLow():number{
    const p=this.tonePoints(),i=this.toneIndex();
    return i===0?0:Math.min(p[i][0],p[i-1][0]+0.00002);
  }
  private tonePointHigh():number{
    const p=this.tonePoints(),i=this.toneIndex();
    return i===p.length-1?1:Math.max(p[i][0],p[i+1][0]-0.00002);
  }
  private addTonePoint():void{
    const p=this.tonePoints();if(p.length>=16){return;}
    if(p.length===1){
      const i=p[0][0]<0.5?1:0;
      p.splice(i,0,[i,i]);this.toneSelected=i;this.setTonePoints(p);this.schedule();return;
    }
    let gap=0;
    for(let i=1;i<p.length-1;i++){if(p[i+1][0]-p[i][0]>p[gap+1][0]-p[gap][0]){gap=i;}}
    if(p[gap+1][0]-p[gap][0]<0.00006){return;}
    const x=(p[gap][0]+p[gap+1][0])/2;
    const graph=native.sampleToneCurve(this.tone,this.toneChannel,false,256);
    const v=x*255,lo=Math.floor(v),hi=Math.min(255,lo+1);
    const y=graph.length===256?graph[lo]+(graph[hi]-graph[lo])*(v-lo):x;
    p.splice(gap+1,0,[x,y]);this.toneSelected=gap+1;this.setTonePoints(p);this.schedule();
  }
  private removeTonePoint():void{
    const p=this.tonePoints(),i=this.toneIndex();
    if(this.rawTonePoints().length===0||p.length<=2||i===0||i===p.length-1){return;}
    p.splice(i,1);this.toneSelected=i-1;this.setTonePoints(p);this.schedule();
  }
  private drawToneCurve():void{
    if(!this.toneCanvasReady){return;}
    const ctx=this.toneContext,w=ctx.width,h=ctx.height;
    if(w<=24||h<=24){return;}
    const xx=(x:number):number=>12+(w-24)*x;
    const yy=(y:number):number=>12+(h-24)*(1-y);
    ctx.clearRect(0,0,w,h);ctx.strokeStyle='#4A4640';ctx.lineWidth=0.65;
    for(let i=0;i<=4;i++){
      const v=i/4;
      ctx.beginPath();ctx.moveTo(xx(v),yy(0));ctx.lineTo(xx(v),yy(1));
      ctx.moveTo(xx(0),yy(v));ctx.lineTo(xx(1),yy(v));ctx.stroke();
    }
    ctx.strokeStyle='#79736B';ctx.beginPath();ctx.moveTo(xx(0),yy(0));ctx.lineTo(xx(1),yy(1));ctx.stroke();
    const colors:string[]=[this.accent,'#EE7776','#80CC8D','#8BAEFF'];const color=colors[this.toneChannel];
    const plot=(samples:number[],ink:string,width:number):void=>{
      if(samples.length<2){return;}
      ctx.strokeStyle=ink;ctx.lineWidth=width;ctx.beginPath();
      for(let i=0;i<samples.length;i++){
        if(i===0){ctx.moveTo(xx(0),yy(samples[i]));}
        else{ctx.lineTo(xx(i/(samples.length-1)),yy(samples[i]));}
      }
      ctx.stroke();
    }
    if(this.toneChannel===0&&this.tone.active&&this.tone.contrast!==0){
      plot(native.sampleToneCurve(this.tone,0,true,128),'#80746B',1);
    }
    plot(native.sampleToneCurve(this.tone,this.toneChannel,false,128),color,2);
    const points=this.tonePoints();
    for(let i=0;i<points.length;i++){
      const radius=i===this.toneIndex()?5:3;ctx.fillStyle=color;ctx.beginPath();
      ctx.arc(xx(points[i][0]),yy(points[i][1]),radius,0,Math.PI*2);ctx.fill();
    }
  }
  @Builder
  private TonePanel(){
    Column({space:8}){
      Row(){
        Text('反差与曲线').fontSize(15).fontColor('#F4F0EA')
        Blank()
        Text(this.tone.active?'启用':this.toneHasSettings()?'休眠':'中性').fontSize(12).fontColor(this.accent)
        Button(this.showTone?'收起':'展开').height(36).fontSize(12)
          .backgroundColor('#35302B').accessibilityText('反差与曲线面板')
          .onClick(()=>{this.showTone=!this.showTone;})
      }.width('100%')
      if(this.showTone){
        Text('真实扫描曲线：对比度先于主曲线，再按RGB通道处理。灰色辅助线为有效主曲线。不改变原片。')
          .fontSize(12).fontColor('#AAA49B')
        Row(){
          Text('启用扫描曲线').fontSize(14).fontColor('#F4F0EA');Blank()
          Toggle({type:ToggleType.Switch,isOn:this.tone.active}).selectedColor(this.accent)
            .accessibilityText('启用扫描曲线').onChange((v:boolean)=>{
              const next=this.copyTone(this.tone);next.active=v;this.setTone(next);this.schedule();
            })
        }.width('100%')
        this.Dial('对比度',this.tone.contrast,-100,100,(v:number)=>{
          const next=this.copyTone(this.tone);next.contrast=v;if(v!==0){next.active=true;}this.setTone(next);
        })
        Select(this.toneLabels).selected(this.toneChannel).accessibilityText('曲线通道')
          .onSelect((i:number)=>{this.toneChannel=i;this.toneSelected=0;this.drawToneCurve();})
        Canvas(this.toneContext).width('100%').height(148).backgroundColor('#141312').borderRadius(8)
          .onReady(()=>{this.toneCanvasReady=true;this.drawToneCurve();})
          .onAreaChange(()=>{this.drawToneCurve();})
          .onDisAppear(()=>{this.toneCanvasReady=false;}).accessibilityText('扫描曲线图，使用下方控制点调整')
        Scroll(){
          Row({space:5}){
            ForEach(this.tonePoints(),(point:number[],i:number)=>{
              Button(String(i+1)).height(44).width(44).fontSize(13)
                .backgroundColor(i===this.toneIndex()?'#6B5650':'#35302B')
                .accessibilityText('曲线控制点 '+String(i+1))
                .onClick(()=>{this.toneSelected=i;this.drawToneCurve();})
            },(point:number[],i:number)=>String(i))
          }
        }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
        if(this.tonePointLow()<this.tonePointHigh()){
          this.ToneCoordinate('输入',this.tonePoints()[this.toneIndex()][0],this.tonePointLow(),this.tonePointHigh(),0)
        }
        this.ToneCoordinate('输出',this.tonePoints()[this.toneIndex()][1],0,1,1)
        Row({space:6}){
          Button('添加点').fontSize(12).height(42).enabled(this.tonePoints().length<16).backgroundColor('#35302B')
            .onClick(()=>this.addTonePoint())
          Button('移除点').fontSize(12).height(42)
            .enabled(this.tonePoints().length>2&&this.toneIndex()>0&&this.toneIndex()<this.tonePoints().length-1)
            .backgroundColor('#35302B').onClick(()=>this.removeTonePoint())
        }
        Button('重置当前通道').fontSize(12).height(42).backgroundColor('#35302B')
          .onClick(()=>{this.toneSelected=0;this.setTonePoints([]);this.schedule();})
        if(!this.tone.active&&this.toneHasSettings()){
          Text('当前曲线休眠。所有数值与节点仍保存在配方中。').fontSize(12).fontColor('#AAA49B')
        }
      }
    }.padding(10).width('100%').backgroundColor('#292724').borderRadius(12)
  }
  private histogramPercent(count:number,samples:number):string{
    return (samples>0?count*100/samples:0).toFixed(1)+'%';
  }
  private drawHistogram():void{
    if(!this.histogramCanvasReady){return;}
    const h=this.histogram;const ctx=this.histogramContext;
    const w=ctx.width,height=ctx.height;
    if(!h||w<=0||height<=0){return;}
    let peak=1;
    for(let channel of [h.red,h.green,h.blue,h.luma]){
      for(let value of channel){peak=Math.max(peak,value);}
    }
    ctx.clearRect(0,0,w,height);
    ctx.strokeStyle='#3D3A35';ctx.lineWidth=0.5;
    for(let i=1;i<4;i++){
      ctx.beginPath();ctx.moveTo(w*i/4,0);ctx.lineTo(w*i/4,height);ctx.stroke();
    }
    const draw=(values:number[],color:string,fill:boolean):void=>{
      if(values.length!==64){return;}
      ctx.beginPath();
      for(let i=0;i<64;i++){
        const x=w*i/63,y=height*(1-values[i]/peak);
        if(i===0){ctx.moveTo(x,y);}else{ctx.lineTo(x,y);}
      }
      if(fill){
        ctx.lineTo(w,height);ctx.lineTo(0,height);ctx.closePath();
        ctx.fillStyle=color;ctx.fill();
      }else{ctx.strokeStyle=color;ctx.lineWidth=1;ctx.stroke();}
    };
    draw(h.luma,'rgba(255,255,255,0.2)',true);
    draw(h.red,'#F06A69',false);draw(h.green,'#59D88A',false);draw(h.blue,'#659BFF',false);
  }
  @Builder
  private HistogramPanel(){
    if(this.histogram){
      Column({space:7}){
        Row(){
          Text('成片直方图').fontSize(15).fontColor('#F4F0EA').fontWeight(FontWeight.Medium)
          Blank()
          Text('RGB / LUMA').fontSize(10).fontColor('#AAA49B')
        }.width('100%')
        Canvas(this.histogramContext).width('100%').height(82).backgroundColor('#121110').borderRadius(8)
          .onReady(()=>{this.histogramCanvasReady=true;this.drawHistogram();})
          .onDisAppear(()=>{this.histogramCanvasReady=false;}).accessibilityText('真实成片显影预览的RGB和亮度分布')
        Row(){
          Text('近黑 '+this.histogramPercent(this.histogram.nearBlack,this.histogram.samples)).fontSize(11).fontColor('#AAA49B')
          Blank()
          Text('近白 '+this.histogramPercent(this.histogram.nearWhite,this.histogram.samples)).fontSize(11).fontColor('#AAA49B')
        }.width('100%')
        Text('任一高值通道 '+this.histogramPercent(this.histogram.anyHighChannel,this.histogram.samples)+
          ' · 显影SDR预览'+(this.histogramIncludesFrame?'含片边':'')+' · 非RAW传感器警示')
          .fontSize(11).fontColor('#AAA49B').width('100%')
      }.width('100%').padding(10).backgroundColor('#2B2723').borderRadius(12)
    }
  }
  private rotateClockwise():void{
    if(!this.document||this.exporting||this.importing){return;}
    this.rotationExplicit=true;
    this.manualRotation=(this.manualRotation+90)%360;
    // Disallow stale geometry if this preview is cancelled or fails.
    this.currentReferenceWidth=0;this.currentReferenceHeight=0;
    if(this.cropActive){
      const x=this.cropCenterX,y=this.cropCenterY,sx=this.cropSizeX,sy=this.cropSizeY;
      this.cropCenterX=1-y;this.cropCenterY=x;this.cropSizeX=sy;this.cropSizeY=sx;
    }
    this.schedule();
  }
  @Builder
  private Inspector() {
    Column({space:6}){
      Scroll(){
        Row({space:4}){
          ForEach(['曝光','构图','冲洗','印放','色彩'],(label:string,index:number)=>{
            Button(label).height(44).fontSize(14).fontWeight(FontWeight.Medium)
              .fontColor(this.stage===index?this.accent:'#F4F0EA').backgroundColor(this.stage===index?'#3B3022':'#211F1C')
              .accessibilityText(label+(this.stage===index?'，已选择':'')).onClick(()=>{this.stage=index;})
          },(label:string)=>label)
        }.padding({left:6,right:6})
      }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
      Scroll() {
        Column({space:13}){
          if(this.stage===0) {
        this.HistogramPanel()
        if (this.isRaw) {
          Row() {
            Text('传感器白平衡').fontSize(15).fontColor('#F4F0EA')
            Blank()
            Text('RAW INPUT').fontSize(10).fontColor(this.accent)
          }
          Select(this.rawBalanceLabels).selected(this.rawWhiteBalance).accessibilityText('传感器白平衡')
            .enabled(!this.exporting).onSelect((index: number) => { this.rawWhiteBalance=index; this.schedule(); })
          if (this.rawWhiteBalance === 3) {
            this.Dial('色温 · K',this.rawTemperature,1000,12000,(v:number)=>{this.rawTemperature=v;})
            this.Dial('色调 · 绿色倍率',this.rawTint,0.2,1.8,(v:number)=>{this.rawTint=v;})
          }
          Text(this.rawWhiteBalance === 4 ?
            '仅符合室内双光源标定条件的 DNG 生效；否则保留随拍摄结果。' :
            '仅重新解码真实 RAW。原图比较保留随拍摄基准，不重复处理 JPEG。')
            .fontSize(12).fontColor('#AAA49B')
        }
        this.Dial('底片曝光 · EV', this.filmEV, -4, 4, (v: number) => { this.filmEV = v; })
        this.Dial('高光', this.highlights, -100, 100, (v: number) => { this.highlights = v; })
        this.Dial('阴影', this.shadows, -100, 100, (v: number) => { this.shadows = v; })
        this.Dial('白场', this.whites, -100, 100, (v: number) => { this.whites = v; })
        this.Dial('黑场', this.blacks, -100, 100, (v: number) => { this.blacks = v; })
        Row() {
          Text('自动测光').fontSize(14).fontColor('#F4F0EA')
          Blank()
          Toggle({ type: ToggleType.Switch, isOn: this.autoExposure }).selectedColor(this.accent)
            .onChange((v: boolean) => { this.autoExposure = v; this.schedule(); })
        }
          }
          else if(this.stage===1) {
        Row() {
          Button('旋转 90°').fontSize(15).height(44).backgroundColor('#303032')
            .fontColor('#F4F0EA').enabled(this.document!==undefined&&!this.exporting&&!this.importing)
            .accessibilityText('顺时针旋转九十度').onClick(()=>this.rotateClockwise())
          Blank()
          Text(String(this.manualRotation)+'°').fontSize(13).fontColor('#AAA49B')
        }.width('100%')
        Row() {
          Text('非破坏式裁切').fontSize(15).fontColor('#F4F0EA')
          Blank()
          Toggle({type:ToggleType.Switch,isOn:this.cropActive}).selectedColor(this.accent)
            .onChange((v:boolean)=>{this.cropActive=v;this.schedule();})
        }
        if (this.cropActive) {
          this.Dial('横向中心',this.cropCenterX,0,1,(v:number)=>{this.cropCenterX=v;})
          this.Dial('纵向中心',this.cropCenterY,0,1,(v:number)=>{this.cropCenterY=v;})
          this.Dial('横向范围',this.cropSizeX,0.001,1,(v:number)=>{this.cropSizeX=v;})
          this.Dial('纵向范围',this.cropSizeY,0.001,1,(v:number)=>{this.cropSizeY=v;})
          Text('完整场景测光后裁切，深裁提高真实代理取样，不插值。RAW输入参考包含当前校准。')
            .fontSize(12).fontColor('#AAA49B')
        }
        Row() {
          Text('片边').fontSize(17).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
          Blank()
          Text('FILM REBATE').fontSize(10).fontColor(this.accent).letterSpacing(2)
        }.margin({ top: 8 })
        Select(this.frameNames).selected(this.frameIDs.indexOf(this.frameFormat))
          .accessibilityText('胶片规格').onSelect((index: number) => {
            this.frameFormat = this.frameIDs[index]; this.schedule();
          })
        if (this.frameFormat.length > 0) {
          this.Dial('边缘雾化', this.frameFog, 0, 4, (v: number) => { this.frameFog = v; })
          this.Dial('漏光', this.frameLeaks, 0, 4, (v: number) => { this.frameLeaks = v; })
          Text('自动匹配原片方向，不裁切构图。物理片边与显影同时计算。').fontSize(12).fontColor('#AAA49B')
        }
          }
          else if(this.stage===2) {
        this.DevelopmentPanel()
        this.Dial('底片 γ',this.filmGamma,0.05,3,(v:number)=>{this.opticsExplicit=true;this.filmGamma=v;})
        this.Dial('高光光晕', this.halo, 0, 4, (v: number) => { this.halo = v; })
        this.Dial('光晕余量 · EV', this.headroom, 0, 8, (v: number) => { this.headroom = v; })
        Row() {
          Text('胶片颗粒').fontSize(14).fontColor('#F4F0EA')
          Blank()
          Toggle({ type: ToggleType.Switch, isOn: this.grain }).selectedColor(this.accent)
            .onChange((v: boolean) => { this.grain = v; this.schedule(); })
        }
          }
          else if(this.stage===3) {
        if(this.currentFilm()?.group==='color_reversal'){
          if(this.resolvedRoute()===1){
            Text('历史配方 · 正片反相印放').fontSize(12).fontColor('#AAA49B')
            Button('恢复反转片直接扫描').onClick(()=>{this.outputRoute=2;this.schedule();})
          }else{Text('反转片 · 直接扫描').fontSize(12).fontColor('#AAA49B')}
        }else{
          Select(this.routeLabels).selected(this.resolvedRoute()-1).accessibilityText('输出工艺')
            .onSelect((index:number)=>{this.outputRoute=index+1;this.schedule();})
        }
        if(this.resolvedRoute()===2){
          Text(this.currentFilm()?.group==='color_reversal'?'正片扫描，无相纸曝光。':'保留底片负像和片基颜色，不进行反相印放。').fontSize(12).fontColor('#AAA49B')
        }else if(this.resolvedRoute()===3){
          Text('使用底片目标印片的校准曲线，不模拟相纸印放。').fontSize(12).fontColor('#AAA49B')
          this.Dial('DI 亮度 · EV',this.paperEV,-3,3,(v:number)=>{this.paperEV=v;})
          Row(){
            Text('DI 蓝通道补偿').fontSize(14).fontColor('#F4F0EA')
            Blank()
            Toggle({type:ToggleType.Switch,isOn:this.digitalBlueCompensation}).selectedColor(this.accent)
              .onChange((v:boolean)=>{this.diBlueExplicit=true;this.digitalBlueCompensation=v;this.schedule();})
          }
        }else{
          Select(this.paperOptions()).selected(this.paperIndex()).accessibilityText('相纸 / 印片')
            .onSelect((index: number) => { this.paperID = index <= 0 ? '' : this.compatiblePapers()[index - 1].id; this.schedule(); })
          if(this.paperIndex()>0){
            Button('ⓘ 相纸资料').height(44).fontSize(12).backgroundColor('#35302B')
              .onClick(()=>{this.showNote(this.compatiblePapers()[this.paperIndex()-1]);})
          }
          this.Dial('相纸亮度 · EV', this.paperEV, -3, 3, (v: number) => { this.paperEV = v; })
          Button(this.showOptics?'收起光学印放校准':'光学印放校准').height(42).backgroundColor('#35302B')
            .accessibilityText('光学印放校准').onClick(()=>{this.showOptics=!this.showOptics;})
          if(this.showOptics){
            Text('按真实底片平面柔化半径及两段密度曲线 γ 计算；升级会改变历史印放结果。')
              .fontSize(12).fontColor('#AAA49B')
            if(this.lensBlurModel===1){
              this.Dial('放大机柔化 σ · μm',this.lensBlurMicrometers,0,20,(v:number)=>{this.opticsExplicit=true;this.lensBlurMicrometers=v;})
            }else{
              Text('旧配方柔化参数 '+this.lensBlurMicrometers.toFixed(2)+' μm（未生效）').fontSize(12).fontColor('#AAA49B')
              Button('启用物理柔化模型').height(44).backgroundColor('#35302B').onClick(()=>{
                this.opticsExplicit=true;this.lensBlurMicrometers=Math.min(20,Math.max(0,this.lensBlurMicrometers));
                this.lensBlurModel=1;this.schedule();
              })
            }
            Row(){
              Text('按底片 γ 校准中灰').fontSize(14).fontColor('#F4F0EA').layoutWeight(1)
              Toggle({type:ToggleType.Switch,isOn:this.printMidgrayModel===1}).selectedColor(this.accent)
                .onChange((v:boolean)=>{this.opticsExplicit=true;this.printMidgrayModel=v?1:0;this.schedule();})
            }
            this.Dial('相纸 γ',this.printGamma,0.05,3,(v:number)=>{this.opticsExplicit=true;this.printGamma=v;})
          }
          Row() {
            Column({space:3}) {
              Text('相纸高光扩展').fontSize(14).fontColor('#F4F0EA')
              Text(this.canExpandPrintHighlights()?'使用相纸专属光学曲线，非屏幕 HDR':'此相纸没有可用的彩色印放扩展曲线')
                .fontSize(11).fontColor('#AAA49B')
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            Toggle({type:ToggleType.Switch,isOn:this.canExpandPrintHighlights()&&this.printHighlightExpansion}).selectedColor(this.accent)
              .enabled(this.canExpandPrintHighlights()&&!this.exporting)
              .accessibilityText('相纸高光扩展，非屏幕 HDR')
              .onChange((v:boolean)=>{this.printHighlightExplicit=true;this.printHighlightExpansion=v;this.schedule();})
          }
        }
          }
          else if(this.stage===4) {
        Column({space:8}){
          Row(){
            Text('创意白平衡').fontSize(15).fontColor('#F4F0EA')
            Blank()
            Text(!this.supportsCreativeWB()?'当前源不支持':(this.creativeTemp===0&&this.creativeTint===0?'中性':'已调整'))
              .fontSize(12).fontColor(this.accent)
            Button(this.showCreativeWB?'收起':'展开').height(36).fontSize(12)
              .backgroundColor('#35302B').accessibilityText('创意白平衡面板')
              .onClick(()=>{this.showCreativeWB=!this.showCreativeWB;})
          }.width('100%')
          if(this.showCreativeWB){
            Text('在实际线性 ProPhoto 中进行相对色适应，不改变 RAW 传感器校准或拍摄白平衡。')
              .fontSize(12).fontColor('#AAA49B')
            if(this.supportsCreativeWB()){
              this.Dial('冷暖',this.creativeTemp,-100,100,(v:number)=>{this.creativeWBExplicit=true;this.creativeTemp=v;})
              this.Dial('色调',this.creativeTint,-100,100,(v:number)=>{this.creativeWBExplicit=true;this.creativeTint=v;})
              Button('恢复创意白平衡中性').height(40).fontSize(12).backgroundColor('#35302B')
                .onClick(()=>{this.creativeWBExplicit=true;this.creativeTemp=0;this.creativeTint=0;this.schedule();})
            }else{
              Text('当前仅支持 RAW 和色彩管理 JPEG；本组配方仍完整保留，不对传统 SDR 输入套用。')
                .fontSize(12).fontColor('#AAA49B')
            }
          }
        }.padding(10).width('100%').backgroundColor('#292724').borderRadius(12)
        Column({space:8}){
          Row(){
            Text('创意色彩').fontSize(15).fontColor('#F4F0EA')
            Blank()
            Text(this.gradeSat===0&&this.gradeVib===0&&this.gradeGamut===0?'中性':'已调整').fontSize(12).fontColor(this.accent)
            Button(this.showCreativeGrade?'收起':'展开').height(36).fontSize(12)
              .backgroundColor('#35302B').accessibilityText('创意色彩面板')
              .onClick(()=>{this.showCreativeGrade=!this.showCreativeGrade;})
          }.width('100%')
          if(this.showCreativeGrade){
            Text('光谱显影后，在 sRGB 中感知式调整色度；不改变胶片物理模型。').fontSize(12).fontColor('#AAA49B')
            this.Dial('饱和度',this.gradeSat,-100,100,(v:number)=>{this.gradeExplicit=true;this.gradeSat=v;})
            this.Dial('自然饱和',this.gradeVib,-100,100,(v:number)=>{this.gradeExplicit=true;this.gradeVib=v;})
            this.Dial('色域柔化',this.gradeGamut,0,100,(v:number)=>{this.gradeExplicit=true;this.gradeGamut=v;})
            Text('仅平滑高饱和颜色，不恢复已截断的颜色。').fontSize(11).fontColor('#AAA49B')
            Button('色彩恢复中性').height(40).fontSize(12).backgroundColor('#35302B')
              .onClick(()=>{this.gradeExplicit=true;this.gradeSat=0;this.gradeVib=0;this.gradeGamut=0;this.schedule();})
          }
        }.padding(10).width('100%').backgroundColor('#292724').borderRadius(12)
        this.TonePanel()
        this.HistogramPanel()
          }
        }.alignItems(HorizontalAlign.Start).padding(10).width('100%')
      }.layoutWeight(1).width('100%').scrollBar(BarState.Auto)
    }.width('100%').height('100%').backgroundColor(this.card).borderRadius(12).enabled(!this.exporting)
  }
  @Builder
  private ExportPanel() {
    Scroll() {
      Column({ space: 15 }) {
        Row() {
          Text('出片').fontSize(17).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
          Blank()
          Text('PRINT').fontSize(10).fontColor(this.accent).letterSpacing(2)
        }
        Text('显影模式').fontSize(13).fontColor('#D5CFC5')
        Row({ space: 8 }) {
          Button('快速').layoutWeight(1).fontColor(this.fast ? '#211A13' : '#F4F0EA')
            .backgroundColor(this.fast ? this.accent : '#35302B')
            .accessibilityText(this.fast ? '快速显影，已选择' : '快速显影')
            .onClick(() => { this.fast = true; this.schedule(); })
          Button('精确').layoutWeight(1).fontColor(!this.fast ? '#211A13' : '#F4F0EA')
            .backgroundColor(!this.fast ? this.accent : '#35302B')
            .accessibilityText(!this.fast ? '精确显影，已选择' : '精确显影')
            .onClick(() => { this.fast = false; this.schedule(); })
        }
        Text('画面像素上限 · 不插值').fontSize(13).fontColor('#D5CFC5')
        if (this.frameFormat.length > 0) {
          Text('片边画布最多 24 MP；超限时请选择较小的画面像素上限。').fontSize(12).fontColor('#AAA49B')
        }
        Row({ space: 6 }) {
          ForEach([3_000_000,6_000_000,12_000_000], (n: number) => {
            Button((n / 1_000_000) + ' MP').fontSize(11).layoutWeight(1)
              .fontColor(this.cap === n ? '#211A13' : '#EEE9DF')
              .backgroundColor(this.cap === n ? this.accent : '#35302B').onClick(() => { this.cap = n; })
          }, (n: number) => String(n))
        }
        Text('本地 C++ 光谱引擎 · LibRaw · 完整原始文件解码。出片尺寸不超过真实像素。')
          .fontSize(12).fontColor('#AAA49B')
        Button('保存到系统相册').width('100%').height(48).backgroundColor(this.accent).fontColor('#211A13')
          .enabled(this.currentPreviewReady() && !this.exporting && !this.importing)
          .onClick(() => this.exportPhoto())
      }.alignItems(HorizontalAlign.Start).padding(14).width('100%')
    }.width('100%').height('100%').scrollBar(BarState.Auto).backgroundColor(this.card).borderRadius(23).enabled(!this.exporting)
  }
  @Builder private ContactTileView(stock:Film){
    Button({type:ButtonType.Normal,stateEffect:true}){
      Column({space:5}){
        Stack(){
          if(this.contactProof(stock.id)?.bitmap!==undefined){
            Image(this.contactProof(stock.id)?.bitmap as image.PixelMap).width('100%').height('100%').objectFit(ImageFit.Contain)
              .accessibilityLevel('no')
          }else if(this.contactProof(stock.id)?.failure){
            Text(this.contactProof(stock.id)?.failure??'').fontSize(11).fontColor('#C6B7A8').maxLines(3).padding(6)
          }else{
            Column({space:6}){LoadingProgress().width(22).height(22).color(this.accent);Text('等待真实显影').fontSize(11).fontColor('#AAA49B')}
          }
        }.width('100%').layoutWeight(1).backgroundColor('#050505').borderRadius(10).clip(true)
        Row({space:5}){
          Text(stock.name).fontSize(13).fontWeight(FontWeight.Medium).fontColor('#F4F0EA').layoutWeight(1).maxLines(2)
          if(this.contactStaged===stock.id){Text('✓').fontSize(16).fontColor(this.accent);}
        }.width('100%')
        Text(this.contactProof(stock.id)?.paper??(stock.group==='color_reversal'?'直接扫描':'真实印相')).fontSize(11).fontColor('#AAA49B').maxLines(2)
        if(this.contactProof(stock.id)?.bitmap!==undefined){
          Text(String(this.contactProof(stock.id)?.width)+' × '+String(this.contactProof(stock.id)?.height)+' · 真实试片').fontSize(10).fontColor('#AAA49B')
        }
      }.width('100%').height('100%').alignItems(HorizontalAlign.Start).padding(8)
    }.height(this.viewportWidth>760?260:208).width('100%').borderRadius(16).backgroundColor('#24211E')
      .border({width:this.contactStaged===stock.id?1.5:0,color:this.accent})
      .enabled(!this.contactClosing&&this.contactProof(stock.id)?.bitmap!==undefined)
      .accessibilityText(stock.name+(this.contactProof(stock.id)?.bitmap!==undefined?'，真实试片可选':'，等待真实试片')+(this.contactStaged===stock.id?'，已暂选':''))
      .onClick(()=>{if(this.contactProof(stock.id)?.bitmap!==undefined){this.contactStaged=stock.id;}})
  }
  @Builder private ContactSheet(){
    Column({space:10}){
      Row({space:6}){
        Column({space:3}){
          Text('CONTACT / DARKROOM').fontSize(10).fontColor(this.accent).letterSpacing(2)
          Text(this.contactChoosing?'选择胶片':'胶片试片台').fontSize(21).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
        Button(this.contactChoosing?'取消':'关闭').height(44).fontSize(13).backgroundColor('#35302B')
          .enabled(!this.contactClosing).onClick(()=>{if(this.contactChoosing){this.contactChoosing=false;}else{this.leaveContact();}})
      }.width('100%')
      if(this.contactChoosing){
        Text('已选 '+this.contactDraft.length+' / 6 · 确认组合后才渲染，原配方不变。').fontSize(12).fontColor('#AAA49B').width('100%')
        TextInput({placeholder:'搜索胶片 / ISO',text:this.contactSearch}).height(44).backgroundColor('#2B2824').fontColor('#F4F0EA')
          .onChange((text:string)=>{this.contactSearch=text;})
        List({space:4}){
          ForEach(this.contactChoices(),(stock:Film)=>{
            ListItem(){
              Button({type:ButtonType.Normal,stateEffect:true}){
                Row(){Text(stock.name).fontSize(14).fontColor('#F4F0EA').layoutWeight(1).maxLines(2);
                  Text(this.contactDraft.includes(stock.id)?'✓':'＋').fontColor(this.accent).fontSize(17)}.width('100%').padding(10)
              }.width('100%').height(54).borderRadius(12).backgroundColor('#2B2824')
                .enabled(this.contactDraft.includes(stock.id)||this.contactDraft.length<6)
                .accessibilityText(stock.name+(this.contactDraft.includes(stock.id)?'，已选':'，添加')).onClick(()=>this.toggleContactDraft(stock.id))
            }
          },(stock:Film)=>stock.id)
        }.layoutWeight(1).width('100%').cachedCount(5)
        Button('确认组合').height(48).width('100%').backgroundColor(this.accent).fontColor('#211A13').onClick(()=>this.confirmContactDraft())
      }else{
        Column({space:6}){
          Text('同一束光，不同的底片').fontSize(18).fontColor('#F4F0EA').fontWeight(FontWeight.Medium)
          Text('当前胶片：'+(this.currentFilm()?.name??this.film)).fontSize(12).fontColor(this.accent)
          Text((this.contactDocument?.raw?'RAW 原片':'SDR 照片')+' · 同一裁切、校准与影调 · '+(this.fast?'Fast':'Exact')+' 光谱显影。试片不含片边，颗粒细节以最终出片为准。')
            .fontSize(12).fontColor('#AAA49B').width('100%')
          Row({space:7}){
            if(this.contactRunning){LoadingProgress().width(20).height(20).color(this.accent);}
            Text('试片 '+this.contactTiles.length+' / '+this.contactIDs.length+' · '+this.contactTiles.filter((r:ContactTile)=>r.bitmap!==undefined).length+' 成功')
              .fontSize(12).fontColor('#F4F0EA').layoutWeight(1)
            Button('选胶片').height(44).fontSize(12).backgroundColor('#35302B').enabled(!this.contactClosing).onClick(()=>this.chooseContactStock())
          }.width('100%')
          if(this.contactIDs.length>0){Progress({value:this.contactTiles.length,total:this.contactIDs.length,type:ProgressType.Linear}).color(this.accent).width('100%')}
        }.padding(12).width('100%').alignItems(HorizontalAlign.Start).backgroundColor(this.card).borderRadius(18)
        if(this.contactIDs.length===0){
          Column({space:8}){Text('还没有选择胶片').fontSize(16).fontColor('#AAA49B');Button('选择胶片').height(44).onClick(()=>this.chooseContactStock())}
            .layoutWeight(1).justifyContent(FlexAlign.Center)
        }else{
          Grid(){ForEach(this.contactFilms(),(stock:Film)=>{GridItem(){this.ContactTileView(stock)}},(stock:Film)=>stock.id)}
            .columnsTemplate(this.viewportWidth>900?'1fr 1fr 1fr':(this.viewportWidth>340?'1fr 1fr':'1fr'))
            .columnsGap(10).rowsGap(10).layoutWeight(1).width('100%')
        }
        Row({space:10}){
          Column({space:4}){Text(this.contactSelectedName()).fontSize(14).fontColor('#F4F0EA').maxLines(2);
            Text('原编辑和工程未改变').fontSize(11).fontColor('#AAA49B')}.layoutWeight(1).alignItems(HorizontalAlign.Start)
          Button('应用胶片').height(48).backgroundColor(this.accent).fontColor('#211A13')
            .enabled(!this.contactClosing&&this.contactProof(this.contactStaged)?.bitmap!==undefined).onClick(()=>this.leaveContact(true))
        }.padding(9).width('100%').backgroundColor(this.card).borderRadius(18)
      }
    }.width('100%').height('100%')
  }
  onPageHide():void{this.holdingReference=false;this.foreground=false;this.nativeCameraVisible=false;if(this.contactVisible){this.leaveContact();}}
  onPageShow():void{this.foreground=true;if(!this.nativeCameraVisible&&!this.nativeCameraClosing){this.resumeNativeReturn();}this.resumeContactReturn();}
  onBackPress():boolean{this.holdingReference=false;if(this.showCameraPreset){
    if(!this.cameraPresetSaving){if(this.cameraPresetChoosing){this.cameraPresetChoosing=false;}else{this.showCameraPreset=false;}}return true;
  }if(this.nativeCameraVisible){this.nativeCameraVisible=false;return true;}if(this.contactVisible){
    if(this.contactChoosing){this.contactChoosing=false;}else{this.leaveContact();}return true;}
    if(this.showStockInfo){this.showStockInfo=false;return true;}
    if(this.showDocumentDetails){this.showDocumentDetails=false;return true;}
    if(this.surface===2){
      if(this.filmSearching){this.stopFilmSearch();return true;}
      if(this.focusPanel){this.focusPanel=false;return true;}
      this.returnToViewer();return true;
    }
    if(this.surface===1){this.comparing=false;this.showCameraOriginals();return true;}
    return this.importing||this.exporting;
  }
  private resumeNativeReturn():void{
    if(!this.active||!this.foreground||this.nativeCameraVisible||this.nativeCameraClosing){return;}
    if(this.nativeInterruptedWork){this.nativeInterruptedWork=false;this.schedule();}
    else if(this.nativeReturnStatus.length>0){this.status=this.nativeReturnStatus;}
    this.nativeReturnStatus='';
  }
  private beginNativeCamera():void{
    if(this.ready&&!this.exporting&&!this.importing&&!this.nativeCameraVisible&&!this.nativeCameraClosing&&!this.cameraPresetSaving){
      this.nativeCameraPreset=snapshotCameraDevelop(this.cameraPreset)??defaultCameraDevelop();
      this.nativeInterruptedWork=this.busy;this.nativeReturnStatus=this.status;
      this.abort();this.nativeCameraClosing=true;this.nativeCameraVisible=true;
    }
  }
  private async keepNativeCapture(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent):Promise<Document>{
    const service=this.studio;
    if(!service){throw new Error('原片档案不可用');}
    return service.retainNativeCapture(data,name,develop);
  }
  private cameraPresetName(id:string):string{return this.films.find((stock:Film)=>stock.id===id)?.name??id;}
  private openCameraPreset():void{
    if(!this.ready||this.exporting||this.importing||this.cameraPresetSaving){return;}
    this.cameraPresetDraft=snapshotCameraDevelop(this.cameraPreset)??defaultCameraDevelop();
    this.cameraPresetChoosing=false;this.cameraPresetQuery='';this.showCameraPreset=true;
  }
  private changeCameraPresetFilm(id:string):void{
    const next=snapshotCameraDevelop(this.cameraPresetDraft)??defaultCameraDevelop();
    next.film=id;this.cameraPresetDraft=next;this.cameraPresetChoosing=false;
  }
  private changeCameraPresetEV(value:number):void{
    const next=snapshotCameraDevelop(this.cameraPresetDraft)??defaultCameraDevelop();
    next.filmEV=value;if(validCameraDevelop(next)){this.cameraPresetDraft=next;}
  }
  private changeCameraPresetFrame(id:string):void{
    const next=snapshotCameraDevelop(this.cameraPresetDraft)??defaultCameraDevelop();
    if(id.length===0){next.frame=undefined;}
    else if(next.frame){next.frame={format:id,fog:next.frame.fog,leaks:next.frame.leaks};}
    else{next.frame={format:id,fog:0,leaks:0};}
    if(validCameraDevelop(next)){this.cameraPresetDraft=next;}
  }
  private changeCameraPresetEdge(value:number,fog:boolean):void{
    const next=snapshotCameraDevelop(this.cameraPresetDraft)??defaultCameraDevelop();
    const frame=next.frame;if(!frame){return;}
    const edge:CameraFramePreset={format:frame.format,fog:fog?value:frame.fog,leaks:fog?frame.leaks:value};
    next.frame=edge;if(validCameraDevelop(next)){this.cameraPresetDraft=next;}
  }
  private cameraPresetFilms():Film[]{
    const q=this.cameraPresetQuery.trim().toLowerCase();
    return this.films.filter((stock:Film)=>q.length===0||stock.name.toLowerCase().includes(q)||stock.id.toLowerCase().includes(q));
  }
  private async applyCameraPreset():Promise<void>{
    const service=this.studio,epoch=this.lifecycle;
    const frozen=snapshotCameraDevelop(this.cameraPresetDraft);
    if(!service||this.cameraPresetSaving||!frozen||!validCameraDevelop(frozen)||
      !this.films.some((stock:Film)=>stock.id===frozen.film)){return;}
    this.cameraPresetSaving=true;
    try{
      await service.saveCameraDevelopPreference(frozen);
      if(this.active&&epoch===this.lifecycle){this.cameraPreset=frozen;this.cameraPresetWarning='';this.showCameraPreset=false;}
    }catch(_e){if(this.active&&epoch===this.lifecycle){this.cameraPresetWarning='写入拍摄预设失败；未改变原片或当前编辑配方。';}}
    finally{if(this.active&&epoch===this.lifecycle){this.cameraPresetSaving=false;}}
  }
  @Builder private CameraPresetSlider(title:string,value:number,min:number,max:number,action:(v:number)=>void){
    Column({space:4}){
      Row(){Text(title).fontSize(15).fontColor('#F4F0EA');Blank();Text(value.toFixed(1)).fontSize(14).fontColor(this.accent)}
      Slider({value:value,min:min,max:max,step:0.1}).selectedColor(this.accent).blockColor('#F4F0EA')
        .accessibilityText(title).onChange((v:number)=>action(v))
    }.width('100%')
  }
  @Builder private CameraDevelopPresetSheet(){
    Column({space:12}){
      Row({space:10}){
        Text(this.cameraPresetChoosing?'选择胶片':'拍摄显影预设').fontSize(22).fontWeight(FontWeight.Medium).fontColor('#F4F0EA').layoutWeight(1)
        Button(this.cameraPresetChoosing?'返回':'取消').height(44).fontColor('#F4F0EA').backgroundColor('#2F2924')
          .enabled(!this.cameraPresetSaving).onClick(()=>{
            if(this.cameraPresetChoosing){this.cameraPresetChoosing=false;}else{this.showCameraPreset=false;}
          })
      }.width('100%')
      if(this.cameraPresetChoosing){
        TextInput({text:this.cameraPresetQuery,placeholder:'搜索胶片名称'}).height(48).fontColor('#F4F0EA').backgroundColor('#2F2924')
          .onChange((value:string)=>{this.cameraPresetQuery=value;})
        List({space:8}){
          ForEach(this.cameraPresetFilms(),(stock:Film)=>{
            ListItem(){
              Row({space:10}){
                Column({space:3}){
                  Text(stock.name).fontSize(16).fontColor('#F4F0EA')
                  Text(stock.group==='color_reversal'?'反转片':'负片').fontSize(12).fontColor('#AAA49B')
                }.layoutWeight(1).alignItems(HorizontalAlign.Start)
                if(this.cameraPresetDraft.film===stock.id){Text('✓').fontSize(18).fontColor(this.accent)}
              }.padding(10).width('100%').constraintSize({minHeight:52}).backgroundColor('#2F2924').borderRadius(12)
                .accessibilityText(stock.name+(this.cameraPresetDraft.film===stock.id?'，已选胶片':''))
                .onClick(()=>this.changeCameraPresetFilm(stock.id))
            }
          },(stock:Film)=>stock.id)
        }.layoutWeight(1).width('100%').cachedCount(6)
      }else{
        Scroll(){
          Column({space:16}){
            if(this.cameraPresetWarning.length>0){Text(this.cameraPresetWarning).fontSize(13).fontColor(this.accent).width('100%')}
            Button(this.cameraPresetName(this.cameraPresetDraft.film)+'  ›').height(52).width('100%')
              .fontColor('#F4F0EA').backgroundColor('#2F2924').accessibilityText('选择拍摄胶片')
              .onClick(()=>{this.cameraPresetQuery='';this.cameraPresetChoosing=true;})
            this.CameraPresetSlider('底片曝光 · EV',this.cameraPresetDraft.filmEV,-4,4,(v:number)=>this.changeCameraPresetEV(v))
            Text('底片曝光属于胶片显影，不是相机测光；取景仍为系统原生画面。').fontSize(13).fontColor('#AAA49B').width('100%')
            Text('片边').fontSize(16).fontColor('#F4F0EA').width('100%')
            Select(this.frameNames).selected(this.frameIDs.indexOf(this.cameraPresetDraft.frame?.format??''))
              .accessibilityText('拍摄胶片规格').onSelect((index:number)=>{if(index>=0&&index<this.frameIDs.length){this.changeCameraPresetFrame(this.frameIDs[index]);}})
            if(this.cameraPresetDraft.frame){
              this.CameraPresetSlider('边缘雾化',this.cameraPresetDraft.frame?.fog??0,0,4,(v:number)=>this.changeCameraPresetEdge(v,true))
              this.CameraPresetSlider('漏光',this.cameraPresetDraft.frame?.leaks??0,0,4,(v:number)=>this.changeCameraPresetEdge(v,false))
            }
            Text('片边跟随真实原片方向；原始 RAW/JPEG 与每次快门的预设独立保存。').fontSize(13).fontColor('#AAA49B').width('100%')
            Button('恢复默认显影预设').height(44).width('100%').fontColor('#F4F0EA').backgroundColor('#2F2924')
              .onClick(()=>{this.cameraPresetDraft=defaultCameraDevelop();})
          }.width('100%').alignItems(HorizontalAlign.Start)
        }.layoutWeight(1).width('100%').enabled(!this.cameraPresetSaving)
        Button(this.cameraPresetSaving?'正在保存…':'应用于之后拍摄').height(52).width('100%').fontColor('#211A13').backgroundColor(this.accent)
          .enabled(!this.cameraPresetSaving&&validCameraDevelop(this.cameraPresetDraft))
          .onClick(()=>this.applyCameraPreset())
      }
    }.padding(18).width('100%').height('100%').backgroundColor(this.card)
  }
  private activeDock(value:number):boolean{
    return this.panel===value||(value===1&&this.panel===0&&this.useThreeColumns());
  }
  @Builder
  private DockChoice(value:number,label:string,side:boolean){
    Button(label).layoutWeight(side?0:1).height(48)
      .width(side?52:'100%').fontSize(side?12:14)
      .fontColor(this.activeDock(value)?this.accent:'#F4F0EA').backgroundColor('#292620')
      .accessibilityText(label+'面板'+(this.activeDock(value)?'，已选择':''))
      .onClick(()=>this.selectPanel(value))
  }
  @Builder
  private SideDock(){
    Scroll(){
      Column({space:5}){
        this.DockChoice(0,'胶片',true)
        this.DockChoice(1,'显影',true)
        this.DockChoice(2,'出片',true)
      }.padding(3).width(58)
    }.height('100%').width(58).scrollBar(BarState.Auto).backgroundColor(this.card).borderRadius(22)
  }
  private libraryViewport():LibraryViewport{
    return libraryViewport(this.viewportWidth,this.viewportHeight,this.textScale);
  }
  private libraryKind(entry:CaptureEntry):string{
    if(entry.id.startsWith('native:')){return entry.raw?'RAW 工程':'照片工程';}
    return entry.id.startsWith('project:')?'Android 工程':'相机原片';
  }
  @Builder
  private LibraryControls(){
    Scroll(){
      Column({space:10}){
        Row({space:8}){
          Text('暗房库').fontSize(23).fontWeight(FontWeight.Bold).fontColor('#F4F0EA').layoutWeight(1)
          Button('刷新').height(44).fontSize(13).backgroundColor('#35302B')
            .accessibilityText('刷新暗房库').enabled(this.ready&&!this.importing)
            .onClick(()=>{this.refreshLibrary();})
        }.width('100%')
        Row({space:6}){
          Button('相册').height(48).fontSize(14).layoutWeight(1).backgroundColor('#35302B')
            .accessibilityText('从系统相册选取照片').onClick(()=>this.requestOpen(0))
          Button('文件').height(48).fontSize(14).layoutWeight(1).backgroundColor('#35302B')
            .accessibilityText('从文件导入照片、RAW 或工程').onClick(()=>this.requestOpen(1))
          if(!this.libraryViewport().largeType){
            this.LibraryCamera()
          }
        }.width('100%').enabled(this.ready&&!this.importing&&!this.exporting)
        if(this.libraryViewport().largeType){
          Row(){this.LibraryCamera()}.width('100%')
        }
        Text('文件支持 RAW、照片和 .argentroom 工程').fontSize(12).fontColor('#C6BFB5').width('100%')
        if(this.document){
          Row({space:8}){
            if(this.developed&&!this.libraryViewport().largeType){
              Image(this.developed).width(56).height(56).objectFit(ImageFit.Contain).borderRadius(6).accessibilityLevel('no')
            }
            Column({space:4}){
              Text(this.hasUnsavedWork()?'修改未保存':'上次编辑').fontSize(14).fontColor(this.accent)
              Text(this.sourceName).fontSize(12).fontColor('#F4F0EA').maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
            }.alignItems(HorizontalAlign.Start).layoutWeight(1)
            Button('继续').height(46).fontSize(13).backgroundColor('#45382B')
              .accessibilityText('继续编辑 '+this.sourceName).enabled(!this.importing&&!this.exporting)
              .onClick(()=>this.enterDarkroom(this.panel))
          }.padding(6).backgroundColor('#2A2622').borderRadius(12).width('100%')
        }
        Row({space:6}){
          if(this.busy||this.importing){LoadingProgress().width(18).height(18).color(this.accent)}
          Text(this.status).fontSize(12).fontColor('#C6BFB5').layoutWeight(1)
        }.width('100%')
      }.alignItems(HorizontalAlign.Start).padding(10).width('100%')
    }.width('100%').backgroundColor(this.card).borderRadius(16).scrollBar(BarState.Auto)
  }
  @Builder
  private LibraryCamera(){
    Button('拍摄').height(48).fontSize(14).layoutWeight(1).backgroundColor(this.accent).fontColor('#211A13')
      .accessibilityText('选择系统相机、原生相机或拍摄显影预设')
      .bindMenu([{value:'系统相机 · 默认',action:()=>this.requestOpen(2)},{value:'原生相机 · 实验',action:()=>this.requestNativeCamera()},{value:'拍摄显影预设',action:()=>this.openCameraPreset()}])
      .enabled(this.ready&&!this.importing&&!this.exporting&&!this.nativeCameraClosing&&!this.cameraPresetSaving)
  }
  @Builder
  private LibraryCard(entry:CaptureEntry){
    Column({space:6}){
      Stack(){
        if(entry.proofURI){
          Image(entry.proofURI??'').width('100%').height('100%').objectFit(ImageFit.Contain).accessibilityLevel('no')
        }else{
          Column({space:6}){
            Text(this.libraryKind(entry)).fontSize(14).fontColor(this.accent).fontWeight(FontWeight.Medium)
            Text('打开时核验原片').fontSize(11).fontColor('#C6BFB5')
          }.width('100%').justifyContent(FlexAlign.Center)
        }
      }.height(this.libraryViewport().side?148:116).width('100%').backgroundColor('#161513').borderRadius(8).clip(true)
      Text(entry.name).fontSize(13).fontColor('#F4F0EA').maxLines(2).textOverflow({overflow:TextOverflow.Ellipsis})
      if(entry.film){
        Text(this.cameraPresetName(entry.film??'')).fontSize(12).fontColor(this.accent).maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
      }
      Text(this.libraryKind(entry)+' · '+(entry.bytes/1048576).toFixed(1)+' MiB').fontSize(11).fontColor('#C6BFB5')
    }.padding(8).alignItems(HorizontalAlign.Start).width('100%').backgroundColor(this.card).borderRadius(14)
      .accessibilityGroup(true).accessibilityText('打开'+this.libraryKind(entry)+'，'+entry.name+(entry.film?'，'+this.cameraPresetName(entry.film??''):''))
      .enabled(!this.importing&&!this.exporting).onClick(()=>this.requestOpen(3,entry.id))
  }
  @Builder
  private LibraryRoll(){
    Column({space:8}){
      if(this.captured.length>0){
        Search({placeholder:'搜索照片、工程或胶片',value:this.libraryQuery}).height(48)
          .onChange((value:string)=>{this.libraryQuery=value;}).backgroundColor(this.card)
        if(this.viewportHeight>=350||this.libraryFilter!==0){
          Row({space:5}){
            ForEach(['全部','工程','原片'],(label:string,index:number)=>{
              Button(label).height(44).layoutWeight(1).fontSize(14)
                .fontColor(this.libraryFilter===index?this.accent:'#F4F0EA').backgroundColor(this.libraryFilter===index?'#3B3022':this.card)
                .accessibilityText(label+(this.libraryFilter===index?'，已选择':'')).onClick(()=>{this.libraryFilter=index;})
            },(label:string)=>label)
          }.width('100%')
        }
      }
      if(this.libraryEntries().length===0){
        Scroll(){
          Column({space:12}){
            Text(this.captured.length===0?'从第一张照片开始':'没有匹配的项目').fontSize(20).fontWeight(FontWeight.Medium).fontColor('#F4F0EA')
            Text(this.captured.length===0?'从文件或相册选片，查看原图后进入显影。保存工程即可在这里继续。':'试试其他文件名或胶片。')
              .fontSize(14).fontColor('#C6BFB5').textAlign(TextAlign.Center)
            if(this.captured.length>0){
              Button('显示全部').height(44).fontColor(this.accent).backgroundColor(this.card)
                .onClick(()=>{this.libraryQuery='';this.libraryFilter=0;})
            }
          }.padding(12).width('100%')
        }.layoutWeight(1).width('100%')
      }else{
        Grid(this.libraryScroller){
          ForEach(this.libraryEntries(),(entry:CaptureEntry)=>{
            GridItem(){this.LibraryCard(entry)}
          },(entry:CaptureEntry)=>entry.id+':'+entry.modified+':'+(entry.proofURI??''))
        }.columnsTemplate(this.libraryViewport().columns).columnsGap(10).rowsGap(10)
          .layoutWeight(1).width('100%').scrollBar(BarState.Auto)
          .onAppear(()=>{
            const index=this.libraryEntries().findIndex((entry:CaptureEntry)=>entry.id===this.libraryReturnID);
            if(index>=0){this.libraryScroller.scrollToIndex(index,false,ScrollAlign.CENTER);}
          })
      }
    }.width('100%').height('100%')
  }
  @Builder
  private LibraryHome(){
    if(this.libraryViewport().side){
      Row({space:12}){
        Column(){this.LibraryControls()}.width(this.libraryViewport().railWidth).height('100%')
        Column(){this.LibraryRoll()}.layoutWeight(1).height('100%')
      }.width('100%').height('100%').padding(4).alignItems(VerticalAlign.Top)
    }else{
      Column({space:10}){
        Column(){this.LibraryControls()}.width('100%').constraintSize({maxHeight:this.libraryViewport().controlsHeight})
        Column(){this.LibraryRoll()}.layoutWeight(1).width('100%')
      }.width('100%').height('100%').padding(4)
    }
  }
  @Builder
  private ViewerHome(){
    Column({space:9}){
      Row({space:8}){
        Button('返回').height(44).backgroundColor(this.card).accessibilityText('返回暗房库').onClick(()=>this.showCameraOriginals())
        Column({space:3}){
          Text(this.sourceName).fontSize(15).fontColor('#F4F0EA').maxLines(1).textOverflow({overflow:TextOverflow.Ellipsis})
          Text((this.isRaw?'RAW':'照片')+' · '+(this.hasUnsavedWork()?'配方未保存':'已保存配方')).fontSize(12).fontColor(this.accent).maxLines(1)
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      }.width('100%')
      Column(){this.Canvas();}.layoutWeight(1).width('100%')
      Row({space:8}){
        Button('工程').height(48).backgroundColor(this.card)
          .accessibilityText('保存工程与原片信息').onClick(()=>{this.showDocumentDetails=true;})
          .bindSheet($$this.showDocumentDetails,this.DocumentDetails(),{height:SheetSize.LARGE,showClose:true,backgroundColor:this.card})
        Blank()
        Button('出片').height(48).backgroundColor(this.card).enabled(!this.importing&&!this.exporting).onClick(()=>this.enterDarkroom(2))
        Button(this.textScale>=1.5||this.viewportWidth<370?'编辑':'进入显影').height(48).fontSize(14).accessibilityText('进入光谱暗房编辑').backgroundColor(this.accent).fontColor('#211A13')
          .enabled(this.document!==undefined&&!this.importing&&!this.exporting)
          .onClick(()=>this.enterDarkroom(0))
      }.padding(7).backgroundColor(this.card).borderRadius(14).width('100%')
    }.height('100%').width('100%')
  }
  build() {
    Column({ space: 12 }) {
      if(this.showCameraPreset){
        this.CameraDevelopPresetSheet()
      }else if(this.nativeCameraVisible){
        NativeCameraPage({develop:this.nativeCameraPreset,developName:this.cameraPresetName(this.nativeCameraPreset.film),
          retain:(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent):Promise<Document>=>this.keepNativeCapture(data,name,develop),
          closed:():void=>{
            if(this.active){this.nativeCameraClosing=false;this.resumeNativeReturn();}
          },
          exit:(doc:Document|undefined,note:string):void=>{
            this.nativeCameraVisible=false;
            if(this.active&&doc){this.nativeInterruptedWork=false;this.nativeReturnStatus='';this.nativeCaptureNote=note;this.status=note;this.open(4,'',doc);}
            else if(this.active&&note.length>0){this.nativeReturnStatus=note;this.nativeCaptureNote=note;this.status=note;this.refreshLibrary();}
          }})
      }else if(this.contactVisible){
        this.ContactSheet()
      }else if(this.surface===0){
        this.LibraryHome()
      }else if(this.surface===1){
        this.ViewerHome()
      }else{
      Row({ space: 9 }) {
        Button('返回').height(44).backgroundColor(this.card).accessibilityText('返回照片')
          .onClick(()=>this.returnToViewer())
        Text('光谱暗房').fontSize(17).fontWeight(FontWeight.Medium).fontColor('#F4F0EA').layoutWeight(1)
        Button('工程').height(44).fontSize(13).backgroundColor(this.card).onClick(()=>{this.showDocumentDetails=true;})
          .bindSheet($$this.showDocumentDetails,this.DocumentDetails(),{height:SheetSize.LARGE,showClose:true,backgroundColor:this.card})
      }.width('100%')
      if(this.viewport().compactLandscape){
        // All controls may scroll independently; no second horizontal dock
        // consumes the already-short canvas. Search uses the same panel.
        Row({space:8}){
          Column(){this.Canvas();}.layoutWeight(1).height('100%')
          Column(){
            if(this.panel===0){this.Shelf(true);}
            else if(this.panel===2){this.ExportPanel();}
            else{this.Inspector();}
          }.width(this.viewport().panelWidth).height('100%').enabled(!this.importing)
          this.SideDock()
        }.layoutWeight(1).width('100%')
      }else if(this.useThreeColumns()){
        Row({space:12}){
          Column(){this.Shelf(true)}.width(236).height('100%').enabled(!this.importing)
          Column(){this.Canvas()}.layoutWeight(1).height('100%')
          Column(){
            if(this.panel===2){this.ExportPanel()}
            else{this.Inspector()}
          }.width(this.viewport().panelWidth).height('100%').enabled(!this.importing)
        }.layoutWeight(1).width('100%')
      }else if (this.viewport().wide) {
        Row({ space: 12 }) {
          Column() { this.Canvas(); }.layoutWeight(1).height('100%')
          Column({ space: 8 }) {
            if (this.panel === 0) { this.Shelf(true); }
            else if (this.panel === 2) { this.ExportPanel(); }
            else { this.Inspector(); }
          }.width(this.viewport().panelWidth).height('100%').enabled(!this.importing)
        }.layoutWeight(1).width('100%')
      } else {
        Column({space:10}){
          if ((!this.filmSearching || this.panel !== 0) && !this.focusPanel) {
            Column(){this.Canvas();}.layoutWeight(1).width('100%')
          }
          if(this.panel===0){
            if(this.filmSearching){Column(){this.Shelf(true);}.layoutWeight(1).width('100%');}
            else if(this.viewportHeight<540){Column(){this.Shelf(true);}.height(this.viewport().panelHeight).width('100%').enabled(!this.importing);}
            else{this.Shelf(false);}
          }else if(this.focusPanel){
            Column(){if(this.panel===1){this.Inspector();}else{this.ExportPanel();}}.layoutWeight(1).width('100%').enabled(!this.importing)
          }else if(this.panel===1){
            Column(){this.Inspector();}.height(this.viewport().panelHeight).width('100%').enabled(!this.importing)
          }else{
            Column(){this.ExportPanel();}.height(this.viewport().exportHeight).width('100%').enabled(!this.importing)
          }
        }.layoutWeight(1).width('100%')
      }
      // Normal windows keep the familiar floating row, short landscape uses side dock.
      if(!this.viewport().compactLandscape&&(!this.filmSearching||this.viewport().wide)){
        Row({space:6}){
          if(!this.useThreeColumns()){this.DockChoice(0,'胶片',false)}
          this.DockChoice(1,'显影',false)
          this.DockChoice(2,'出片',false)
          if(!this.viewport().wide&&this.panel!==0){
            Button(this.focusPanel?'照片':'展开').height(48).fontSize(12)
              .backgroundColor('#35302B').fontColor(this.accent)
              .accessibilityText(this.focusPanel?'恢复照片预览':'展开当前控制面板')
              .onClick(()=>{this.focusPanel=!this.focusPanel;})
          }
        }.padding(7).backgroundColor(this.glass?'#BC211F1C':'#FF211F1C')
          .backgroundBlurStyle(this.glass?BlurStyle.Thin:BlurStyle.NONE)
          .borderRadius(28).width('100%')
      }
      }
    }.padding({ left: 12, right: 12, top: 10, bottom: 12 }).width('100%').height('100%')
      .bindSheet($$this.showStockInfo,this.StockNotes(),{height:SheetSize.LARGE,showClose:true,backgroundColor:this.card})
      .backgroundColor(this.canvasBackground).onAreaChange((_old: Area, next: Area) => {
        this.viewportWidth = Number(next.width); this.viewportHeight = Number(next.height);
        this.textScale=this.getUIContext().fp2px(16)/this.getUIContext().vp2px(16);
      })
  }
}
