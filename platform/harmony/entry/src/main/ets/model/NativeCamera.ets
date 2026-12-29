// SPDX-License-Identifier: GPL-3.0-or-later
// Public CameraKit only. A published profile is a request, not proof of RAW.
// The actual callback bytes are retained and hashed before the editor sees them.
import { camera } from '@kit.CameraKit';
import { image } from '@kit.ImageKit';
import { common } from '@kit.AbilityKit';
import { BusinessError, deviceInfo } from '@kit.BasicServicesKit';
import { Document } from './NativeStudio';
import { CameraDevelopIntent, snapshotCameraDevelop } from './CameraDevelopPreset';
import { NativeProfile, NativeExposure, NativeZoom, NativeZoomUpdate, nativeCapturePlan, selectPhotoProfile, JPEG_FORMAT, DNG_FORMAT, exposureRange, exposureRequest, zoomRange, zoomRequest, zoomMatches, supportsPublicCameraApi } from './NativeCapturePolicy';
export interface NativeLens {
  label:string; device:camera.CameraDevice;
  preview:camera.Profile[];photos:camera.Profile[];
  hasJPEG:boolean;hasDNG:boolean;
}
export interface NativeConfiguration {width:number;height:number;format:number;previewWidth:number;previewHeight:number;rotation:number;generation:number;exposure?:NativeExposure;zoom?:NativeZoom}
function profiles(incoming:camera.Profile[]):NativeProfile[]{
  return incoming.map((p:camera.Profile):NativeProfile=>({format:Number(p.format),width:p.size.width,height:p.size.height}));
}
function cameraApi(required:number):boolean{
  try{
    const api=deviceInfo.sdkApiVersion;
    if(api>=26){
      return supportsPublicCameraApi(api,required,(v:number):boolean=>deviceInfo.apiAvailable(v));
    }
    return supportsPublicCameraApi(api,required);
  }catch(_error){return false;} // optional discovery must not stop ordinary capture
}
function lensLabel(d:camera.CameraDevice,extended:boolean):string{
  let label=d.cameraPosition===camera.CameraPosition.CAMERA_POSITION_FRONT?'前摄':
    d.cameraPosition===camera.CameraPosition.CAMERA_POSITION_FOLD_INNER?'内屏相机':
    d.cameraType===camera.CameraType.CAMERA_TYPE_ULTRA_WIDE?'超广角':
    d.cameraType===camera.CameraType.CAMERA_TYPE_WIDE_ANGLE?'广角':
    d.cameraType===camera.CameraType.CAMERA_TYPE_TELEPHOTO?'长焦':'后置相机';
  if(extended){
    try{
      // The direct shared-API version guard also makes the supported
      // property availability visible to the ArkTS compatibility checker.
      if(deviceInfo.sdkApiVersion>=24){
        if(d.isLogicalCamera===true){label+=' · 系统组合';}
        const focal=d.lensEquivalentFocalLength;
        if(focal&&focal.length>0){
          const valid=focal.filter((n:number)=>Number.isFinite(n)&&n>0);
          if(valid.length>0){label+=' · '+valid.join('/')+'mm';}
        }
      }
    }catch(_error){} // optional metadata cannot remove an otherwise usable lens
  }
  return label;
}
class Shot {
  readonly result:Promise<Document>;
  settled:boolean=false;
  claimed:boolean=false;
  delivery:Promise<void>|undefined=undefined;
  private timer:number=-1;
  private resolveResult:(doc:Document)=>void=(_doc:Document):void=>{};
  private rejectResult:(error:Error)=>void=(_error:Error):void=>{};
  readonly requested:number;
  readonly develop:CameraDevelopIntent|undefined;
  constructor(requested:number,onTimeout:()=>void,develop?:CameraDevelopIntent){
    this.requested=requested;this.develop=snapshotCameraDevelop(develop);
    this.result=new Promise<Document>((resolve,reject)=>{
      this.resolveResult=(doc:Document):void=>resolve(doc);
      this.rejectResult=(error:Error):void=>reject(error);
    });
    this.timer=setTimeout(()=>{
      if(!this.claimed){onTimeout();this.fail(new Error('没有收到本次快门的文件；请关闭后重开相机。'));}
    },18000);
  }
  claim():boolean{
    if(this.claimed){return false;}
    this.claimed=true;this.clearTimer();return true;
  }
  private clearTimer():void{if(this.timer>=0){clearTimeout(this.timer);this.timer=-1;}}
  success(doc:Document):void{this.clearTimer();if(!this.settled){this.settled=true;this.resolveResult(doc);}}
  fail(error:Error):void{this.clearTimer();if(!this.settled){this.settled=true;this.rejectResult(error);}}
}
class SessionResources {
  input?:camera.CameraInput;
  preview?:camera.PreviewOutput;
  output?:camera.PhotoOutput;
  session?:camera.PhotoSession;
  listener?:(err:BusinessError,photo:camera.Photo)=>void;
  shot?:Shot;
  started:boolean=false;
  closed:boolean=false;
  needsRestart:boolean=false;
  format:number=JPEG_FORMAT;
  generation:number=0;
  lastExposureRequest?:number;
  lastExposureValue?:number;
  zoomPending:boolean=false;
}
export class NativeCamera {
  private current?:SessionResources;
  private pending:Promise<void>=Promise.resolve();
  private generation:number=0;
  private context:common.UIAbilityContext;
  private retain:(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent)=>Promise<Document>;
  constructor(context:common.UIAbilityContext,retain:(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent)=>Promise<Document>){
    this.context=context;this.retain=retain;
  }
  discover():NativeLens[]{
    const manager=camera.getCameraManager(this.context);
    const devices=manager.getSupportedCameras();
    const extendedOutput=cameraApi(23);
    const extendedRaw=cameraApi(24);
    // Only actual devices available through the public manager API. A
    // constituent of a logical camera is not itself necessarily openable.
    if(extendedOutput){try{
      const types=[camera.CameraType.CAMERA_TYPE_DEFAULT,camera.CameraType.CAMERA_TYPE_WIDE_ANGLE,
        camera.CameraType.CAMERA_TYPE_ULTRA_WIDE,camera.CameraType.CAMERA_TYPE_TELEPHOTO,camera.CameraType.CAMERA_TYPE_TRUE_DEPTH];
      for(const position of [camera.CameraPosition.CAMERA_POSITION_BACK,camera.CameraPosition.CAMERA_POSITION_FRONT,
          camera.CameraPosition.CAMERA_POSITION_FOLD_INNER]){
        const found=manager.getCameraDevices(position,types,camera.ConnectionType.CAMERA_CONNECTION_BUILT_IN);
        for(const d of found){devices.push(d);}
      }
    }catch(_e){}} // older providers may publish only getSupportedCameras
    const seen=new Set<string>(),result:NativeLens[]=[];
    for(const d of devices){
      if(d.connectionType!==camera.ConnectionType.CAMERA_CONNECTION_BUILT_IN||seen.has(d.cameraId)){continue;}
      seen.add(d.cameraId);
      try{
        if(!manager.getSupportedSceneModes(d).includes(camera.SceneMode.NORMAL_PHOTO)){continue;}
        let capability:camera.CameraOutputCapability;
        if(extendedOutput){
          try{capability=manager.getSupportedFullOutputCapability(d,camera.SceneMode.NORMAL_PHOTO);}
          catch(_e){capability=manager.getSupportedOutputCapability(d,camera.SceneMode.NORMAL_PHOTO);}
        }else{capability=manager.getSupportedOutputCapability(d,camera.SceneMode.NORMAL_PHOTO);}
        const list=profiles(capability.photoProfiles);
        const hasJPEG=selectPhotoProfile(list,JPEG_FORMAT,true)>=0,hasDNG=extendedRaw&&selectPhotoProfile(list,DNG_FORMAT,true)>=0;
        if((hasJPEG||hasDNG)&&capability.previewProfiles.length>0){
          result.push({label:lensLabel(d,extendedRaw),device:d,preview:capability.previewProfiles,photos:capability.photoProfiles,
            hasJPEG:hasJPEG,hasDNG:hasDNG});
        }
      }catch(_e){}
    }
    // Prefer the ordinary rear device; do not claim which sensor it selects.
    result.sort((a:NativeLens,b:NativeLens):number=>{
      const order=(d:camera.CameraDevice):number=>d.cameraPosition===camera.CameraPosition.CAMERA_POSITION_BACK?
        (d.cameraType===camera.CameraType.CAMERA_TYPE_DEFAULT?0:d.cameraType===camera.CameraType.CAMERA_TYPE_WIDE_ANGLE?1:2):3;
      return order(a.device)-order(b.device);
    });
    return result;
  }
  configure(lens:NativeLens,format:number,full:boolean,surfaceID:string):Promise<NativeConfiguration>{
    const epoch=++this.generation,previous=this.pending;
    const task=this.configureAfter(previous,epoch,lens,format,full,surfaceID);
    this.pending=task.then(()=>{},()=>{});return task;
  }
  private async configureAfter(previous:Promise<void>,epoch:number,lens:NativeLens,format:number,full:boolean,
      surfaceID:string):Promise<NativeConfiguration>{
    await previous;await this.releaseCurrent();
    if(epoch!==this.generation){throw new Error('相机窗口已关闭');}
    if(format===DNG_FORMAT&&!cameraApi(24)){
      throw new Error('当前系统未开放 CameraKit DNG 拍摄；可以保留普通 JPEG 或导入真实 RAW。');
    }
    const plan=nativeCapturePlan(profiles(lens.photos),profiles(lens.preview),format,full);
    if(plan.photoIndex<0||plan.previewIndex<0||surfaceID.length===0){throw new Error('没有可用的真实拍照/预览输出组合');}
    const photo=lens.photos[plan.photoIndex],preview=lens.preview[plan.previewIndex];
    const r=new SessionResources();r.format=format;r.generation=epoch;
    this.current=r;
    try{
      const manager=camera.getCameraManager(this.context);
      r.input=manager.createCameraInput(lens.device);await r.input.open();
      if(epoch!==this.generation){throw new Error('相机窗口已关闭');}
      r.preview=manager.createPreviewOutput(preview,surfaceID);
      r.output=manager.createPhotoOutput(photo);
      r.session=manager.createSession(camera.SceneMode.NORMAL_PHOTO) as camera.PhotoSession;
      r.session.beginConfig();
      if(!r.session.canAddInput(r.input)){throw new Error('设备不允许此相机输入');}
      r.session.addInput(r.input);
      if(!r.session.canAddOutput(r.preview)){throw new Error('设备不允许此预览流');}
      r.session.addOutput(r.preview);
      if(!r.session.canAddOutput(r.output)){throw new Error('此镜头不支持所选格式和预览流组合');}
      r.session.addOutput(r.output);
      await r.session.commitConfig();
      if(epoch!==this.generation){throw new Error('相机窗口已关闭');}
      const rotation=r.preview.getPreviewRotation();r.preview.setPreviewRotation(rotation,false);
      try{if(r.session.isFocusModeSupported(camera.FocusMode.FOCUS_MODE_CONTINUOUS_AUTO)){
        r.session.setFocusMode(camera.FocusMode.FOCUS_MODE_CONTINUOUS_AUTO);}}catch(_e){}
      try{if(r.session.isExposureModeSupported(camera.ExposureMode.EXPOSURE_MODE_CONTINUOUS_AUTO)){
        r.session.setExposureMode(camera.ExposureMode.EXPOSURE_MODE_CONTINUOUS_AUTO);}}catch(_e){}
      r.listener=(err:BusinessError,shot:camera.Photo):void=>{this.photoAvailable(r,err,shot);};
      r.output.on('photoAvailable',r.listener);
      await r.session.start();r.started=true;
      if(epoch!==this.generation){throw new Error('相机窗口已关闭');}
      return {width:photo.size.width,height:photo.size.height,format:format,
        previewWidth:preview.size.width,previewHeight:preview.size.height,rotation:Number(rotation),generation:epoch,exposure:this.readExposure(r),zoom:this.readZoom(r)};
    }catch(e){await this.releaseCurrent();throw new Error('设备未能建立所选拍照会话：'+String(e));}
  }
  private readExposure(r:SessionResources):NativeExposure|undefined{
    const session=r.session;
    if(!session||!r.started||r.closed){return undefined;}
    try{
      if(!session.isExposureModeSupported(camera.ExposureMode.EXPOSURE_MODE_CONTINUOUS_AUTO)){return undefined;}
      return exposureRange(session.getExposureBiasRange(),session.getExposureValue());
    }catch(_e){return undefined;}
  }
  /** Only use real public CameraKit AE target compensation in a configured
   * session. Reject stale controls or any command during a shutter/close.
   * Return the provider's effective quantized value, not the slider request. */
  setExposure(value:number,generation:number):NativeExposure{
    const r=this.current;
    if(!r||!r.started||r.closed||r.needsRestart||r.shot||r.zoomPending||!r.session||
        generation!==this.generation||generation!==r.generation){throw new Error('相机测光会话已改变');}
    const range=this.readExposure(r);
    if(!range){throw new Error('设备未公开可用的曝光补偿范围');}
    const target=exposureRequest(range,value);
    if(target===undefined){throw new Error('曝光补偿无效');}
    // ArkUI may emit both Click and End for one gesture. Do not send a
    // second identical camera command when the provider reports the same
    // quantized result. A changed device readback invalidates the dedup.
    if(Math.abs(target-range.actual)<0.0001 ||
       (r.lastExposureRequest===target&&r.lastExposureValue===range.actual)){return range;}
    try{
      r.session.setExposureBias(target);
      const readback=this.readExposure(r);
      if(!readback){throw new Error('未获得系统曝光补偿回读');}
      r.lastExposureRequest=target;r.lastExposureValue=readback.actual;
      return readback;
    }catch(e){r.lastExposureRequest=undefined;r.lastExposureValue=undefined;throw new Error('拍摄测光补偿设置未确认：'+String(e));}
  }
  private readZoom(r:SessionResources):NativeZoom|undefined{
    // Do not ask the vendor to alter the RAW field of view or pretend a
    // cropped JPEG is full sensor DNG. RAW cropping stays in the darkroom.
    if(r.format!==JPEG_FORMAT||!r.session||!r.started||r.closed){return undefined;}
    try{return zoomRange(r.session.getZoomRatioRange(),r.session.getZoomRatio());}
    catch(_e){return undefined;}
  }
  /** CameraKit's Zoom contract (API11+) requires waiting one or two frames
   * before getZoomRatio reflects a new target. Bounded asynchronous polling,
   * with no capture while the bounded update is in flight or using an obsolete session.
   * Readback proves a provider value, never physical lens/sensor identity. */
  async setZoom(value:number,generation:number):Promise<NativeZoomUpdate>{
    const r=this.current;
    if(!r||!r.started||r.closed||r.needsRestart||r.shot||r.zoomPending||!r.session||
      generation!==this.generation||generation!==r.generation){throw new Error('相机变焦会话已改变');}
    const range=this.readZoom(r);
    if(!range){throw new Error('设备未公开此 JPEG 会话的可用变焦范围');}
    const target=zoomRequest(range,value);
    if(target===undefined){throw new Error('变焦倍率无效');}
    if(zoomMatches(range.actual,target)){return {range:range,confirmed:true};}
    r.zoomPending=true;
    try{
      r.session.setZoomRatio(target);
      let actual:NativeZoom|undefined=undefined;
      for(let i=0;i<5;i++){
        // Never busy-loop the application or confuse camera preview start/end
        // events with individual frame arrival events.
        await new Promise<void>((resolve)=>{setTimeout(()=>{resolve();},110);});
        if(this.current!==r||generation!==this.generation||r.closed||!r.started){
          throw new Error('相机变焦会话已改变');
        }
        actual=this.readZoom(r);
        if(actual&&zoomMatches(actual.actual,target)){return {range:actual,confirmed:true};}
      }
      if(!actual){throw new Error('未获得系统变焦回读');}
      return {range:actual,confirmed:false};
    }finally{r.zoomPending=false;}
  }
  rotate():number|undefined{
    const r=this.current;
    if(!r||!r.started||r.closed||!r.preview){return undefined;}
    try{const rotation=r.preview.getPreviewRotation();r.preview.setPreviewRotation(rotation,false);return Number(rotation);}
    catch(_e){return undefined;}
  }
  async capture(develop?:CameraDevelopIntent):Promise<Document>{
    const r=this.current;
    if(!r||!r.started||r.closed||r.needsRestart||r.shot||r.zoomPending||!r.output){throw new Error('相机尚未就绪');}
    const output=r.output;
    // One explicitly requested shutter per configured session. The caller
    // leaves the viewfinder after success. Never attribute a late duplicate
    // from this shot to a second request.
    r.needsRestart=true;
    const shot=new Shot(r.format,()=>{r.needsRestart=true;},develop);r.shot=shot;
    // Also observe a synchronous failure before the public capture promise exists.
    shot.result.catch(()=>{});
    try{
      // No GPS attachment, no forced mirroring or second exposure. The
      // public API calculates capture rotation from the actual device.
      const rotation=output.getPhotoRotation();
      output.capture({quality:camera.QualityLevel.QUALITY_LEVEL_HIGH,rotation:rotation}).catch((e:Error):void=>{
        if(!shot.claimed){r.needsRestart=true;shot.fail(new Error('快门请求失败：'+String(e)));}
      });
      const doc=await shot.result;
      if(r.shot===shot){r.shot=undefined;}
      return doc;
    }catch(e){
      r.needsRestart=true;shot.fail(new Error(String(e)));
      throw new Error(String(e));
    }
  }
  private photoAvailable(r:SessionResources,err:BusinessError,photo:camera.Photo):void{
    const shot=r.shot;
    if(err){
      if(shot&&!shot.claimed){r.needsRestart=true;shot.fail(new Error('相机返回失败：'+String(err)));}
      if(photo){photo.release().catch(()=>{});}return;
    }
    if(!photo){if(shot&&!shot.claimed){r.needsRestart=true;shot.fail(new Error('设备没有返回照片'));}return;}
    if(r.closed||!shot||!shot.claim()){photo.release().catch(()=>{});return;}
    // Once a real callback is acquired, the explicit close waits for disk
    // retention. An original delivered after a timeout can still be saved;
    // it cannot be attributed to a later shutter (the session is retired).
    shot.delivery=this.retainPhoto(r,shot,photo);
  }
  private async retainPhoto(r:SessionResources,shot:Shot,photo:camera.Photo):Promise<void>{
    let doc:Document|undefined=undefined;let issue:Error|undefined=undefined;
    try{
      // The public JPEG component constant obtains producer-defined bytes;
      // it does not prove JPEG or RAW. Photo.raw is a system-only property
      // and intentionally never accessed. CaptureVault verifies file magic
      // and the editor uses actual LibRaw decode for TIFF/RAW containers.
      const component=await photo.main.getComponent(image.ComponentType.JPEG);
      const data=component.byteBuffer;
      if(!data||data.byteLength===0){throw new Error('设备未返回原片字节');}
      doc=await this.retain(data,shot.requested===DNG_FORMAT?'Argentroom-native.dng':'Argentroom-native.jpg',shot.develop);
    }catch(e){issue=new Error('原片保全未完成：'+String(e));}
    finally{try{await photo.release();}catch(_e){r.needsRestart=true;}}
    if(doc){shot.success(doc);}else{r.needsRestart=true;shot.fail(issue??new Error('原片保全未完成'));}
  }
  close(waitForShutter:boolean=true):Promise<void>{
    this.generation++;
    const shot=this.current?.shot;
    if(!waitForShutter&&shot&&!shot.claimed){
      // The page actually left the foreground. Do not keep waiting with an
      // active camera for an unreceived photo; already acquired bytes remain
      // leased until their durable retention completes.
      shot.fail(new Error('相机已关闭；未收到本次快门文件'));
    }
    const previous=this.pending;
    const task=previous.then(async():Promise<void>=>{await this.releaseCurrent();});
    this.pending=task.then(()=>{},()=>{});return task;
  }
  private async releaseCurrent():Promise<void>{
    const r=this.current;this.current=undefined;
    if(!r){return;}
    const shot=r.shot;
    if(shot){
      try{await shot.result;}catch(_e){}
      // The capture caller may clear r.shot while close awaits. Retain the
      // exact original shot and its delivery lease until completion.
      if(shot.delivery){await shot.delivery;}
    }
    r.closed=true;
    if(r.output&&r.listener){try{r.output.off('photoAvailable',r.listener);}catch(_e){}}
    if(r.session&&r.started){try{await r.session.stop();}catch(_e){}}
    if(r.output){try{await r.output.release();}catch(_e){}}
    if(r.preview){try{await r.preview.release();}catch(_e){}}
    if(r.input){try{await r.input.close();}catch(_e){}}
    if(r.session){try{await r.session.release();}catch(_e){}}
  }
}
