// SPDX-License-Identifier: GPL-3.0-or-later
// App-owned captured originals have a durable initial source identity. No
// receipt mismatch is repaired by replacing its SHA with the current file.
import { fileIo } from '@kit.CoreFileKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { buffer, util } from '@kit.ArkTS';
import { CameraDevelopIntent, validCameraDevelop, snapshotCameraDevelop, sameCameraDevelop, unresolvedCameraDevelop } from './CameraDevelopPreset';

const MAX_SOURCE=512*1024*1024;
const MAX_RECEIPT=8192;
export interface CapturedSource {
  version:number;
  id:string;
  name:string;
  bytes:number;
  sha256:string;
  format:string;
  raw:boolean;
  recovered:boolean;
  recoveryEvidence?:string; // delivered-sha vs picker-target, old absent
  develop?:CameraDevelopIntent; // optional creative shutter intent, not camera sensor metadata
}
interface Evidence{bytes:number;sha256:string;header:Uint8Array}
interface PendingCaptureIntent{
  version:number;id:string;name:string;expectedSHA:string;expectedBytes:number;develop?:CameraDevelopIntent
}
export interface CaptureFormat{format:string;extension:string;raw:boolean}
function validID(id:string):boolean{
  return /^[A-Za-z0-9._-]{1,200}$/.test(id)&&id!=='.'&&id!=='..'&&!id.startsWith('.');
}
function validHash(hash:string):boolean{return /^[0-9a-f]{64}$/.test(hash);}
function hex(bytes:Uint8Array):string{let result='';for(let x of bytes){result+=x.toString(16).padStart(2,'0');}return result;}
async function hashBytes(bytes:Uint8Array):Promise<string>{
  const md=cryptoFramework.createMd('SHA256');await md.update({data:bytes});return hex((await md.digest()).data);
}
function begins(bytes:Uint8Array,magic:number[]):boolean{
  if(bytes.length<magic.length){return false;}
  for(let i=0;i<magic.length;i++){if(bytes[i]!==magic[i]){return false;}}
  return true;
}
function four(bytes:Uint8Array,offset:number):string{
  return bytes.length<offset+4?'':String.fromCharCode(bytes[offset],bytes[offset+1],bytes[offset+2],bytes[offset+3]);
}
export function captureFormat(header:Uint8Array,name:string):CaptureFormat{
  if(begins(header,[255,216,255])){return {format:'jpeg',extension:'jpg',raw:false};}
  if(begins(header,[137,80,78,71,13,10,26,10])){return {format:'png',extension:'png',raw:false};}
  if(begins(header,[66,77])){return {format:'bmp',extension:'bmp',raw:false};}
  if(four(header,0)==='GIF8'){return {format:'gif',extension:'gif',raw:false};}
  if(four(header,0)==='RIFF'&&four(header,8)==='WEBP'){return {format:'webp',extension:'webp',raw:false};}
  if(four(header,4)==='ftyp'){
    const major=four(header,8);
    if(['heic','heix','hevc','hevx'].includes(major)){return {format:'heif',extension:'heic',raw:false};}
    if(['mif1','msf1'].includes(major)){return {format:'heif',extension:'heif',raw:false};}
    if(['avif','avis'].includes(major)){return {format:'avif',extension:'avif',raw:false};}
  }
  // TIFF-derived containers require actual LibRaw decoding. The filename
  // alone never certifies that a photo contains sensor data.
  if(begins(header,[73,73,42,0])||begins(header,[77,77,0,42])){
    return {format:'raw-container',extension:name.toLowerCase().endsWith('.dng')?'dng':'tif',raw:true};
  }
  const extension=name.substring(name.lastIndexOf('.')+1).toLowerCase();
  if(['arw','nef','nrw','cr2','cr3','raf','rw2','orf','ori','3fr','iiq','pef','x3f','srw','raw'].includes(extension)){
    return {format:'raw-container',extension:extension,raw:true};
  }
  return {format:'unknown-container',extension:'bin',raw:true};
}
function displayName(name:string,format:CaptureFormat):string{
  let base=name.replace(/[\\/\u0000-\u001f]/g,'_').substring(0,120);
  const dot=base.lastIndexOf('.');
  if(dot>0){base=base.substring(0,dot);}
  return (base.length>0?base:'Argentroom-original')+'.'+format.extension;
}
function regular(path:string,cap:number):number{
  const st=fileIo.lstatSync(path);
  if(!st.isFile()||st.isSymbolicLink()||st.size<1||st.size>cap){throw new Error('相机原片或凭证尺寸不受支持');}
  return st.size;
}
function ensureDirectory(path:string):void{
  if(!fileIo.accessSync(path)){fileIo.mkdirSync(path,true);}
  const st=fileIo.lstatSync(path);
  if(!st.isDirectory()||st.isSymbolicLink()){throw new Error('相机原片目录无效');}
}
function writeAll(fd:number,bytes:Uint8Array):void{
  let offset=0;
  while(offset<bytes.length){
    const n=fileIo.writeSync(fd,bytes.slice(offset).buffer);
    if(n<=0){throw new Error('相机原片写入不完整');}offset+=n;
  }
}
async function readSmall(path:string):Promise<Uint8Array>{
  const length=regular(path,MAX_RECEIPT);
  const fd=fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);
  const out=new Uint8Array(length);let offset=0;
  try{
    while(offset<length){
      const chunk=new ArrayBuffer(length-offset);
      const n=await fileIo.read(fd.fd,chunk);
      if(n<=0||n>chunk.byteLength){throw new Error('相机凭证读取不完整');}
      out.set(new Uint8Array(chunk,0,n),offset);offset+=n;
    }
    const trailing=new ArrayBuffer(1);
    if(await fileIo.read(fd.fd,trailing)!==0){throw new Error('相机凭证长度变化');}
  }finally{fileIo.closeSync(fd);}
  return out;
}
async function evidence(path:string,sync:boolean):Promise<Evidence>{
  const bytes=regular(path,MAX_SOURCE),fd=fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);
  const md=cryptoFramework.createMd('SHA256'),header=new Uint8Array(Math.min(64,bytes));let total=0;
  try{
    if(sync){fileIo.fsyncSync(fd.fd);}
    if(fileIo.statSync(fd.fd).size!==bytes){throw new Error('相机原片打开时发生变化');}
    const chunk=new ArrayBuffer(1024*1024);
    for(;;){
      const n=await fileIo.read(fd.fd,chunk);if(n===0){break;}
      if(n<0||n>chunk.byteLength||total+n>bytes){throw new Error('相机原片读取超出原始尺寸');}
      if(total<header.length){header.set(new Uint8Array(chunk,0,Math.min(n,header.length-total)),total);}
      await md.update({data:new Uint8Array(chunk,0,n)});total+=n;
    }
    if(total!==bytes||fileIo.statSync(fd.fd).size!==bytes||regular(path,MAX_SOURCE)!==bytes){
      throw new Error('相机原片尺寸变化');
    }
    return {bytes:bytes,sha256:hex((await md.digest()).data),header:header};
  }finally{fileIo.closeSync(fd);}
}
function validateReceipt(record:CapturedSource,id:string):void{
  if(record.version!==1||record.id!==id||!validID(id)||typeof record.name!=='string'||record.name.length<1||
      record.name.length>160||!validHash(record.sha256)||!Number.isInteger(record.bytes)||
      record.bytes<1||record.bytes>MAX_SOURCE||typeof record.raw!=='boolean'||typeof record.recovered!=='boolean'||
      (record.recoveryEvidence!==undefined&&(!record.recovered||!['delivered-sha','picker-target'].includes(record.recoveryEvidence)))||
      !['jpeg','png','bmp','gif','webp','heif','avif','raw-container','unknown-container'].includes(record.format)){
    throw new Error('相机原片凭证无效');
  }
}
export class CaptureVault {
  private originals:string;
  private receipts:string;
  constructor(filesDir:string){this.originals=filesDir+'/camera-originals';this.receipts=this.originals+'/.receipts';}
  path(id:string):string{
    if(!validID(id)){throw new Error('相机原片标识无效');}
    return this.originals+'/'+id;
  }
  private receiptPath(id:string):string{
    if(!validID(id)){throw new Error('相机原片标识无效');}
    return this.receipts+'/'+id+'.receipt';
  }
  private async read(id:string):Promise<CapturedSource>{
    const bytes=await readSmall(this.receiptPath(id));
    if(bytes.length<66||bytes[64]!==10){throw new Error('相机原片凭证缺失');}
    const expected=buffer.from(bytes.slice(0,64)).toString('utf8'),payload=bytes.slice(65);
    if(!validHash(expected)||await hashBytes(payload)!==expected){throw new Error('相机原片凭证 SHA-256 不匹配');}
    const record=JSON.parse(buffer.from(payload).toString('utf8')) as CapturedSource;
    validateReceipt(record,id);
    // A malformed optional creative record must not erase the verified source.
    record.develop=snapshotCameraDevelop(record.develop);return record;
  }
  private pendingPath(id:string):string{
    if(!validID(id)){throw new Error('相机中断记录标识无效');}
    return this.receipts+'/'+id+'.pending';
  }
  private async readPending(id:string):Promise<PendingCaptureIntent|undefined>{
    const path=this.pendingPath(id);
    if(!fileIo.accessSync(path)){return undefined;}
    const bytes=await readSmall(path);
    if(bytes.length<=65||bytes[64]!==10){throw new Error('相机中断记录无效');}
    const expected=buffer.from(bytes.subarray(0,64)).toString('utf8'),payload=bytes.subarray(65);
    if(!validHash(expected)||await hashBytes(payload)!==expected){throw new Error('相机中断记录 SHA 校验失败');}
    const record=JSON.parse(buffer.from(payload).toString('utf8')) as PendingCaptureIntent;
    if(!record||record.version!==1||record.id!==id||!validID(record.id)||typeof record.name!=='string'||
      record.name.length<1||record.name.length>160||typeof record.expectedSHA!=='string'||!Number.isInteger(record.expectedBytes)||
      !((record.expectedSHA===''&&record.expectedBytes===0)||
        (validHash(record.expectedSHA)&&record.expectedBytes>0&&record.expectedBytes<=MAX_SOURCE))){
      throw new Error('相机中断记录不匹配');
    }
    record.develop=snapshotCameraDevelop(record.develop);return record;
  }
  private samePending(a:PendingCaptureIntent,b:PendingCaptureIntent):boolean{
    return a.version===b.version&&a.id===b.id&&a.name===b.name&&a.expectedSHA===b.expectedSHA&&
      a.expectedBytes===b.expectedBytes&&sameCameraDevelop(a.develop,b.develop);
  }
  // A system picker target is a private, unique ID but cannot establish a
  // first-shot hash before delivery. Native callback bytes can. Keep
  // these two kinds of evidence distinct through interruption recovery.
  async stageCameraIntent(id:string,name:string,develop?:CameraDevelopIntent,expectedSHA:string='',expectedBytes:number=0):Promise<void>{
    const path=this.pendingPath(id);ensureDirectory(this.originals);ensureDirectory(this.receipts);
    if(fileIo.accessSync(this.receiptPath(id))){throw new Error('相机原片已封存');}
    if(!((expectedSHA===''&&expectedBytes===0)||(validHash(expectedSHA)&&Number.isInteger(expectedBytes)&&
         expectedBytes>0&&expectedBytes<=MAX_SOURCE))){throw new Error('相机中断来源信息非法');}
    const label=name.replace(/[\\/\u0000-\u001f]/g,'_').substring(0,160);
    const record:PendingCaptureIntent={version:1,id:id,name:label.length>0?label:id,expectedSHA:expectedSHA,
      expectedBytes:expectedBytes,develop:snapshotCameraDevelop(develop)};
    const previous=await this.readPending(id);
    if(previous){
      if(!this.samePending(previous,record)){throw new Error('相机中断记录冲突');}return;
    }
    const data=new util.TextEncoder().encodeInto(JSON.stringify(record));
    const prefix=new util.TextEncoder().encodeInto((await hashBytes(data))+'\n');
    if(prefix.length+data.length>MAX_RECEIPT){throw new Error('相机中断记录超过上限');}
    const part=this.receipts+'/'+util.generateRandomUUID()+'.part';
    const fd=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
    try{
      try{writeAll(fd.fd,prefix);writeAll(fd.fd,data);fileIo.fsyncSync(fd.fd);}finally{fileIo.closeSync(fd);}
      if(fileIo.accessSync(path)){
        const current=await this.readPending(id);
        if(!current||!this.samePending(current,record)){throw new Error('相机中断记录冲突');}
        return;
      }
      fileIo.renameSync(part,path);
      const committed=await this.readPending(id);
      if(!committed||!this.samePending(committed,record)){throw new Error('相机中断记录提交失败');}
    }finally{if(fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
  }
  async discardEmptyIntent(id:string):Promise<void>{
    // Never remove a nonempty delivered capture, a valid sealed record, or
    // a different/corrupt witness. An unused unique picker placeholder is
    // the only automatically retired capture intent.
    const source=this.path(id);
    if(fileIo.accessSync(this.receiptPath(id))||
      (fileIo.accessSync(source)&&fileIo.lstatSync(source).size!==0)){return;}
    const record=await this.readPending(id);
    if(record&&record.expectedSHA===''&&record.expectedBytes===0){
      const path=this.pendingPath(id);if(fileIo.accessSync(path)){fileIo.unlinkSync(path);}
    }
  }
  private async removeMatchingPending(id:string,expected:PendingCaptureIntent|undefined):Promise<void>{
    if(!expected){return;}
    try{
      const actual=await this.readPending(id);
      if(actual&&this.samePending(actual,expected)){fileIo.unlinkSync(this.pendingPath(id));}
    }catch(_e){console.warn('Argentroom retained pending camera metadata');}
  }
  async open(id:string):Promise<CapturedSource>{
    const receipt=this.receiptPath(id);
    if(!fileIo.accessSync(receipt)){
      // Older builds or a stopped shutter left real bytes unsealed. Retain
      // them, label recovery, and establish a new receipt after verification.
      return this.seal(id,'',true,id);
    }
    const record=await this.read(id);
    const actual=await evidence(this.path(id),false);
    if(actual.bytes!==record.bytes||actual.sha256!==record.sha256){throw new Error('相机原片已与首次封存不符；保留文件，拒绝误认。');}
    return record;
  }
  async seal(id:string,expected:string='',recovered:boolean=false,name:string=id,develop?:CameraDevelopIntent):Promise<CapturedSource>{
    let frozen=snapshotCameraDevelop(develop);
    const path=this.path(id),receipt=this.receiptPath(id);
    ensureDirectory(this.originals);ensureDirectory(this.receipts);
    if(fileIo.accessSync(receipt)){
      const saved=await this.open(id);
      if(expected.length>0&&saved.sha256!==expected){throw new Error('相机原片已属于其他封存凭证');}
      if(frozen!==undefined&&!sameCameraDevelop(saved.develop,frozen)){throw new Error('相机原片已绑定其他拍摄预设');}
      return saved;
    }
    const staged=await this.readPending(id);
    let expectedLength=0;
    if(staged){
      if(frozen!==undefined&&!sameCameraDevelop(staged.develop,frozen)){throw new Error('相机原片与中断预设不匹配');}
      if(expected.length>0&&staged.expectedSHA.length>0&&expected!==staged.expectedSHA){throw new Error('相机原片与中断来源不匹配');}
      if(staged.expectedSHA.length>0){expected=staged.expectedSHA;expectedLength=staged.expectedBytes;}
      if(frozen===undefined){frozen=staged.develop;}
      if(recovered){name=staged.name;}
    }
    const actual=await evidence(path,true);
    if(expectedLength>0&&actual.bytes!==expectedLength){throw new Error('相机原片与中断来源长度不匹配');}
    if(expected.length>0){
      if(!validHash(expected)||actual.sha256!==expected){throw new Error('相机原片来源校验失败');}
    }else{
      const again=await evidence(path,false);
      if(actual.bytes!==again.bytes||actual.sha256!==again.sha256){throw new Error('相机原片在封存期间发生变化');}
    }
    const format=captureFormat(actual.header,name);
    const record:CapturedSource={version:1,id:id,name:displayName(name,format),bytes:actual.bytes,sha256:actual.sha256,
      format:format.format,raw:format.raw,recovered:recovered,
      recoveryEvidence:recovered&&staged?(staged.expectedSHA.length>0?'delivered-sha':'picker-target'):undefined,develop:frozen};
    validateReceipt(record,id);
    const payload=new util.TextEncoder().encodeInto(JSON.stringify(record));
    const prefix=new util.TextEncoder().encodeInto((await hashBytes(payload))+'\n');
    if(prefix.length+payload.length>MAX_RECEIPT){throw new Error('相机凭证超过上限');}
    const part=this.receipts+'/'+util.generateRandomUUID()+'.part';
    const fd=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
    try{
      try{writeAll(fd.fd,prefix);writeAll(fd.fd,payload);fileIo.fsyncSync(fd.fd);}
      finally{fileIo.closeSync(fd);}
      // A concurrent caller may already have published the same id. Never
      // overwrite its receipt, even if current bytes now differ.
      if(fileIo.accessSync(receipt)){
        const saved=await this.open(id);
        if(saved.sha256!==record.sha256||(frozen!==undefined&&!sameCameraDevelop(saved.develop,frozen))){throw new Error('相机原片凭证冲突');}
        return saved;
      }
      fileIo.renameSync(part,receipt);
      const committed=await this.read(id);
      if(committed.sha256!==record.sha256||!sameCameraDevelop(committed.develop,frozen)){throw new Error('相机凭证提交校验失败');}
      await this.removeMatchingPending(id,staged);return committed;
    }finally{if(fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
  }
  async retainBytes(data:ArrayBuffer,name:string,develop?:CameraDevelopIntent):Promise<CapturedSource>{
    const frozen=snapshotCameraDevelop(develop);
    if(data.byteLength<1||data.byteLength>MAX_SOURCE){throw new Error('相机原片缓冲区尺寸不受支持');}
    ensureDirectory(this.originals);
    const format=captureFormat(new Uint8Array(data,0,Math.min(64,data.byteLength)),name);
    const id='Argentroom-'+Date.now()+'-'+util.generateRandomUUID()+'.'+format.extension;
    const path=this.path(id),md=cryptoFramework.createMd('SHA256');
    if(fileIo.accessSync(path)){throw new Error('相机原片标识冲突');}
    // The actual delivered buffer is known at this boundary: calculate the
    // same SHA once *before* writing. This requires no second full-size
    // allocation. If the buffer later changes, sealing rejects the disk
    // bytes rather than misattributing a different picture.
    for(let offset=0;offset<data.byteLength;offset+=1024*1024){
      await md.update({data:new Uint8Array(data,offset,Math.min(1024*1024,data.byteLength-offset))});
    }
    const expected=hex((await md.digest()).data);
    try{await this.stageCameraIntent(id,name,frozen,expected,data.byteLength);}
    catch(_e){console.warn('Argentroom could not stage camera metadata; preserving original');}
    const fd=fileIo.openSync(path,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
    try{
      for(let offset=0;offset<data.byteLength;offset+=1024*1024){
        const chunk=new Uint8Array(data,offset,Math.min(1024*1024,data.byteLength-offset));
        writeAll(fd.fd,chunk);
      }
      fileIo.fsyncSync(fd.fd);
    }finally{fileIo.closeSync(fd);}
    // A nonempty capture is preserved even if final receipt creation fails.
    return this.seal(id,expected,false,name,frozen);
  }
  // The next-shot preference is intentionally independent of all original
  // receipts. Updating it must never rewrite an old photo's frozen intent.
  async loadDevelopPreference():Promise<CameraDevelopIntent|undefined>{
    const path=this.receipts+'/camera-develop-v1.preference';
    if(!fileIo.accessSync(path)){return undefined;}
    try{
      const bytes=await readSmall(path);
      const candidate=JSON.parse(buffer.from(bytes).toString('utf8')) as CameraDevelopIntent;
      return snapshotCameraDevelop(candidate)??unresolvedCameraDevelop();
    }catch(_e){return unresolvedCameraDevelop();}
  }
  async saveDevelopPreference(value:CameraDevelopIntent):Promise<void>{
    const frozen=snapshotCameraDevelop(value);
    if(!frozen||!validCameraDevelop(frozen)){throw new Error('拍摄显影预设无效');}
    ensureDirectory(this.originals);ensureDirectory(this.receipts);
    const bytes=new util.TextEncoder().encodeInto(JSON.stringify(frozen));
    if(bytes.length<1||bytes.length>MAX_RECEIPT){throw new Error('拍摄显影预设超过上限');}
    const part=this.receipts+'/camera-develop-'+util.generateRandomUUID()+'.part';
    const path=this.receipts+'/camera-develop-v1.preference';
    const handle=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
    try{
      try{writeAll(handle.fd,bytes);fileIo.fsyncSync(handle.fd);}finally{fileIo.closeSync(handle);}
      fileIo.renameSync(part,path);
      const check=await this.loadDevelopPreference();
      if(!sameCameraDevelop(check,frozen)){throw new Error('拍摄显影预设写入校验失败');}
    }finally{if(fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
  }

}
