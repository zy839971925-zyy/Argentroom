// SPDX-License-Identifier: GPL-3.0-or-later
// Only for the small library image. Source is a committed sRGB display plane.
// Never use this reduced, opaque representation as input or for export.
export interface StudioProof {width:number;height:number;rgba:ArrayBuffer}
export function studioProof(buffer:ArrayBuffer,width:number,height:number,stride:number):StudioProof{
  if(!Number.isInteger(width)||!Number.isInteger(height)||width<1||height<1||
      !Number.isInteger(stride)||stride<width*4||stride*height!==buffer.byteLength){
    throw new Error('缩略图行宽不匹配');
  }
  const scale=Math.min(1,224/Math.max(width,height));
  const w=Math.max(1,Math.round(width*scale)),h=Math.max(1,Math.round(height*scale));
  const proof:StudioProof={width:w,height:h,rgba:new ArrayBuffer(w*h*4)};
  const src=new Uint8Array(buffer),out=new Uint8Array(proof.rgba);
  // Four samples per destination pixel bound work independently of source size.
  for(let y=0;y<h;y++){
    const row0=Math.floor((y+0.25)*height/h)*stride,row1=Math.floor((y+0.75)*height/h)*stride;
    for(let x=0;x<w;x++){
      const x0=Math.floor((x+0.25)*width/w)*4,x1=Math.floor((x+0.75)*width/w)*4;
      const offset=4*(y*w+x);
      for(let c=0;c<3;c++){
        out[offset+c]=(src[row0+x0+c]+src[row0+x1+c]+src[row1+x0+c]+src[row1+x1+c]+2)>>2;
      }
      out[offset+3]=255;
    }
  }
  return proof;
}
