// SPDX-License-Identifier: GPL-3.0-or-later
// Opt-in real native viewfinder. System CameraPicker remains the regular path.
import { abilityAccessCtrl, common } from '@kit.AbilityKit';
import { display } from '@kit.ArkUI';
import { NativeCamera, NativeLens, NativeConfiguration } from '../model/NativeCamera';
import { Document } from '../model/NativeStudio';
import { DNG_FORMAT, JPEG_FORMAT, SurfaceFit, NativeExposure, NativeZoom, fitSurface, exposureLabel, zoomLabel, nativeCaptureAutoOpen } from '../model/NativeCapturePolicy';
import { studioViewport } from '../model/StudioViewportPolicy';
import { CameraDevelopIntent, defaultCameraDevelop, cameraDevelopExposure } from '../model/CameraDevelopPreset';
class CameraSurface extends XComponentController {
  created:(id:string)=>void=(_id:string):void=>{};
  destroyed:(id:string)=>void=(_id:string):void=>{};
  onSurfaceCreated(id:string):void{this.created(id);}
  onSurfaceDestroyed(id:string):void{this.destroyed(id);}
}
@Component
export struct NativeCameraPage {
  retain:(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent)=>Promise<Document>=(_data:ArrayBuffer,_name:string,_develop?:CameraDevelopIntent):Promise<Document>=>
    Promise.reject(new Error('相机原片档案不可用'));
  exit:(doc:Document|undefined,note:string)=>void=(_doc:Document|undefined,_note:string):void=>{};
  closed:()=>void=():void=>{};
  develop:CameraDevelopIntent=defaultCameraDevelop();
  developName:string='Velvia 100';
  @State private lenses:NativeLens[]=[];
  @State private selected:number=0;
  @State private full:boolean=false;
  @State private format:number=JPEG_FORMAT;
  @State private configuring:boolean=true;
  @State private shooting:boolean=false;
  @State private closing:boolean=false;
  @State private configuration:NativeConfiguration|undefined=undefined;
  @State private exposure:NativeExposure|undefined=undefined;
  @State private exposureDraft:number=0;
  @State private zoom:NativeZoom|undefined=undefined;
  @State private zoomDraft:number=1;
  @State private zooming:boolean=false;
  @State private status:string='正在准备真实相机';
  @State private fit:SurfaceFit={width:1,height:1};
  @State private pageWidth:number=390;
  @State private pageHeight:number=800;
  @State private areaWidth:number=390;
  @State private areaHeight:number=520;
  private service?:NativeCamera;
  private surface:CameraSurface=new CameraSurface();
  private surfaceID:string='';
  private alive:boolean=false;
  private granted:boolean=false;
  private started:boolean=false;
  private generation:number=0;
  private displayListener:(_id:number)=>void=(_id:number):void=>{this.updateRotation();};
  private accent:string='#F3B96A';
  aboutToAppear():void{
    this.alive=true;
    this.surface.created=(id:string):void=>{
      if(!this.alive){return;}
      this.surfaceID=id;
      try{this.surface.setXComponentSurfaceRotation({lock:false});}catch(_e){}
      this.maybeStart();
    };
    this.surface.destroyed=(id:string):void=>{
      if(id!==this.surfaceID){return;}
      this.surfaceID='';this.generation++;this.started=false;this.zooming=false;this.configuration=undefined;this.exposure=undefined;this.zoom=undefined;
      this.service?.close(false);
    };
    try{display.on('change',this.displayListener);}catch(_e){}
    this.askPermission();
  }
  aboutToDisappear():void{
    this.alive=false;this.generation++;
    this.surface.created=(_id:string):void=>{};this.surface.destroyed=(_id:string):void=>{};
    try{display.off('change',this.displayListener);}catch(_e){}
    this.finishBackgroundClose();
  }
  private async finishBackgroundClose():Promise<void>{
    try{await this.service?.close(false);}finally{this.closed();}
  }
  private async askPermission():Promise<void>{
    try{
      const context=this.getUIContext().getHostContext() as common.UIAbilityContext;
      // Prompt only after the explicit experimental native-camera entry.
      const permission=await abilityAccessCtrl.createAtManager().requestPermissionsFromUser(context,['ohos.permission.CAMERA']);
      if(!this.alive||this.closing){return;}
      if(permission.authResults.length!==1||permission.authResults[0]!==0){
        this.status='相机权限未授权 · 可返回继续使用系统相机';this.configuring=false;return;
      }
      this.granted=true;
      this.service=new NativeCamera(context,this.retain);this.lenses=this.service.discover();
      if(this.lenses.length===0){this.status='系统未公开可用的拍照/预览组合';this.configuring=false;return;}
      this.format=this.lenses[0].hasJPEG?JPEG_FORMAT:DNG_FORMAT;this.maybeStart();
    }catch(e){if(this.alive){this.status='相机初始化未完成：'+String(e);this.configuring=false;}}
  }
  private maybeStart():void{
    if(!this.alive||this.closing||!this.granted||this.started||!this.surfaceID||!this.service||this.lenses.length===0){return;}
    this.started=true;this.configure();
  }
  private async configure():Promise<void>{
    const lens=this.lenses[this.selected],service=this.service;
    if(!this.alive||!lens||!service||!this.surfaceID||this.closing||this.shooting||this.zooming){return;}
    const generation=++this.generation;
    this.configuring=true;this.configuration=undefined;this.exposure=undefined;this.zoom=undefined;this.status='正在绑定实际镜头和输出流';
    try{
      const c=await service.configure(lens,this.format,this.full,this.surfaceID);
      if(!this.alive||generation!==this.generation||this.closing){return;}
      this.configuration=c;this.exposure=c.exposure;this.exposureDraft=c.exposure?.actual??0;
      this.zoom=c.zoom;this.zoomDraft=c.zoom?.actual??1;
      this.updateFit();this.status='真实取景 · 无实时胶片渲染';
    }catch(e){if(this.alive&&generation===this.generation&&!this.closing){
      this.status=String(e)+'。请选择其他已列出的格式或返回系统相机。';
    }}finally{if(this.alive&&generation===this.generation&&!this.closing){this.configuring=false;}}
  }
  private updateFit():void{
    const c=this.configuration;
    this.fit=fitSurface(this.areaWidth,this.areaHeight,c?.previewWidth??4,c?.previewHeight??3,c?.rotation??90);
  }
  private updateRotation():void{
    if(!this.alive||this.closing||this.configuring||!this.configuration){return;}
    const old=this.configuration;const rotation=this.service?.rotate();
    if(rotation!==undefined&&rotation!==old.rotation){
      this.configuration={width:old.width,height:old.height,format:old.format,previewWidth:old.previewWidth,
        previewHeight:old.previewHeight,rotation:rotation,generation:old.generation,exposure:this.exposure,zoom:this.zoom};this.updateFit();
    }
  }
  private commitExposure(value:number):void{
    const config=this.configuration,service=this.service;
    if(!this.alive||this.closing||this.configuring||this.shooting||this.zooming||!config||!service||!this.exposure){return;}
    try{
      const measured=service.setExposure(value,config.generation);
      this.exposure=measured;this.exposureDraft=measured.actual;
      this.status='系统回读拍摄测光补偿 '+exposureLabel(measured.actual)+' · 非胶片显影曝光';
    }catch(e){
      this.exposureDraft=this.exposure.actual;this.status=String(e);
    }
  }
  private async commitZoom(value:number):Promise<void>{
    const config=this.configuration,service=this.service;
    if(!this.alive||this.closing||this.configuring||this.shooting||this.zooming||!config||!service||!this.zoom){return;}
    const epoch=this.generation;this.zooming=true;
    this.status='等待系统变焦回读';
    try{
      const result=await service.setZoom(value,config.generation);
      if(!this.alive||this.closing||epoch!==this.generation){return;}
      this.zoom=result.range;this.zoomDraft=result.range.actual;
      this.status='系统会话变焦 '+zoomLabel(result.range.actual)+(result.confirmed?'':' · 请求未确认')+
        ' · 非光学倍率保证';
    }catch(e){
      if(this.alive&&!this.closing&&epoch===this.generation){this.zoom=undefined;this.zoomDraft=1;this.status='当前会话倍率未确认。切换镜头或像素请求可重新建立会话。 '+String(e);}
    }finally{if(this.alive&&epoch===this.generation){this.zooming=false;}}
  }
  private async shutter():Promise<void>{
    const service=this.service;
    if(!this.alive||!service||!this.configuration||this.configuring||this.shooting||this.zooming||this.closing){return;}
    const requested=this.format;
    this.shooting=true;this.status='等待真实快门回调并封存原片';
    try{
      const doc=await service.capture(this.develop);
      if(!this.alive||this.closing){return;}
      // A mismatching driver delivery remains a sealed actual source but
      // must not silently become a requested RAW/JPEG editor session.
      if(!nativeCaptureAutoOpen(requested,doc.raw,doc.captureFormat)){
        await this.leave(undefined,'设备实际返回 '+(doc.captureFormat??'未识别容器')+
          '，与请求格式不符。原片已保留，请从相机原片库显式打开。');return;
      }
      const note=requested===DNG_FORMAT?'已封存 RAW 候选容器；由实际 LibRaw 解码验证':'已封存原片；正在进入光谱暗房';
      await this.leave(doc,note);
    }catch(e){if(this.alive&&!this.closing){
      this.status=String(e)+' 原片库中已收到的文件不会被自动清除。';
      // A timed-out or failed session is never reused for another shutter.
      this.configuration=undefined;this.exposure=undefined;this.zoom=undefined;await service.close();
    }}finally{if(this.alive&&!this.closing){this.shooting=false;}}
  }
  private async leave(doc:Document|undefined=undefined,note:string=''):Promise<void>{
    if(this.closing){return;}
    this.closing=true;this.generation++;this.status='正在关闭原生相机会话';
    await this.service?.close(doc!==undefined);
    if(this.alive){this.exit(doc,note);}
  }
  @Builder private Settings(){
    Column({space:10}){
      Row({space:8}){
        Select(this.lenses.map((lens:NativeLens):SelectOption=>({value:lens.label})))
          .selected(this.selected).value(this.lenses[this.selected]?.label??'镜头')
          .accessibilityText('选择可用镜头，当前'+(this.lenses[this.selected]?.label??'未连接'))
          .layoutWeight(1).height(48).fontColor('#F4F0EA').backgroundColor('#2F2924')
          .enabled(this.lenses.length>0&&!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
          .onSelect((index:number)=>{
            if(index===this.selected||index<0||index>=this.lenses.length){return;}
            this.selected=index;const lens=this.lenses[index];
            if(this.format===DNG_FORMAT&&!lens.hasDNG){this.format=JPEG_FORMAT;}
            if(this.format===JPEG_FORMAT&&!lens.hasJPEG){this.format=DNG_FORMAT;}
            this.configure();
          })
      }.width('100%')
      Row({space:8}){
        Button('JPEG').layoutWeight(1).height(48).fontColor(this.format===JPEG_FORMAT?'#211A13':'#F4F0EA')
          .backgroundColor(this.format===JPEG_FORMAT?this.accent:'#2F2924')
          .accessibilityText(this.format===JPEG_FORMAT?'JPEG，已选择':'JPEG 拍摄')
          .enabled((this.lenses[this.selected]?.hasJPEG??false)&&!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
          .onClick(()=>{if(this.format!==JPEG_FORMAT){this.format=JPEG_FORMAT;this.configure();}})
        Button('DNG').layoutWeight(1).height(48).fontColor(this.format===DNG_FORMAT?'#211A13':'#F4F0EA')
          .backgroundColor(this.format===DNG_FORMAT?this.accent:'#2F2924')
          .accessibilityText((this.lenses[this.selected]?.hasDNG??false)?(this.format===DNG_FORMAT?'DNG，已选择':'尝试 DNG 拍摄'):'该镜头未公开 DNG 输出')
          .enabled((this.lenses[this.selected]?.hasDNG??false)&&!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
          .onClick(()=>{if(this.format!==DNG_FORMAT){this.format=DNG_FORMAT;this.configure();}})
      }.width('100%')
      if(this.lenses.length>0&&!this.lenses[this.selected]?.hasDNG){
        Text('此镜头未提供 DNG 拍摄，可从文件导入 RAW。').fontSize(12).fontColor('#C9BCAF').width('100%')
      }
      Row({space:8}){
        Button(this.full?'已选最高可用请求':'标准像素请求').fontSize(12).height(44)
          .fontColor('#F4F0EA').backgroundColor('#2F2924')
          .enabled(this.lenses.length>0&&!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
          .onClick(()=>{this.full=!this.full;this.configure();})
        Column({space:3}){
          Text(this.configuration?('请求 '+this.configuration.width+'×'+this.configuration.height):'未确认输出流')
            .fontSize(12).fontColor(this.accent)
          Text('实际文件以回调和解码为准').fontSize(11).fontColor('#B6ACA0')
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      }.width('100%')
      if(this.exposure){
        Column({space:3}){
          Row({space:8}){
            Text('拍摄测光补偿').fontSize(12).fontColor('#F4F0EA')
            Blank()
            Text('系统 '+exposureLabel(this.exposure.actual)).fontSize(12).fontColor(this.accent)
            Button('归零').height(44).accessibilityText('重置拍摄测光补偿').fontSize(12).fontColor('#F4F0EA').backgroundColor('#2F2924')
              .enabled(!this.closing&&!this.configuring&&!this.shooting&&!this.zooming&&this.exposure.minimum<=0&&this.exposure.maximum>=0)
              .onClick(()=>this.commitExposure(0))
          }.width('100%')
          Slider({value:this.exposureDraft,min:this.exposure.minimum,max:this.exposure.maximum,
            step:Math.min(0.1,this.exposure.maximum-this.exposure.minimum),style:SliderStyle.OutSet})
            .selectedColor(this.accent).trackColor('#49413A').accessibilityText('拍摄测光补偿请求')
            .enabled(!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
            .onChange((v:number,mode:SliderChangeMode)=>{
              this.exposureDraft=v;
              if(mode===SliderChangeMode.End||mode===SliderChangeMode.Click){this.commitExposure(v);}
            })
          Text('请求 '+exposureLabel(this.exposureDraft)+' · 以设备量化后的回读为准')
            .fontSize(11).fontColor('#B6ACA0').width('100%')
        }.width('100%')
      }
      if(this.zoom){
        Row({space:8}){
          Column({space:2}){
            Text('JPEG 会话变焦').fontSize(11).fontColor('#C9BCAF')
            Text(zoomLabel(this.zoom.actual)).fontSize(17).fontWeight(FontWeight.Medium).fontColor(this.accent)
          }.width(92).alignItems(HorizontalAlign.Start)
          Slider({value:this.zoomDraft,min:this.zoom.minimum,max:this.zoom.maximum,
            step:Math.min(0.01,this.zoom.maximum-this.zoom.minimum),style:SliderStyle.OutSet})
            .layoutWeight(1).selectedColor(this.accent).trackColor('#49413A')
            .accessibilityText('JPEG 会话变焦请求')
            .enabled(!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
            .onChange((v:number,mode:SliderChangeMode)=>{
              this.zoomDraft=v;
              if(mode===SliderChangeMode.End||mode===SliderChangeMode.Click){this.commitZoom(v);}
            })
          if(this.zoom.minimum<=1&&this.zoom.maximum>=1){
            Button('1×').height(44).accessibilityText('恢复一倍变焦').fontSize(12).fontColor('#F4F0EA').backgroundColor('#2F2924')
              .enabled(!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
              .onClick(()=>this.commitZoom(1))
          }
        }.width('100%')
      }else if(this.format===DNG_FORMAT&&this.configuration){
        Text('DNG 保留该镜头的系统默认视角；可在暗房裁切。')
          .fontSize(11).fontColor('#B6ACA0').width('100%')
      }
    }.width('100%').padding(10)
  }
  @Builder private ShutterFooter(){
      Row({space:8}){
        Text(this.status).fontSize(12).fontColor('#E6DDD2').layoutWeight(1).maxLines(4)
        if(this.configuring||this.shooting||this.zooming||this.closing){LoadingProgress().width(24).height(24).color(this.accent);}
        Button('●').width(64).height(64).borderRadius(32).border({width:3,color:'#EEE7DE'})
          .backgroundColor('#FFF9EF').fontColor('#241C15').fontSize(30)
          .accessibilityText('拍摄并保留本次原片')
          .enabled(this.configuration!==undefined&&!this.closing&&!this.configuring&&!this.shooting&&!this.zooming)
          .onClick(()=>this.shutter())
      }.width('100%')
  }
  private side():boolean{return studioViewport(this.pageWidth,this.pageHeight).cameraSide;}
  build(){
    Column({space:10}){
      Row({space:8}){
        Column({space:3}){
          Text('CAMERA / LAB').fontSize(11).fontColor(this.accent).letterSpacing(3)
          Text('原生相机 · 实验').fontSize(20).fontColor('#F4F0EA').fontWeight(FontWeight.Medium)
          Text(this.developName+' · 底片 '+cameraDevelopExposure(this.develop.filmEV)+(this.develop.frame?' · '+this.develop.frame.format:'')).fontSize(12).fontColor(this.accent).maxLines(2)
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)
        Button('返回').height(44).backgroundColor('#2F2924').fontColor('#F4F0EA')
          .enabled(!this.closing).onClick(()=>this.leave())
      }.width('100%')
      Flex({direction:this.side()?FlexDirection.Row:FlexDirection.Column,alignItems:ItemAlign.Stretch}){
      Stack(){
        XComponent({id:'argent-native-camera-surface',type:XComponentType.SURFACE,controller:this.surface})
          .width(this.fit.width).height(this.fit.height)
          .onAreaChange((_old:Area,next:Area)=>{
            try{this.surface.setXComponentSurfaceRect({surfaceWidth:Math.max(1,Math.round(this.getUIContext().vp2px(Number(next.width)))),
              surfaceHeight:Math.max(1,Math.round(this.getUIContext().vp2px(Number(next.height))))});}catch(_e){}
          })
        if(!this.configuration){
          Text(this.configuring?'连接系统相机…':'未连接相机').fontSize(14).fontColor('#C9BCAF')
            .padding(10).backgroundColor('#C0211F1C').borderRadius(10)
        }
      }.width(this.side()?0:'100%').height(this.side()?'100%':0).flexGrow(1).flexShrink(1).backgroundColor('#080807').borderRadius(16).clip(true)
        .onAreaChange((_old:Area,next:Area)=>{
          this.areaWidth=Number(next.width);this.areaHeight=Number(next.height);this.updateRotation();this.updateFit();
        })
        Column({space:4}){
          Scroll(){this.Settings();}.layoutWeight(1).width('100%').scrollBar(BarState.Auto)
          this.ShutterFooter()
        }.padding(8).backgroundColor('#24201C').borderRadius(22)
          .width(this.side()?studioViewport(this.pageWidth,this.pageHeight).cameraPanelWidth:'100%')
          .height(this.side()?'100%':studioViewport(this.pageWidth,this.pageHeight).cameraPanelHeight)
          .flexShrink(0).margin({left:this.side()?8:0,top:this.side()?0:8})
      }.layoutWeight(1).width('100%')
      if(!this.side()){
        Text('仅本地处理 · 不增加数字像素 · 原片单独保全').fontSize(11).fontColor('#AFA497').maxLines(2).width('100%')
      }
    }.width('100%').height('100%').padding(12).backgroundColor('#141210')
      .onAreaChange((_old:Area,next:Area)=>{this.pageWidth=Number(next.width);this.pageHeight=Number(next.height);})
  }
}
