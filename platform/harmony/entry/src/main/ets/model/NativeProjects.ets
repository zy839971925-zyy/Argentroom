// SPDX-License-Identifier: GPL-3.0-or-later
// Explicit local darkroom projects. Original source bytes are content-addressed
// and independent of working previews. Native revisions never replace the
// independently verified, immutable Android-origin transfer container.
import { fileIo } from '@kit.CoreFileKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { buffer, util } from '@kit.ArkTS';
import native from 'libentry.so';
import { Recipe } from 'libentry.so';
const MAX_SOURCE:number=512*1024*1024;
const MAX_LIBRARY:number=4*1024*1024*1024;
const MAX_RECORD:number=32768;
export interface LocalSource {
  path:string; name:string; sha256:string; raw:boolean;
  portableID?:string;
}
export interface LocalProject {
  version:number; id:string; name:string; sha256:string; bytes:number;
  raw:boolean; suffix:string; portableID:string; modified:number;
  pixelCeiling:number; recipe:Recipe;
}
export interface LocalProjectEntry { id:string;name:string;bytes:number;modified:number;proofPath?:string;film:string;raw:boolean; }
function validID(id:string):boolean { return /^[0-9a-fA-F-]{36}$/.test(id); }
function validHash(s:string):boolean { return /^[0-9a-f]{64}$/.test(s); }
function mkdir(path:string):void { if(!fileIo.accessSync(path)){fileIo.mkdirSync(path,true);} }
function hex(bytes:Uint8Array):string {
  let s='';for(let x of bytes){s+=x.toString(16).padStart(2,'0');}return s;
}
async function digestBytes(bytes:Uint8Array):Promise<string>{
  const md=cryptoFramework.createMd('SHA256');await md.update({data:bytes});return hex((await md.digest()).data);
}
function writeAll(fd:number,bytes:Uint8Array):void{
  let offset=0;
  while(offset<bytes.length){
    const n=fileIo.writeSync(fd,bytes.slice(offset).buffer);
    if(n<=0){throw new Error('工程写入不完整');}offset+=n;
  }
}
async function exact(fd:number,length:number):Promise<Uint8Array>{
  const result=new Uint8Array(length);let offset=0;
  while(offset<length){
    const chunk=new ArrayBuffer(Math.min(65536,length-offset));
    const n=await fileIo.read(fd,chunk);
    if(n<=0||n>chunk.byteLength){throw new Error('工程读取不完整');}
    result.set(new Uint8Array(chunk,0,n),offset);offset+=n;
  }
  return result;
}
async function verifySource(path:string,bytes:number,expected:string):Promise<void>{
  const stat=fileIo.statSync(path);
  if(!stat.isFile()||stat.size!==bytes){throw new Error('工程原片尺寸变化');}
  const fd=fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);
  const md=cryptoFramework.createMd('SHA256');let total=0;
  try{
    const chunk=new ArrayBuffer(1024*1024);
    for(;;){
      const n=await fileIo.read(fd.fd,chunk);
      if(n===0){break;}
      total+=n;if(n<0||total>bytes){throw new Error('工程原片读取失败');}
      await md.update({data:new Uint8Array(chunk,0,n)});
    }
    if(total!==bytes||hex((await md.digest()).data)!==expected){throw new Error('工程原片 SHA-256 不匹配');}
  }finally{fileIo.closeSync(fd);}
}
function validateRecord(r:LocalProject,id:string):void{
  if(r.version!==1||r.id!==id||!validID(id)||typeof r.name!=='string'||r.name.length<1||r.name.length>240||
      !validHash(r.sha256)||!Number.isInteger(r.bytes)||r.bytes<1||r.bytes>MAX_SOURCE||
      typeof r.raw!=='boolean'||!/^[a-z0-9]{1,12}$/.test(r.suffix)||
      typeof r.portableID!=='string'||(r.portableID.length>0&&!validID(r.portableID))||
      !Number.isFinite(r.modified)||r.modified<=0||
      (r.pixelCeiling!==3_000_000&&r.pixelCeiling!==6_000_000&&r.pixelCeiling!==12_000_000)||
      !native.validateRecipe(r.recipe)){throw new Error('当前暗房工程配方无效');}
}
export class NativeProjects {
  private records:string;private originals:string;
  private proofs:string;
  constructor(root:string,cache:string=''){
    this.proofs=cache.length>0?cache+'/project-proofs':'';
    this.records=root+'/native-projects/records';
    this.originals=root+'/native-projects/originals';
  }
  sourcePath(r:LocalProject):string { return this.originals+'/'+r.sha256+'.'+r.suffix; }
  // This disposable image belongs to one exact saved receipt, never to a
  // filename or source alone. Saving without a proof must not reuse an older look.
  private async proofPath(record:LocalProject):Promise<string>{
    const key=await digestBytes(new util.TextEncoder().encodeInto(JSON.stringify(record)));
    return this.proofs+'/'+record.id+'-'+key+'.jpg';
  }
  async storeProof(record:LocalProject,jpeg:ArrayBuffer):Promise<void>{
    if(!this.proofs||jpeg.byteLength<4||jpeg.byteLength>128*1024){return;}
    const data=new Uint8Array(jpeg);
    if(data[0]!==255||data[1]!==216||data[data.length-2]!==255||data[data.length-1]!==217){return;}
    validateRecord(record,record.id);
    const path=await this.proofPath(record);
    // Reject late completion for a version that has been superseded.
    if(await this.proofPath(await this.read(record.id))!==path){return;}
    mkdir(this.proofs);
    const part=this.proofs+'/'+util.generateRandomUUID()+'.part';
    try{
      const file=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
      try{writeAll(file.fd,data);}finally{fileIo.closeSync(file);}
      fileIo.renameSync(part,path);
    }finally{if(fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
    for(const name of await fileIo.listFile(this.proofs)){
      if(name.startsWith(record.id+'-')&&name.endsWith('.jpg')&&this.proofs+'/'+name!==path){
        fileIo.unlinkSync(this.proofs+'/'+name);
      }
    }
  }
  private async read(id:string):Promise<LocalProject>{
    if(!validID(id)){throw new Error('工程标识无效');}
    const path=this.records+'/'+id+'.recipe';
    const stat=fileIo.statSync(path);
    if(!stat.isFile()||stat.size<66||stat.size>MAX_RECORD){throw new Error('工程配方尺寸无效');}
    const fd=fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);let all:Uint8Array;
    try {all=await exact(fd.fd,stat.size);}
    finally{fileIo.closeSync(fd);}
    const expected=buffer.from(all.slice(0,64)).toString('utf8');
    const payload=all.slice(65);
    if(all[64]!==10||!validHash(expected)||await digestBytes(payload)!==expected){
      throw new Error('工程配方校验失败');
    }
    const record=JSON.parse(buffer.from(payload).toString('utf8')) as LocalProject;
    validateRecord(record,id);
    return record;
  }
  async reopen(id:string):Promise<LocalProject>{
    const record=await this.read(id);
    await verifySource(this.sourcePath(record),record.bytes,record.sha256);
    return record;
  }
  async list():Promise<LocalProjectEntry[]>{
    if(!fileIo.accessSync(this.records)){return [];}
    const entries:LocalProjectEntry[]=[];
    for(let name of await fileIo.listFile(this.records)){
      if(!name.endsWith('.recipe')){continue;}
      const id=name.substring(0,name.length-7);
      try{
        const r=await this.read(id);
        let proofPath:string|undefined;
        if(this.proofs){
          try{
            const candidate=await this.proofPath(r);
            if(fileIo.accessSync(candidate)){proofPath=candidate;}
          }catch(_cacheError){} // cache eviction never hides a valid project
        }
        entries.push({id:r.id,name:r.name,bytes:r.bytes,modified:r.modified,proofPath:proofPath,film:r.recipe.film,raw:r.raw});
      }catch(e){console.warn('Argentroom local project receipt could not be read');}
    }
    return entries.sort((a:LocalProjectEntry,b:LocalProjectEntry)=>b.modified-a.modified);
  }
  async save(source:LocalSource,recipe:Recipe,pixelCeiling:number,existingID:string=''):Promise<LocalProject>{
    mkdir(this.records);mkdir(this.originals);
    const id=existingID.length>0?existingID:util.generateRandomUUID();
    const stat=fileIo.statSync(source.path);
    const ext=source.name.split('.').pop()?.toLowerCase()??'';
    const suffix=/^[a-z0-9]{1,12}$/.test(ext)?ext:(source.raw?'raw':'jpg');
    const record:LocalProject={version:1,id:id,name:source.name,sha256:source.sha256,
      bytes:stat.size,raw:source.raw,suffix:suffix,portableID:source.portableID??'',
      modified:Date.now()/1000,pixelCeiling:pixelCeiling,recipe:recipe};
    validateRecord(record,id);
    if(!stat.isFile()){throw new Error('原片不是可保存的文件');}
    if(existingID.length>0){
      // Check the receipt now and verify the shared original once below.
      const previous=await this.read(existingID);
      if(previous.sha256!==record.sha256||previous.bytes!==record.bytes||previous.suffix!==record.suffix||
          previous.raw!==record.raw||previous.portableID!==record.portableID){
        throw new Error('不能用其他原片覆盖已有工程');
      }
    }else if((await fileIo.listFile(this.records)).filter((n:string)=>n.endsWith('.recipe')).length>=96){throw new Error('本机暗房工程已达96项上限');}
    const dest=this.sourcePath(record);
    if(fileIo.accessSync(dest)){
      // Updating an open project normally reads the very same file. Avoid
      // hashing that file three times before the receipt commit. A distinct
      // incoming source must still independently match the existing original.
      if(source.path!==dest){await verifySource(source.path,record.bytes,record.sha256);}
      await verifySource(dest,record.bytes,record.sha256);
    }else{
      if(existingID.length>0){throw new Error('无法验证已有工程原片');}
      // A fresh copy already hashes the entire input stream and verifies the
      // staged file below. Keep the post-commit reopen check for both paths.
      let used=0;
      for(let name of await fileIo.listFile(this.originals)){
        const s=fileIo.statSync(this.originals+'/'+name);if(s.isFile()){used+=s.size;}
      }
      if(used+record.bytes>MAX_LIBRARY){throw new Error('本机工程原片库已达4 GiB上限');}
      const part=this.originals+'/'+util.generateRandomUUID()+'.part';let published=false;
      try{
        const src=fileIo.openSync(source.path,fileIo.OpenMode.READ_ONLY);
        const md=cryptoFramework.createMd('SHA256');let total=0;
        try{
          const dst=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
          try{
            const chunk=new ArrayBuffer(1024*1024);
            for(;;){
              const n=await fileIo.read(src.fd,chunk);if(n===0){break;}
              total+=n;
              if(n<0||total>record.bytes){throw new Error('原片复制期间发生变化');}
              const b=new Uint8Array(chunk,0,n);writeAll(dst.fd,b);await md.update({data:b});
            }
            if(total!==record.bytes||hex((await md.digest()).data)!==record.sha256){throw new Error('原片复制校验失败');}
            fileIo.fsyncSync(dst.fd);
          }finally{fileIo.closeSync(dst);}
        }finally{fileIo.closeSync(src);}
        await verifySource(part,record.bytes,record.sha256);
        fileIo.renameSync(part,dest);published=true;
      }finally{if(!published&&fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
    }
    // Commit one small receipt only after the source is durable and verified.
    // A failed overwrite leaves the earlier committed recipe untouched.
    const json=new util.TextEncoder().encodeInto(JSON.stringify(record));
    const receipt=new util.TextEncoder().encodeInto((await digestBytes(json))+'\n');
    if(receipt.byteLength+json.byteLength>MAX_RECORD){throw new Error('工程配方超出上限');}
    const part=this.records+'/'+util.generateRandomUUID()+'.part';
    let committed=false;
    try{
      const fd=fileIo.openSync(part,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
      try{
        writeAll(fd.fd,receipt);
        writeAll(fd.fd,json);
        fileIo.fsyncSync(fd.fd);
      }finally{fileIo.closeSync(fd);}
      fileIo.renameSync(part,this.records+'/'+id+'.recipe');committed=true;
    }finally{if(!committed&&fileIo.accessSync(part)){fileIo.unlinkSync(part);}}
    return this.reopen(id);
  }
}
