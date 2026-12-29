// HarmonyOS Stage native workflow. No WebView, network, or fake RAW fallback.
import { common, appManager } from '@kit.AbilityKit';
import { fileIo, picker, fileUri } from '@kit.CoreFileKit';
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { image } from '@kit.ImageKit';
import { colorSpaceManager } from '@kit.ArkGraphics2D';
import { camera, cameraPicker } from '@kit.CameraKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { buffer, util } from '@kit.ArkTS';
import native from 'libentry.so';
import { Recipe, RenderResult, CameraProjectProjection } from 'libentry.so';
import { CameraProjects, PortableCameraDocument } from './CameraProjects';
import { NativeProjects, LocalProject, LocalSource } from './NativeProjects';
import { studioProof } from './StudioProof';
import { jpegOrientation } from './JPEGOrientation';
import { mustUseRAW } from './PhotoKind';
import { CaptureVault, CapturedSource } from './CaptureVault';
import { CameraDevelopIntent, snapshotCameraDevelop } from './CameraDevelopPreset';
import { PROOF_CAP, PROOF_OUTPUT_CAP } from './ContactProofPolicy';

export interface StockFieldNote {
  basis:string;
  zh:string;
  en:string;
  title:string;
  url:string;
}
export interface Film {
  id: string;
  name: string;
  group: string;
  iso: number;
  experimental: boolean;
  order: number;
  cover: boolean;
  monochrome: boolean;
  note:StockFieldNote;
}
export interface Materials { films: Film[]; papers: Film[]; }
interface Asset {
  path: string;
  size: number;
  sha256: string;
}
interface AssetManifest {
  identity: string;
  assets: Asset[];
}
export interface Document {
  path: string;
  name: string;
  sha256: string;
  raw: boolean;
  retainedCapture: boolean;
  captureRecovered?:boolean;
  captureRecoveryEvidence?:string;
  captureFormat?:string;
  captureDevelop?:CameraDevelopIntent;
  portable?: CameraProjectProjection;
  portableNote?: string;
  portableID?: string;
  localID?: string;
  localRecipe?: Recipe;
  localPixelCeiling?: number;
}
export interface CaptureEntry {
  id: string;
  name: string;
  bytes: number;
  modified: number;
  proofURI?:string;
  film?:string;
  raw?:boolean;
}
export interface Raster {
  rgba: ArrayBuffer;
  width: number;
  height: number;
  // 0/undefined: colour-managed SDR sRGB, legacy raster processing.
  // 1/2/3: actual decoded JPEG sRGB/Display P3/Adobe RGB respectively.
  encoding?: number;
}
function bytesToHex(bytes: Uint8Array): string {
  let result = '';
  for (let i = 0; i < bytes.length; i++) {
    result += bytes[i].toString(16).padStart(2, '0');
  }
  return result;
}
async function sha(bytes: Uint8Array): Promise<string> {
  let md = cryptoFramework.createMd('SHA256');
  await md.update({ data: bytes });
  return bytesToHex((await md.digest()).data);
}
function mkdir(path: string): void {
  if (!fileIo.accessSync(path)) {
    fileIo.mkdirSync(path, true);
  }
}
function writeAll(fd: number, bytes: Uint8Array): void {
  let written = 0;
  while (written < bytes.length) {
    let n = fileIo.writeSync(fd, bytes.slice(written).buffer);
    if (n <= 0) { throw new Error('写入不完整'); }
    written += n;
  }
}
async function readDigest(path: string): Promise<string> {
  let src = fileIo.openSync(path, fileIo.OpenMode.READ_ONLY);
  let digest = cryptoFramework.createMd('SHA256');
  try {
    let chunk = new ArrayBuffer(1024 * 1024);
    for (;;) {
      let n = await fileIo.read(src.fd, chunk);
      if (n === 0) { break; }
      await digest.update({ data: new Uint8Array(chunk, 0, n) });
    }
    return bytesToHex((await digest.digest()).data);
  } finally { fileIo.closeSync(src); }
}
async function classifyOriginal(path:string,name:string):Promise<boolean> {
  const f = fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);
  try {
    const header = new ArrayBuffer(64);
    const size = await fileIo.read(f.fd,header);
    return mustUseRAW(name,new Uint8Array(header,0,size));
  } finally { fileIo.closeSync(f); }
}
export class NativeStudio {
  private context: common.UIAbilityContext;
  private root = '';
  private prepared = false;
  private projects: CameraProjects;
  private localProjects: NativeProjects;
  private captureVault:CaptureVault;
  private cropRaster?: Raster;
  private cropRasterKey: string = '';
  constructor(context: common.UIAbilityContext) { this.context = context; this.projects=new CameraProjects(context.filesDir);this.localProjects=new NativeProjects(context.filesDir,context.cacheDir);this.captureVault=new CaptureVault(context.filesDir); }
  async prepare(): Promise<Materials> {
    const rm = this.context.resourceManager;
    let manifest = JSON.parse(buffer.from(await rm.getRawFileContent('asset-manifest.json')).toString('utf8')) as AssetManifest;
    if (!/^[0-9a-f]{64}$/.test(manifest.identity)) { throw new Error('资产清单不合法'); }
    this.root = this.context.filesDir + '/optics-' + manifest.identity;
    mkdir(this.root);
    for (let asset of manifest.assets) {
      if (asset.path.startsWith('/') || asset.path.includes('..') || !/^[0-9a-f]{64}$/.test(asset.sha256)) {
        throw new Error('资产路径不合法');
      }
      let target = this.root + '/' + asset.path;
      if (fileIo.accessSync(target) && fileIo.statSync(target).size === asset.size) {
        // A size match alone is not sufficient to trust cached optics.
        if (await readDigest(target) === asset.sha256) { continue; }
      }
      let bytes = await rm.getRawFileContent('spektra/' + asset.path);
      if (bytes.length !== asset.size || await sha(bytes) !== asset.sha256) { throw new Error('光谱资产校验失败'); }
      mkdir(target.substring(0, target.lastIndexOf('/')));
      let tmp = target + '.part';
      let f = fileIo.openSync(tmp, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC);
      try { writeAll(f.fd, bytes); } finally { fileIo.closeSync(f); }
      if (await readDigest(tmp) !== asset.sha256) { throw new Error('光谱缓存写入校验失败'); }
      fileIo.renameSync(tmp, target);
    }
    native.configure(this.root);
    this.prepared = true;
    return JSON.parse(buffer.from(await rm.getRawFileContent('films.json')).toString('utf8')) as Materials;
  }
  async pickFile(): Promise<Document | undefined> {
    let options = new picker.DocumentSelectOptions();
    options.maxSelectNumber = 1;
    let chooser = new picker.DocumentViewPicker(this.context);
    let urls = await chooser.select(options);
    if (urls.length === 0) { return undefined; }
    const name=new fileUri.FileUri(urls[0]).name;
    if (name.toLowerCase().endsWith('.argentroom')) { return this.projectDocument(await this.projects.importURI(urls[0])); }
    return await this.copyOriginal(urls[0]);
  }
  async pickPhoto(): Promise<Document | undefined> {
    let options = new photoAccessHelper.PhotoSelectOptions();
    options.MIMEType = photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE;
    options.maxSelectNumber = 1;
    let chooser = new photoAccessHelper.PhotoViewPicker();
    let selected = await chooser.select(options);
    if (selected.photoUris.length === 0) { return undefined; }
    return await this.copyOriginal(selected.photoUris[0]);
  }
  async capture(develop?:CameraDevelopIntent): Promise<Document | undefined> {
    const frozen=snapshotCameraDevelop(develop);
    // Use a retained, app-private original FROM the shutter, not a temp
    // file that could be erased if copying or developing afterwards fails.
    const dir = this.context.filesDir + '/camera-originals'; mkdir(dir);
    const name = 'Argentroom-' + Date.now() + '-' + util.generateRandomUUID() + '.jpg';
    const path = dir + '/' + name;
    if(fileIo.accessSync(path)){throw new Error('相机原片标识冲突');}
    let blank = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC);
    fileIo.closeSync(blank);
    try {
      try{await this.captureVault.stageCameraIntent(name,name,frozen);}
      catch(_e){console.warn('Argentroom could not stage picker metadata; preserving original');}
      const uri = fileUri.getUriFromPath(path);
      let result = await cameraPicker.pick(this.context, [cameraPicker.PickerMediaType.PHOTO],
        { cameraPosition: camera.CameraPosition.CAMERA_POSITION_BACK, saveUri: uri });
      if (result.resultCode !== 0) { return undefined; }
      if (fileIo.statSync(path).size > 0) { return this.captureDocument(await this.captureVault.seal(name,'',false,name,frozen)); }
      if (result.resultUri.length === 0) { return undefined; }
      return await this.copyOriginal(result.resultUri, true,frozen);
    } finally {
      // Delete an unused placeholder, never a nonempty camera original.
      if (fileIo.accessSync(path) && fileIo.statSync(path).size === 0) {
        fileIo.unlinkSync(path);try{await this.captureVault.discardEmptyIntent(name);}catch(_e){console.warn('Argentroom picker metadata retained');}
      }
    }
  }
  private projectDocument(doc: PortableCameraDocument): Document {
    return { path:doc.path,name:doc.manifest.sourceName,sha256:doc.manifest.sourceSha256,
      raw:doc.manifest.raw,retainedCapture:false,portable:doc.manifest,portableNote:this.projects.compatibility(doc.manifest),portableID:doc.id };
  }
  async listCaptured(): Promise<CaptureEntry[]> {
    const dir = this.context.filesDir + '/camera-originals';
    const names = fileIo.accessSync(dir) ? await fileIo.listFile(dir):[];
    const entries: CaptureEntry[] = [];
    const local = await this.localProjects.list();
    for (const p of local) {
      let uri:string|undefined;
      if(p.proofPath){try{uri=fileUri.getUriFromPath(p.proofPath);}catch(_e){}}
      entries.push({id:'native:'+p.id,name:p.name,bytes:p.bytes,modified:p.modified,proofURI:uri,film:p.film,raw:p.raw});
    }
    const projects = await this.projects.list();
    for (const p of projects) { entries.push({id:'project:'+p.id,name:'Android 工程 · '+p.name,bytes:p.bytes,modified:p.modified}); }
    for (const id of names) {
      if (!/^[a-zA-Z0-9._-]{1,200}$/.test(id) || id === '.' || id === '..') { continue; }
      const stat = await fileIo.stat(dir + '/' + id);
      if (stat.isFile() && stat.size > 0 && stat.size <= 512 * 1024 * 1024) {
        entries.push({ id: id, name: id, bytes: stat.size, modified: stat.mtime });
      }
    }
    return entries.sort((a: CaptureEntry, b: CaptureEntry) => b.modified - a.modified);
  }
  private async localProjectDocument(project:LocalProject):Promise<Document>{
    const document:Document={path:this.localProjects.sourcePath(project),name:project.name,sha256:project.sha256,
      raw:project.raw,retainedCapture:false,localID:project.id,localRecipe:project.recipe,localPixelCeiling:project.pixelCeiling,
      portableID:project.portableID.length>0?project.portableID:undefined};
    if(project.portableID.length>0){
      try{
        const foreign=await this.projects.reopen(project.portableID);
        if(foreign.manifest.sourceSha256!==project.sha256||foreign.manifest.sourceBytes!==project.bytes){
          throw new Error('原 Android 工程来源不匹配');
        }
        document.portable=foreign.manifest;document.portableID=foreign.id;
        document.portableNote='本机调整单独保存 · 原 Android 配方未被覆盖';
      }catch(e){document.portableNote='本机工程原片和配方完整；原 Android 工程凭证暂不可用';}
    }
    return document;
  }
  private async saveProjectProof(project:LocalProject,pixel:image.PixelMap):Promise<void>{
    const info=await pixel.getImageInfo();
    const bytes=pixel.getPixelBytesNumber(),w=info.size.width,h=info.size.height;
    if(info.pixelFormat!==image.PixelMapFormat.RGBA_8888||bytes<4||bytes>16*1024*1024){return;}
    const plane=new ArrayBuffer(bytes);
    await pixel.readPixelsToBuffer(plane);
    const proof=studioProof(plane,w,h,bytes===4*w*h?w*4:pixel.getBytesNumberPerRow());
    const raster:Raster={width:proof.width,height:proof.height,rgba:proof.rgba};
    const small=await this.toPixel(raster);
    try{
      const packer=image.createImagePacker();
      try{
        const data=await packer.packToData(small,{format:'image/jpeg',quality:82});
        await this.localProjects.storeProof(project,data);
      }finally{await packer.release();}
    }finally{await small.release();}
  }
  async saveLocalProject(document:Document,recipe:Recipe,pixelCeiling:number,copy:boolean,preview?:image.PixelMap):Promise<Document>{
    const source:LocalSource={path:document.path,name:document.name,sha256:document.sha256,raw:document.raw,portableID:document.portableID};
    const project=await this.localProjects.save(source,recipe,pixelCeiling,copy?'':document.localID??'');
    if(preview){
      try{await this.saveProjectProof(project,preview);}
      catch(_cacheError){console.warn('Argentroom saved the project without a library proof');}
    }
    return this.localProjectDocument(project);
  }
  async openCaptured(id: string): Promise<Document> {
    if (id.startsWith('native:')) { return this.localProjectDocument(await this.localProjects.reopen(id.substring(7))); }
    if (id.startsWith('project:')) { return this.projectDocument(await this.projects.reopen(id.substring(8))); }
    if (!/^[a-zA-Z0-9._-]{1,200}$/.test(id) || id === '.' || id === '..') { throw new Error('非法原片标识'); }
    return this.captureDocument(await this.captureVault.open(id));
  }
  private captureDocument(record:CapturedSource):Document{
    return {path:this.captureVault.path(record.id),name:record.name,sha256:record.sha256,
      raw:record.raw,retainedCapture:true,captureRecovered:record.recovered,captureRecoveryEvidence:record.recoveryEvidence,captureFormat:record.format,captureDevelop:record.develop};
  }
  async retainNativeCapture(data:ArrayBuffer,reportedName:string,develop?:CameraDevelopIntent):Promise<Document>{
    return this.captureDocument(await this.captureVault.retainBytes(data,reportedName,develop));
  }
  async loadCameraDevelopPreference():Promise<CameraDevelopIntent|undefined>{return this.captureVault.loadDevelopPreference();}
  async saveCameraDevelopPreference(value:CameraDevelopIntent):Promise<void>{await this.captureVault.saveDevelopPreference(value);}
  private async copyOriginal(uri: string, retainedCapture: boolean = false,develop?:CameraDevelopIntent): Promise<Document> {
    const frozen=snapshotCameraDevelop(develop);
    let name = new fileUri.FileUri(uri).name;
    if (name.length === 0) { name = 'original'; }
    const dir = this.context.filesDir + (retainedCapture ? '/camera-originals' : '/originals');
    mkdir(dir);
    // Keep camera originals distinguishable from disposable document snapshots.
    const safeName = name.replace(/[^a-zA-Z0-9._-]/g, '_').substring(0, 90);
    let destination = dir + '/' + util.generateRandomUUID() + '-' + (safeName.length > 0 ? safeName : 'source');
    if(fileIo.accessSync(destination)){throw new Error('原片标识冲突');}
    const source = fileIo.openSync(uri, fileIo.OpenMode.READ_ONLY);
    let published = false;
    try {
      if(retainedCapture){
        const id=destination.substring(destination.lastIndexOf('/')+1);
        try{await this.captureVault.stageCameraIntent(id,name,frozen);}
        catch(_e){console.warn('Argentroom source metadata staging failed; preserving original');}
      }
      const dst = fileIo.openSync(destination, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC);
      let md = cryptoFramework.createMd('SHA256'), total = 0;
      try {
        const data = new ArrayBuffer(1024 * 1024);
        for (;;) {
          let n = await fileIo.read(source.fd, data);
          if (n === 0) { break; }
          total += n;
          if (total > 512 * 1024 * 1024) { throw new Error('原片超过 512 MiB 上限'); }
          const bytes = new Uint8Array(data, 0, n);
          await md.update({ data: bytes });
          writeAll(dst.fd, bytes);
        }
        if(retainedCapture){fileIo.fsyncSync(dst.fd);}
      } finally { fileIo.closeSync(dst); }
      let digest = bytesToHex((await md.digest()).data);
      if (total === 0 || await readDigest(destination) !== digest) { throw new Error('原片校验失败'); }
      if(retainedCapture){
        published=true;
        const id=destination.substring(destination.lastIndexOf('/')+1);
        return this.captureDocument(await this.captureVault.seal(id,digest,false,name,frozen));
      }
      const raw = await classifyOriginal(destination,name);
      published=true;
      return { path: destination, name: name, sha256: digest, raw: raw, retainedCapture: false };
    } finally {
      fileIo.closeSync(source);
      if(!published&&fileIo.accessSync(destination)){
        // A camera provider may have granted only one original URI. Keep
        // nonempty interrupted captures as explicit unsealed recovery files.
        try{if(!retainedCapture||fileIo.statSync(destination).size===0){fileIo.unlinkSync(destination);}}
        catch(_e){console.warn('Argentroom camera recovery file kept');}
      }
    }
  }
  discard(document: Document | undefined): void {
    if (document && !document.retainedCapture && document.path.startsWith(this.context.filesDir + '/originals/') && fileIo.accessSync(document.path)) {
      fileIo.unlinkSync(document.path);
    }
    if (document) { native.releasePreview();this.cropRaster=undefined;this.cropRasterKey=''; }
  }
  async copyOriginalProject(document: Document): Promise<boolean> {
    const id=document.portableID;
    if (!id || !document.portable) { return false; }
    const options=new picker.DocumentSaveOptions();
    options.newFileNames=[document.portable.sourceName.replace(/\.(dng|jpg)$/,'.argentroom')];
    const chooser=new picker.DocumentViewPicker(this.context);
    const results=await chooser.save(options);
    if (results.length!==1) { return false; }
    await this.projects.exportOriginal(id,results[0]);
    return true;
  }
  async copyDerivedProject(document:Document,recipe:Recipe,width:number,height:number):Promise<boolean>{
    const id=document.portableID;
    if(!id||!document.portable){return false;}
    const prepared=await this.projects.prepareDerived(id,recipe,width,height);
    if(prepared.project.manifest.sourceSha256!==document.sha256){throw new Error('当前原片不属于原 Android 工程');}
    const options=new picker.DocumentSaveOptions();
    options.newFileNames=[document.portable.sourceName.replace(/\.(dng|jpg)$/i,'-derived.argentroom')];
    const chooser=new picker.DocumentViewPicker(this.context);
    const results=await chooser.save(options);
    if(results.length!==1){return false;}
    await this.projects.exportPrepared(prepared,results[0]);
    return true;
  }
  async saveOriginal(document: Document): Promise<boolean> {
    // An explicit system chooser grants write access to exactly one new file.
    // It does not grant broad gallery permission or publish the photo.
    const options = new picker.DocumentSaveOptions();
    const cleanName = document.name.replace(/[^a-zA-Z0-9._-]/g, '_').substring(0, 90);
    options.newFileNames = ['Argentroom-' + util.generateRandomUUID() + '-' + (cleanName.length > 0 ? cleanName : 'original')];
    const chooser = new picker.DocumentViewPicker(this.context);
    const results = await chooser.save(options);
    if (results.length !== 1) { return false; }
    const sourceStat=fileIo.lstatSync(document.path);
    const totalBytes=sourceStat.size;
    if(!sourceStat.isFile()||sourceStat.isSymbolicLink()||totalBytes<1||totalBytes>512*1024*1024||
        await readDigest(document.path)!==document.sha256){throw new Error('原片首次封存校验失败');}
    if(fileIo.statSync(results[0]).size!==0){throw new Error('请选择新的空文件；不会覆盖现有文件。');}
    const source = fileIo.openSync(document.path, fileIo.OpenMode.READ_ONLY);
    try {
      const target = fileIo.openSync(results[0], fileIo.OpenMode.WRITE_ONLY);
      const digest = cryptoFramework.createMd('SHA256');let total=0;
      try {
        if(fileIo.statSync(target.fd).size!==0){throw new Error('目标已被写入；不会覆盖。');}
        const chunk = new ArrayBuffer(1024 * 1024);
        for (;;) {
          const n = await fileIo.read(source.fd, chunk);
          if (n === 0) { break; }
          total+=n;if(n<0||total>totalBytes){throw new Error('原片长度发生变化');}
          const bytes = new Uint8Array(chunk, 0, n);
          await digest.update({ data: bytes });
          writeAll(target.fd, bytes);
        }
        fileIo.fsyncSync(target.fd);
      } finally { fileIo.closeSync(target); }
      if (total!==totalBytes||bytesToHex((await digest.digest()).data) !== document.sha256) { throw new Error('原片源校验失败'); }
      // Document picker provides temporary read/write URI access. Check the
      // user's newly created copy rather than assuming writes were complete.
      if (await readDigest(results[0]) !== document.sha256) { throw new Error('原片副本校验失败'); }
      return true;
    } finally { fileIo.closeSync(source); }
  }
  async decodeSDR(document: Document, cap: number, edge: number, crop?:Recipe, preview:boolean=false): Promise<Raster> {
    if (document.raw) { throw new Error('RAW 必须进原始传感器解码路径'); }
    const src = fileIo.openSync(document.path, fileIo.OpenMode.READ_ONLY);
    const decoder = image.createImageSource(src.fd);
    if (!decoder) { fileIo.closeSync(src); throw new Error('无法创建系统图片解码器'); }
    try {
      let info = await decoder.getImageInfo();
      // A DNG/RAW asset with an opaque URI must never be mislabelled SDR.
      let mime = info.mimeType.toLowerCase();
      if (!['image/jpeg','image/jpg','image/png','image/webp','image/bmp','image/x-ms-bmp',
        'image/gif','image/heif','image/heic','image/avif','image/heif-sequence','image/heic-sequence'].includes(mime)) {
        throw new Error('原片格式不属于已确认的 SDR 路径，不使用系统内嵌缩略图');
      }
      let width = info.size.width, height = info.size.height;
      let ratio = Math.min(1, Math.sqrt(cap / (width * height)), edge / Math.max(width, height));
      const jpeg = mime === 'image/jpeg' || mime === 'image/jpg';
      let orientationValue = '';
      if (jpeg) {
        try { orientationValue = await decoder.getImageProperty(image.PropertyKey.ORIENTATION); } catch (_e) {}
      }
      const orientation = jpegOrientation(orientationValue);
      const manual=crop?.manualRotation??0;
      if(manual!==0&&manual!==90&&manual!==180&&manual!==270){throw new Error('无效原片旋转角度');}
      const manualSwap=manual===90||manual===270;
      const rotated=(orientation.clockwise===90||orientation.clockwise===270)!==manualSwap;
      let sourceCap=cap;
      if (crop?.cropActive) {
        const box=native.cropRect(rotated?height:width,rotated?width:height,
          crop.cropCenterX??0.5,crop.cropCenterY??0.5,crop.cropSizeX??0.7,crop.cropSizeY??0.5);
        sourceCap=preview?12_000_000:24_000_000;
        const long=Math.max(width,height);
        ratio=Math.min(1,Math.sqrt(cap/(box.width*box.height)),edge/Math.max(box.width,box.height),
          Math.sqrt(sourceCap/(width*height)),(preview?4096:16000)/long);
        if (ratio<1) { ratio=Math.max(1/long,ratio-1/long); }
      }
      const pixel = await decoder.createPixelMap({
        desiredSize: { width: Math.max(1, Math.floor(width * ratio)), height: Math.max(1, Math.floor(height * ratio)) },
        desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
        desiredDynamicRange: image.DecodingDynamicRange.SDR,
        editable: true
      });
      try {
        // PixelMap has no original EXIF header. Normalize the actual decoded
        // JPEG grid once, before making the original reference or developing
        // the film. The SDK's Image orientation only affects display.
        const before = (await pixel.getImageInfo()).size;
        if (orientation.horizontal || orientation.vertical) {
          await pixel.flip(orientation.horizontal, orientation.vertical);
        }
        if (orientation.clockwise !== 0) { await pixel.rotate(orientation.clockwise); }
        const oriented = (await pixel.getImageInfo()).size;
        const swaps = orientation.clockwise === 90 || orientation.clockwise === 270;
        if (oriented.width !== (swaps ? before.height : before.width) ||
          oriented.height !== (swaps ? before.width : before.height)) {
          throw new Error('原片方向转换后的尺寸不正确');
        }
        // Preserve a *known* wide-gamut JPEG's actual decoded pixel coordinates.
        // The system reports the PixelMap colourspace, not just the file name.
        // Other SDR input is genuinely converted to sRGB, never simply retagged.
        let encoding = jpeg ? 1 : 0;
        if (jpeg) {
          try {
            const reported = pixel.getColorSpace().getColorSpaceName();
            if (reported === colorSpaceManager.ColorSpace.DISPLAY_P3) { encoding = 2; }
            else if (reported === colorSpaceManager.ColorSpace.ADOBE_RGB_1998) { encoding = 3; }
          } catch (_e) { /* unknown, use actual SDR conversion below */ }
        }
        if (encoding < 2) {
          await pixel.applyColorSpace(colorSpaceManager.create(colorSpaceManager.ColorSpace.SRGB));
        }
        const meta = await pixel.getImageInfo();
        if (meta.pixelFormat !== image.PixelMapFormat.RGBA_8888) {
          throw new Error('系统未提供约定的 RGBA 像素格式');
        }
        width = meta.size.width; height = meta.size.height;
        if (crop?.cropActive) {
          const actual=native.cropRect(manualSwap?height:width,manualSwap?width:height,crop.cropCenterX??0.5,crop.cropCenterY??0.5,
            crop.cropSizeX??0.7,crop.cropSizeY??0.5);
          if (actual.width*actual.height>cap || Math.max(actual.width,actual.height)>edge) {
            throw new Error('实际裁切尺寸超过输出上限，请选择稍小尺寸');
          }
        }
        const compactBytes = width * height * 4;
        const storedBytes = pixel.getPixelBytesNumber();
        const stride = pixel.getBytesNumberPerRow();
        if (width <= 0 || height <= 0 || width * height > sourceCap || storedBytes > compactBytes + height * 4096 ||
          (storedBytes !== compactBytes && (stride < width * 4 || stride * height !== storedBytes))) {
          throw new Error('输入像素格式或尺寸不受支持');
        }
        const stored = new ArrayBuffer(storedBytes);
        await pixel.readPixelsToBuffer(stored);
        // Do not walk tens of millions of RGBA byte operations on the ArkTS
        // event loop. The native boundary is synchronous and owns no JS
        // pointer after returning. The input is a private fresh ArrayBuffer.
        // Compact images keep that same buffer; padded rows allocate exactly
        // one tight plane. Preserve the original black-background alpha rule.
        const rgba = native.normalizeRgba(stored,width,height,
          storedBytes === compactBytes ? width * 4 : stride,meta.alphaType === image.AlphaType.UNPREMUL);
        return { rgba: rgba, width: width, height: height, encoding: encoding };
      } finally { await pixel.release(); }
    } finally {
      await decoder.release();
      fileIo.closeSync(src);
    }
  }
  async toPixel(r: Raster): Promise<image.PixelMap> {
    // The platform default input buffer order is BGRA. Specify RGBA explicitly
    // and tag the *actual* coordinates rather than swapping red and blue.
    const pixel = await image.createPixelMap(r.rgba, {
      size: { width: r.width, height: r.height },
      srcPixelFormat: image.PixelMapFormat.RGBA_8888,
      pixelFormat: image.PixelMapFormat.RGBA_8888,
      alphaType: image.AlphaType.OPAQUE,
      editable: false
    });
    try {
      const space = r.encoding === 2 ? colorSpaceManager.ColorSpace.DISPLAY_P3 :
        r.encoding === 3 ? colorSpaceManager.ColorSpace.ADOBE_RGB_1998 : colorSpaceManager.ColorSpace.SRGB;
      pixel.setColorSpace(colorSpaceManager.create(space));
      const meta = await pixel.getImageInfo();
      if (meta.pixelFormat !== image.PixelMapFormat.RGBA_8888 ||
        meta.size.width !== r.width || meta.size.height !== r.height) {
        throw new Error('系统像素输出不符合已验证尺寸或通道顺序');
      }
      return pixel;
    } catch (e) {
      await pixel.release(); throw new Error(String(e));
    }
  }
  async rawBudget(): Promise<number> {
    // This is maximum process memory reported in MiB, not free RAM.
    // Use only a conservative fraction and let bounded LibRaw reject if
    // unavailable. Real phone thermal/memory qualification is still required.
    try {
      let maxMiB = await appManager.getAppMemorySize();
      if (maxMiB > 0) { return Math.min(1400, Math.floor(maxMiB / 2)) * 1_000_000; }
    } catch (_e) {}
    return 0;
  }
  async render(document: Document, cached: Raster | undefined, preview: boolean, cap: number, recipe: Recipe, includeReference: boolean = true): Promise<RenderResult> {
    if (!this.prepared) { throw new Error('光谱数据尚未准备'); }
    if (document.raw) {
      return await native.renderRaw(document.path, this.context.tempDir, preview, cap, await this.rawBudget(), recipe, includeReference, preview);
    }
    let raster:Raster;
    if (preview && recipe.cropActive) {
      const swapped=recipe.manualRotation===90||recipe.manualRotation===270;
      const key=document.path+':'+String(swapped?recipe.cropSizeY:recipe.cropSizeX)+':'+
        String(swapped?recipe.cropSizeX:recipe.cropSizeY)+':'+String(cap);
      if (this.cropRaster && key===this.cropRasterKey) { raster=this.cropRaster; }
      else {
        raster=await this.decodeSDR(document,cap,1400,recipe,true);
        this.cropRaster=raster;this.cropRasterKey=key;
      }
    } else if (preview && cached) { raster=cached;this.cropRaster=undefined;this.cropRasterKey=''; }
    else { raster=await this.decodeSDR(document,cap,preview?1400:9000,recipe,preview); }
    return await native.renderRgba(raster.rgba,raster.width,raster.height,recipe,raster.encoding??0,preview&&includeReference,preview);
  }
  /** Reuse ONE colour-managed SDR ingress or the native RAW preview's
   * path+cap+crop+WB cache. No reference image, histogram or extra film frame
   * is generated for the small proof workbench. Normal editor cache fields
   * are not overwritten. */
  async contactInput(document:Document,recipe:Recipe):Promise<Raster|undefined>{
    if(!this.prepared){throw new Error('光谱数据尚未准备');}
    return document.raw?undefined:await this.decodeSDR(document,PROOF_CAP,760,recipe,true);
  }
  async contactRender(document:Document,input:Raster|undefined,recipe:Recipe,stillCurrent:()=>boolean):Promise<RenderResult>{
    if(!this.prepared||!stillCurrent()||(recipe.frameFormat??'').length>0){throw new Error('试片配方不可用或已取消');}
    let result:RenderResult;
    if(document.raw){
      const budget=await this.rawBudget();
      if(!stillCurrent()){throw new Error('试片已取消');}
      result=await native.renderRaw(document.path,this.context.tempDir,true,PROOF_CAP,budget,recipe,false,false);
    }else{
      if(!input){throw new Error('原始颜色输入不可用');}
      result=await native.renderRgba(input.rgba,input.width,input.height,recipe,input.encoding??0,false,false);
    }
    if(result.width<1||result.height<1||result.width*result.height>PROOF_OUTPUT_CAP||result.reference.byteLength!==0){
      throw new Error('试片真实输出尺寸超过保护上限');
    }
    return result;
  }
  releaseContactPreview():void {native.releasePreview();}
  cancel(): void { native.cancel(); }
  async saveToGallery(result: RenderResult, onStage: (stage: string) => void): Promise<void> {
    // Real OS encoder and user-authorised album creation dialog, no broad
    // read/write photo permission or automatic publication.
    onStage('系统 JPEG 编码');
    const pixel = await this.toPixel({ rgba: result.rgba, width: result.width, height: result.height });
    const packer = image.createImagePacker();
    let path = this.context.tempDir + '/Argentroom-' + util.generateRandomUUID() + '.jpg';
    try {
      const f = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC);
      try { await packer.packToFile(pixel, f.fd, { format: 'image/jpeg', quality: 96 }); }
      finally { fileIo.closeSync(f); }
      const encodedLength = fileIo.statSync(path).size;
      if (encodedLength <= 0) { throw new Error('系统 JPEG 编码未生成数据'); }
      const srcUri = fileUri.getUriFromPath(path);
      const helper = photoAccessHelper.getPhotoAccessHelper(this.context);
      onStage('等待系统相册授权');
      let destination = await helper.showAssetsCreationDialog([srcUri], [{
        title: 'Argentroom-' + Date.now(), fileNameExtension: 'jpg',
        photoType: photoAccessHelper.PhotoType.IMAGE, subtype: photoAccessHelper.PhotoSubtype.DEFAULT
      }]);
      if (destination.length !== 1) { throw new Error('未授权保存到相册'); }
      onStage('写入相册 · 校验实际文件长度');
      const encoded = fileIo.openSync(path, fileIo.OpenMode.READ_ONLY);
      try {
        const out = fileIo.openSync(destination[0], fileIo.OpenMode.WRITE_ONLY | fileIo.OpenMode.TRUNC);
        try {
          await fileIo.copyFile(encoded.fd, out.fd);
          if (fileIo.statSync(out.fd).size !== encodedLength) { throw new Error('相册写入不完整'); }
        } finally { fileIo.closeSync(out); }
      } finally { fileIo.closeSync(encoded); }
    } finally {
      await packer.release(); await pixel.release();
      if (fileIo.accessSync(path)) { fileIo.unlinkSync(path); }
    }
  }
}
