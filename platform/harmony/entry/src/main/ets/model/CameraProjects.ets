// SPDX-License-Identifier: GPL-3.0-or-later
// Immutable Android-origin project import into a private Stage sandbox.
// Native projection is intentionally partial; preserve the entire manifest.
import { fileIo } from '@kit.CoreFileKit';
import { cryptoFramework } from '@kit.CryptoArchitectureKit';
import { util, buffer } from '@kit.ArkTS';
import native from 'libentry.so';
import { CameraProjectProjection, Recipe } from 'libentry.so';

const marker: number[] = [65,82,71,80,82,79,74,1];
const HEADER_LIMIT: number = 4*1024*1024+32*1024;

export interface PortableCameraDocument {
  path: string;
  manifest: CameraProjectProjection;
  id: string;
  manifestData:Uint8Array;
}
export interface PortableCameraExport {
  project:PortableCameraDocument;
  manifestData:Uint8Array;
}
export interface PortableCameraEntry {
  id: string;
  name: string;
  bytes: number;
  modified: number;
}
function hex(bytes: Uint8Array): string {
  let s = '';
  for (let x of bytes) { s += x.toString(16).padStart(2,'0'); }
  return s;
}
async function exact(fd: number, count: number): Promise<Uint8Array> {
  const result = new Uint8Array(count);
  let offset = 0;
  while (offset < count) {
    const chunk = new ArrayBuffer(Math.min(65536,count-offset));
    const length = await fileIo.read(fd,chunk);
    if (length <= 0 || length > chunk.byteLength) { throw new Error('工程文件读取不完整'); }
    result.set(new Uint8Array(chunk,0,length),offset);
    offset += length;
  }
  return result;
}
function writeAll(fd: number, bytes: Uint8Array): void {
  let offset = 0;
  while (offset < bytes.length) {
    const length = fileIo.writeSync(fd,bytes.slice(offset).buffer);
    if (length <= 0) { throw new Error('工程文件写入不完整'); }
    offset += length;
  }
}
async function digestFile(path: string): Promise<string> {
  const fd = fileIo.openSync(path,fileIo.OpenMode.READ_ONLY);
  const md = cryptoFramework.createMd('SHA256');
  try {
    let chunk = new ArrayBuffer(65536);
    for (;;) {
      const n = await fileIo.read(fd.fd,chunk);
      if (n === 0) { break; }
      if (n < 0) { throw new Error('文件读取失败'); }
      await md.update({ data: new Uint8Array(chunk,0,n) });
    }
    return hex((await md.digest()).data);
  } finally { fileIo.closeSync(fd); }
}
function firstBytes(bytes: Uint8Array,isRaw: boolean): boolean {
  if (bytes.length < 4) { return false; }
  if (isRaw) {
    return (bytes[0] === 73 && bytes[1] === 73 && bytes[2] === 42 && bytes[3] === 0) ||
      (bytes[0] === 77 && bytes[1] === 77 && bytes[2] === 0 && bytes[3] === 42);
  }
  return bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255;
}
function validID(id: string): boolean { return /^[a-fA-F0-9-]{36}$/.test(id); }
function putSmall(path: string, bytes: Uint8Array): void {
  const fd=fileIo.openSync(path,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
  try { writeAll(fd.fd,bytes); fileIo.fsyncSync(fd.fd); }
  finally { fileIo.closeSync(fd); }
}
export class CameraProjects {
  private root: string;
  constructor(filesDir: string) { this.root=filesDir+'/portable-projects'; }
  async importURI(uri: string): Promise<PortableCameraDocument> {
    if (!fileIo.accessSync(this.root)) { fileIo.mkdirSync(this.root,true); }
    const count=(await fileIo.listFile(this.root)).filter((name:string)=>validID(name)).length;
    if (count>=96) { throw new Error('工程库已达 96 项上限'); }
    const id=util.generateRandomUUID();
    const transient=this.root+'/'+id+'.part', destination=this.root+'/'+id;
    fileIo.mkdirSync(transient);
    let published=false;
    try {
      const input=fileIo.openSync(uri,fileIo.OpenMode.READ_ONLY);
      try {
        const prefix=await exact(input.fd,12);
        for (let i=0;i<8;i++) { if (prefix[i]!==marker[i]) { throw new Error('不是受支持的 Argentroom 工程'); } }
        const length=new DataView(prefix.buffer).getUint32(8,false);
        if (length<1||length>HEADER_LIMIT) { throw new Error('工程配方过大或无效'); }
        const manifest=await exact(input.fd,length);
        const projection=native.inspectProject(manifest.buffer);
        // The portable source filename is metadata only, never used as a path.
        const path=transient+(projection.raw?'/source.dng':'/source.jpg');
        const body=cryptoFramework.createMd('SHA256'), raw=cryptoFramework.createMd('SHA256');
        await body.update({data:prefix});await body.update({data:manifest});
        const output=fileIo.openSync(path,fileIo.OpenMode.CREATE|fileIo.OpenMode.WRITE_ONLY|fileIo.OpenMode.TRUNC);
        try {
          let remaining=projection.sourceBytes, first=true;
          while (remaining>0) {
            const data=await exact(input.fd,Math.min(65536,remaining));
            if (first && !firstBytes(data,projection.raw)) { throw new Error('原片类型与清单不一致'); }
            first=false;
            writeAll(output.fd,data);
            await raw.update({data:data});await body.update({data:data});
            remaining-=data.length;
          }
          const footer=await exact(input.fd,32);
          const last=new ArrayBuffer(1);
          if ((await fileIo.read(input.fd,last))!==0 ||
              hex((await raw.digest()).data)!==projection.sourceSha256 ||
              hex((await body.digest()).data)!==hex(footer)) { throw new Error('工程或原片校验失败'); }
          fileIo.fsyncSync(output.fd);
        } finally { fileIo.closeSync(output); }
        if (fileIo.statSync(path).size!==projection.sourceBytes ||
            (await digestFile(path))!==projection.sourceSha256) { throw new Error('原片写入校验失败'); }
        const manifestPath=transient+'/original.json';
        putSmall(manifestPath,manifest);
        const md=cryptoFramework.createMd('SHA256');await md.update({data:manifest});
        const hash=hex((await md.digest()).data);
        if ((await digestFile(manifestPath))!==hash) { throw new Error('工程配方写入校验失败'); }
        const receipt=new Uint8Array(64);
        for (let i=0;i<64;i++) { receipt[i]=hash.charCodeAt(i); }
        putSmall(transient+'/manifest.sha256',receipt);
        // Publication is a single move of the private, fully verified directory.
        fileIo.renameSync(transient,destination);
        published=true;
        return { path: destination+(projection.raw?'/source.dng':'/source.jpg'),manifest:projection,id:id,manifestData:manifest };
      } finally { fileIo.closeSync(input); }
    } finally {
      if (!published && fileIo.accessSync(transient)) {
        // Remove only files belonging to this unpublished import transaction.
        for (let name of ['source.dng','source.jpg','original.json','manifest.sha256']) {
          const path=transient+'/'+name;if (fileIo.accessSync(path)) { fileIo.unlinkSync(path); }
        }
        fileIo.rmdirSync(transient);
      }
    }
  }
  async reopen(id: string): Promise<PortableCameraDocument> {
    if (!validID(id)) { throw new Error('工程标识无效'); }
    const dir=this.root+'/'+id, manifest=dir+'/original.json';
    const stat=fileIo.statSync(manifest);
    if (!stat.isFile() || stat.size<1 || stat.size>HEADER_LIMIT) { throw new Error('原配方大小无效'); }
    const expectedPath=dir+'/manifest.sha256';
    if (fileIo.statSync(expectedPath).size!==64) { throw new Error('原配方凭证无效'); }
    const expected=fileIo.openSync(expectedPath,fileIo.OpenMode.READ_ONLY);
    let hash='';
    try { hash=buffer.from(await exact(expected.fd,64)).toString('utf8'); }
    finally { fileIo.closeSync(expected); }
    const input=fileIo.openSync(manifest,fileIo.OpenMode.READ_ONLY);
    let data: Uint8Array;
    try { data=await exact(input.fd,stat.size); } finally { fileIo.closeSync(input); }
    const md=cryptoFramework.createMd('SHA256');await md.update({data:data});
    if (hex((await md.digest()).data)!==hash) { throw new Error('原配方校验失败'); }
    const projection=native.inspectProject(data.buffer);
    const path=dir+(projection.raw?'/source.dng':'/source.jpg');
    if (fileIo.statSync(path).size!==projection.sourceBytes || (await digestFile(path))!==projection.sourceSha256) {
      throw new Error('原片校验失败，未覆盖');
    }
    return { path:path, manifest:projection, id:id, manifestData:data };
  }
  async prepareDerived(id:string,recipe:Recipe,width:number,height:number):Promise<PortableCameraExport>{
    const project=await this.reopen(id);
    const edited=native.deriveProjectManifest(project.manifestData.buffer,recipe,width,height);
    const data=new Uint8Array(edited);
    const check=native.inspectProject(data.buffer);
    if(check.sourceSha256!==project.manifest.sourceSha256||check.sourceBytes!==project.manifest.sourceBytes||
        check.raw!==project.manifest.raw){throw new Error('新配方原片凭证不一致');}
    return {project:project,manifestData:data};
  }
  async exportOriginal(id:string,uri:string):Promise<void>{
    const project=await this.reopen(id);
    await this.exportPrepared({project:project,manifestData:project.manifestData},uri);
  }
  async exportPrepared(transfer:PortableCameraExport,uri:string):Promise<void>{
    const project=transfer.project;const manifest=transfer.manifestData;
    const expected=native.inspectProject(manifest.buffer);
    if (expected.sourceSha256!==project.manifest.sourceSha256 || expected.sourceBytes!==project.manifest.sourceBytes) {
      throw new Error('工程在读取期间发生变化');
    }
    const prefix=new Uint8Array(12);
    for (let i=0;i<8;i++) { prefix[i]=marker[i]; }
    new DataView(prefix.buffer).setUint32(8,manifest.length,false);
    const body=cryptoFramework.createMd('SHA256'), original=cryptoFramework.createMd('SHA256');
    await body.update({data:prefix});await body.update({data:manifest});
    const src=fileIo.openSync(project.path,fileIo.OpenMode.READ_ONLY);
    let footer: Uint8Array;
    try {
      // The system save picker supplied this exact user-authorised URI.
      const out=fileIo.openSync(uri,fileIo.OpenMode.WRITE_ONLY);
      try {
        if(fileIo.statSync(out.fd).size!==0){throw new Error('请选择一个全新的工程文件；不会覆盖已存在的文件');}
        writeAll(out.fd,prefix);writeAll(out.fd,manifest);
        let left=expected.sourceBytes;
        while (left>0) {
          const bytes=await exact(src.fd,Math.min(65536,left));
          await body.update({data:bytes});await original.update({data:bytes});
          writeAll(out.fd,bytes);left-=bytes.length;
        }
        const end=new ArrayBuffer(1);
        if ((await fileIo.read(src.fd,end))!==0 || hex((await original.digest()).data)!==expected.sourceSha256) {
          throw new Error('工程原片校验失败');
        }
        footer=(await body.digest()).data;
        writeAll(out.fd,footer);fileIo.fsyncSync(out.fd);
      } finally { fileIo.closeSync(out); }
    } finally { fileIo.closeSync(src); }
    const check=fileIo.openSync(uri,fileIo.OpenMode.READ_ONLY);
    const verify=cryptoFramework.createMd('SHA256');
    try {
      let left=12+manifest.length+expected.sourceBytes;
      while (left>0) {
        const chunk=await exact(check.fd,Math.min(65536,left));
        await verify.update({data:chunk});left-=chunk.length;
      }
      const actualFooter=await exact(check.fd,32),end=new ArrayBuffer(1);
      if (hex((await verify.digest()).data)!==hex(footer!) || hex(actualFooter)!==hex(footer!) ||
          (await fileIo.read(check.fd,end))!==0) { throw new Error('工程副本不完整'); }
    } finally { fileIo.closeSync(check); }
  }
  async list(): Promise<PortableCameraEntry[]> {
    if (!fileIo.accessSync(this.root)) { return []; }
    const entries: PortableCameraEntry[]=[];
    for (const id of await fileIo.listFile(this.root)) {
      if (!validID(id)) { continue; }
      const manifest=this.root+'/'+id+'/original.json';
      const stat=fileIo.statSync(manifest);
      if (!stat.isFile() || stat.size<1 || stat.size>HEADER_LIMIT) { continue; }
      const input=fileIo.openSync(manifest,fileIo.OpenMode.READ_ONLY);
      try {
        const m=native.inspectProject((await exact(input.fd,stat.size)).buffer);
        entries.push({id:id,name:m.sourceName,bytes:m.sourceBytes,modified:stat.mtime});
      } finally { fileIo.closeSync(input); }
    }
    return entries.sort((a:PortableCameraEntry,b:PortableCameraEntry)=>b.modified-a.modified);
  }
  compatibility(m: CameraProjectProjection): string {
    const omitted: string[]=[];
    if (m.geometryPending) { omitted.push('裁切/方向'); }
    if (m.masksPending) { omitted.push('局部蒙版'); }
    if (m.stampPending) { omitted.push('片边文字'); }
    if (m.displayLookPending) { omitted.push('高级显示调色'); }
    if (m.toneCurvePending) { omitted.push('活动自定义曲线/反差'); }
    if (m.developmentPending) { omitted.push('未支持的冲洗时间'); }
    if (m.opticsPending) { omitted.push('未知光学模型（仅预览；派生工程不可回写）'); }
    if (m.stockBalancePending) { omitted.push('胶片专属白平衡补偿'); }
    return (m.recipeState===2?'Android 原配方完整保留 · 仅映射当前支持的控制':'Android 原片已保留 · 使用本机默认显影')+
      (omitted.length>0?' · 待适配 '+omitted.join('、'):' · 高级控制可能不同');
  }
}
